package ua.portfolio.simpleauction.storage;

import ua.portfolio.simpleauction.model.AuctionModels.AuctionListing;
import ua.portfolio.simpleauction.model.AuctionModels.ClaimBinEntry;
import ua.portfolio.simpleauction.model.AuctionModels.SortMode;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Logger;

/**
 * RAM-cached, single-writer async SQLite WAL persistence for active auction listings (binary ItemStack BLOBs)
 * and claim bin entries. Zero SQLite I/O on the Paper main thread during gameplay; all buy/cancel/expire/claim
 * state transitions are atomic in RAM via ConcurrentHashMap and persisted FIFO asynchronously.
 */
public class SqliteAuctionStorage {

    private final File dbFile;
    private final Logger logger;
    private Connection connection;
    private ExecutorService writer;

    private final ConcurrentHashMap<Long, AuctionListing> activeListings = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ClaimBinEntry> claimBinEntries = new ConcurrentHashMap<>();
    private final AtomicLong nextListingId = new AtomicLong(1L);
    private final AtomicLong nextClaimId = new AtomicLong(1L);
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private volatile boolean acceptingWrites = false;

    public SqliteAuctionStorage(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger;
    }

    public void init() throws SQLException {
        lifecycleLock.writeLock().lock();
        try {
            File parent = dbFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try {
                Class.forName("org.sqlite.JDBC");
            } catch (ClassNotFoundException ex) {
                throw new SQLException("SQLite JDBC driver missing", ex);
            }
            this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("PRAGMA busy_timeout=5000;");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS listings (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            seller_uuid TEXT NOT NULL,
                            seller_name TEXT NOT NULL,
                            price_cents INTEGER NOT NULL,
                            item_blob BLOB NOT NULL,
                            created_ms INTEGER NOT NULL,
                            expires_ms INTEGER NOT NULL,
                            status TEXT NOT NULL DEFAULT 'ACTIVE'
                        );
                        """);
                st.execute("CREATE INDEX IF NOT EXISTS idx_listings_status_exp ON listings(status, expires_ms);");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS claim_bin (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            owner_uuid TEXT NOT NULL,
                            item_blob BLOB NOT NULL,
                            reason TEXT NOT NULL,
                            created_ms INTEGER NOT NULL
                        );
                        """);
                st.execute("CREATE INDEX IF NOT EXISTS idx_claim_owner ON claim_bin(owner_uuid);");
            }

            activeListings.clear();
            claimBinEntries.clear();
            loadAllIntoCache();

            this.writer = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "SimpleAuction-SQLite-Writer");
                t.setDaemon(true);
                return t;
            });
            this.acceptingWrites = true;
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    private void loadAllIntoCache() throws SQLException {
        long maxListing = 0L;
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) FROM listings;")) {
            if (rs.next()) {
                maxListing = rs.getLong(1);
            }
        }
        nextListingId.set(maxListing + 1L);

        long maxClaim = 0L;
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) FROM claim_bin;")) {
            if (rs.next()) {
                maxClaim = rs.getLong(1);
            }
        }
        nextClaimId.set(maxClaim + 1L);

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT id, seller_uuid, seller_name, price_cents, item_blob, created_ms, expires_ms FROM listings WHERE status = 'ACTIVE';")) {
            while (rs.next()) {
                try {
                    AuctionListing listing = readListing(rs);
                    activeListings.put(listing.id(), listing);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT id, owner_uuid, item_blob, reason, created_ms FROM claim_bin;")) {
            while (rs.next()) {
                try {
                    ClaimBinEntry entry = new ClaimBinEntry(
                            rs.getLong(1),
                            UUID.fromString(rs.getString(2)),
                            rs.getBytes(3),
                            rs.getString(4),
                            rs.getLong(5)
                    );
                    claimBinEntries.put(entry.id(), entry);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    public long createListing(UUID sellerUuid, String sellerName, long priceCents,
                              byte[] itemBytes, long createdMs, long expiresMs) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return -1L;
            }
            long id = nextListingId.getAndIncrement();
            byte[] copy = itemBytes != null ? itemBytes.clone() : new byte[0];
            AuctionListing listing = new AuctionListing(id, sellerUuid, sellerName, priceCents, copy, createdMs, expiresMs);
            activeListings.put(id, listing);
            enqueueWrite(() -> insertListingSql(listing));
            return id;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public int countActiveListingsForSeller(UUID sellerUuid, long nowMs) {
        int count = 0;
        for (AuctionListing l : activeListings.values()) {
            if (l.sellerUuid().equals(sellerUuid) && l.expiresMs() > nowMs) {
                count++;
            }
        }
        return count;
    }

    public int countAllActiveListings(long nowMs) {
        int count = 0;
        for (AuctionListing l : activeListings.values()) {
            if (l.expiresMs() > nowMs) {
                count++;
            }
        }
        return count;
    }

    public int countAllClaimBinItems() {
        return claimBinEntries.size();
    }

    public List<AuctionListing> getActiveListings(SortMode sort, long nowMs, int limit, int offset) {
        List<AuctionListing> sorted = getAllActiveListings(sort, nowMs);
        int from = Math.max(0, offset);
        if (from >= sorted.size()) {
            return List.of();
        }
        int to = Math.min(sorted.size(), from + Math.max(1, limit));
        return new ArrayList<>(sorted.subList(from, to));
    }

    public List<AuctionListing> getAllActiveListings(SortMode sort, long nowMs) {
        List<AuctionListing> list = new ArrayList<>();
        for (AuctionListing l : activeListings.values()) {
            if (l.expiresMs() > nowMs) {
                list.add(l);
            }
        }
        Comparator<AuctionListing> cmp = switch (sort) {
            case NEWEST -> Comparator.comparingLong(AuctionListing::createdMs).reversed()
                    .thenComparing(Comparator.comparingLong(AuctionListing::id).reversed());
            case PRICE_LOW -> Comparator.comparingLong(AuctionListing::priceCents)
                    .thenComparingLong(AuctionListing::id);
            case PRICE_HIGH -> Comparator.comparingLong(AuctionListing::priceCents).reversed()
                    .thenComparing(Comparator.comparingLong(AuctionListing::id).reversed());
        };
        list.sort(cmp);
        return list;
    }

    public List<AuctionListing> getSellerActiveListings(UUID sellerUuid, long nowMs) {
        List<AuctionListing> out = new ArrayList<>();
        for (AuctionListing l : activeListings.values()) {
            if (l.sellerUuid().equals(sellerUuid) && l.expiresMs() > nowMs) {
                out.add(l);
            }
        }
        out.sort(Comparator.comparingLong(AuctionListing::createdMs).reversed());
        return out;
    }

    public AuctionListing getActiveListingById(long id, long nowMs) {
        AuctionListing l = activeListings.get(id);
        return (l != null && l.expiresMs() > nowMs) ? l : null;
    }

    /**
     * Atomically removes an active listing for purchase in RAM (ONLY ONE caller can ever succeed),
     * and persists ACTIVE -> SOLD asynchronously.
     */
    public AuctionListing claimListingForPurchase(long id, long nowMs) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return null;
            }
            AuctionListing existing = activeListings.get(id);
            if (existing == null || existing.expiresMs() <= nowMs) {
                return null;
            }
            if (!activeListings.remove(id, existing)) {
                return null;
            }
            enqueueWrite(() -> updateListingStatusSql(id, "SOLD"));
            return existing;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public void rollbackListingToActive(AuctionListing listing) {
        if (listing == null) {
            return;
        }
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return;
            }
            activeListings.putIfAbsent(listing.id(), listing);
            long id = listing.id();
            enqueueWrite(() -> updateListingStatusSql(id, "ACTIVE"));
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public AuctionListing cancelListingAtomically(long id, UUID requesterUuid, boolean isAdmin) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return null;
            }
            AuctionListing existing = activeListings.get(id);
            if (existing == null || (!isAdmin && !existing.sellerUuid().equals(requesterUuid))) {
                return null;
            }
            if (!activeListings.remove(id, existing)) {
                return null;
            }
            enqueueWrite(() -> updateListingStatusSql(id, "CANCELLED"));
            return existing;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public int sweepExpiredListings(long nowMs) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return 0;
            }
            int moved = 0;
            for (AuctionListing l : new ArrayList<>(activeListings.values())) {
                if (l.expiresMs() <= nowMs && activeListings.remove(l.id(), l)) {
                    long claimId = nextClaimId.getAndIncrement();
                    ClaimBinEntry entry = new ClaimBinEntry(claimId, l.sellerUuid(), l.itemBytes(), "EXPIRED", nowMs);
                    claimBinEntries.put(claimId, entry);
                    enqueueWrite(() -> expireListingSql(l.id(), entry));
                    moved++;
                }
            }
            return moved;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public void addToClaimBin(UUID ownerUuid, byte[] itemBytes, String reason, long nowMs) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return;
            }
            long claimId = nextClaimId.getAndIncrement();
            byte[] copy = itemBytes != null ? itemBytes.clone() : new byte[0];
            ClaimBinEntry entry = new ClaimBinEntry(claimId, ownerUuid, copy, reason, nowMs);
            claimBinEntries.put(claimId, entry);
            enqueueWrite(() -> insertClaimBinSql(entry));
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public int countClaimBinForOwner(UUID ownerUuid) {
        int count = 0;
        for (ClaimBinEntry e : claimBinEntries.values()) {
            if (e.ownerUuid().equals(ownerUuid)) {
                count++;
            }
        }
        return count;
    }

    public List<ClaimBinEntry> getClaimBin(UUID ownerUuid) {
        return getClaimBin(ownerUuid, 45, 0);
    }

    public List<ClaimBinEntry> getClaimBin(UUID ownerUuid, int limit, int offset) {
        List<ClaimBinEntry> mine = new ArrayList<>();
        for (ClaimBinEntry e : claimBinEntries.values()) {
            if (e.ownerUuid().equals(ownerUuid)) {
                mine.add(e);
            }
        }
        mine.sort(Comparator.comparingLong(ClaimBinEntry::createdMs).reversed()
                .thenComparing(Comparator.comparingLong(ClaimBinEntry::id).reversed()));
        int from = Math.max(0, offset);
        if (from >= mine.size()) {
            return List.of();
        }
        int to = Math.min(mine.size(), from + Math.max(1, limit));
        return new ArrayList<>(mine.subList(from, to));
    }

    /**
     * Atomically removes a claim_bin entry in RAM and schedules async SQLite deletion (prevents double-claiming).
     */
    public ClaimBinEntry takeClaimBinItemAtomically(long entryId, UUID ownerUuid) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return null;
            }
            ClaimBinEntry entry = claimBinEntries.get(entryId);
            if (entry == null || !entry.ownerUuid().equals(ownerUuid)) {
                return null;
            }
            if (!claimBinEntries.remove(entryId, entry)) {
                return null;
            }
            enqueueWrite(() -> deleteClaimBinSql(entryId, ownerUuid));
            return entry;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    private void enqueueWrite(Runnable task) {
        ExecutorService exec = this.writer;
        if (exec != null && !exec.isShutdown()) {
            exec.execute(task);
        }
    }

    private void insertListingSql(AuctionListing listing) {
        if (connection == null) {
            return;
        }
        String sql = """
                INSERT INTO listings (id, seller_uuid, seller_name, price_cents, item_blob, created_ms, expires_ms, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE');
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, listing.id());
            ps.setString(2, listing.sellerUuid().toString());
            ps.setString(3, listing.sellerName());
            ps.setLong(4, listing.priceCents());
            ps.setBytes(5, listing.itemBytes());
            ps.setLong(6, listing.createdMs());
            ps.setLong(7, listing.expiresMs());
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to insert auction listing #" + listing.id() + ": " + ex.getMessage());
        }
    }

    private void updateListingStatusSql(long id, String status) {
        if (connection == null) {
            return;
        }
        try (PreparedStatement ps = connection.prepareStatement("UPDATE listings SET status = ? WHERE id = ?;")) {
            ps.setString(1, status);
            ps.setLong(2, id);
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to update listing #" + id + " status to " + status + ": " + ex.getMessage());
        }
    }

    private void expireListingSql(long listingId, ClaimBinEntry entry) {
        if (connection == null) {
            return;
        }
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement upd = connection.prepareStatement("UPDATE listings SET status = 'EXPIRED' WHERE id = ?;")) {
                upd.setLong(1, listingId);
                upd.executeUpdate();
            }
            try (PreparedStatement ins = connection.prepareStatement(
                    "INSERT INTO claim_bin (id, owner_uuid, item_blob, reason, created_ms) VALUES (?, ?, ?, ?, ?);")) {
                ins.setLong(1, entry.id());
                ins.setString(2, entry.ownerUuid().toString());
                ins.setBytes(3, entry.itemBytes());
                ins.setString(4, entry.reason());
                ins.setLong(5, entry.createdMs());
                ins.executeUpdate();
            }
            connection.commit();
        } catch (SQLException ex) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
            logger.severe("Failed to expire listing #" + listingId + ": " + ex.getMessage());
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
            }
        }
    }

    private void insertClaimBinSql(ClaimBinEntry entry) {
        if (connection == null) {
            return;
        }
        String sql = "INSERT INTO claim_bin (id, owner_uuid, item_blob, reason, created_ms) VALUES (?, ?, ?, ?, ?);";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, entry.id());
            ps.setString(2, entry.ownerUuid().toString());
            ps.setBytes(3, entry.itemBytes());
            ps.setString(4, entry.reason());
            ps.setLong(5, entry.createdMs());
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to insert into claim_bin: " + ex.getMessage());
        }
    }

    private void deleteClaimBinSql(long entryId, UUID ownerUuid) {
        if (connection == null) {
            return;
        }
        try (PreparedStatement del = connection.prepareStatement("DELETE FROM claim_bin WHERE id = ? AND owner_uuid = ?;")) {
            del.setLong(1, entryId);
            del.setString(2, ownerUuid.toString());
            del.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to delete claim_bin item #" + entryId + ": " + ex.getMessage());
        }
    }

    private static AuctionListing readListing(ResultSet rs) throws SQLException {
        return new AuctionListing(
                rs.getLong(1),
                UUID.fromString(rs.getString(2)),
                rs.getString(3),
                rs.getLong(4),
                rs.getBytes(5),
                rs.getLong(6),
                rs.getLong(7)
        );
    }

    public void shutdown() {
        lifecycleLock.writeLock().lock();
        try {
            acceptingWrites = false;
            if (writer != null) {
                writer.shutdown();
                try {
                    if (!writer.awaitTermination(15, TimeUnit.SECONDS)) {
                        logger.warning("Timed out waiting for SimpleAuction SQLite writer to drain.");
                        writer.shutdownNow();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    writer.shutdownNow();
                }
                writer = null;
            }
            if (connection != null) {
                try (Statement st = connection.createStatement()) {
                    st.execute("PRAGMA wal_checkpoint(TRUNCATE);");
                } catch (SQLException ignored) {
                }
                try {
                    connection.close();
                } catch (SQLException ex) {
                    logger.warning("Error closing auction.db: " + ex.getMessage());
                }
                connection = null;
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }
}
