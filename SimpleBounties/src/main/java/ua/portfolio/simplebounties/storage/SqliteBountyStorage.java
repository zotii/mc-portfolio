package ua.portfolio.simplebounties.storage;

import ua.portfolio.simplebounties.model.BountyModels.BountyEntry;
import ua.portfolio.simplebounties.model.BountyModels.HunterStats;
import ua.portfolio.simplebounties.model.BountyModels.SortMode;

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
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * RAM-cached, single-writer async SQLite WAL persistence for active bounties and hunter stats.
 * Zero SQLite I/O on the Paper main thread during gameplay; atomic claim transitions happen in RAM
 * and persist asynchronously in strict FIFO order.
 */
public final class SqliteBountyStorage {

    private final File dbFile;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, BountyEntry> activeBounties = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, HunterStats> hunterStats = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();

    private Connection connection;
    private ExecutorService writer;
    private volatile boolean acceptingWrites = false;

    public SqliteBountyStorage(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger;
    }

    public void init() throws SQLException {
        lifecycleLock.writeLock().lock();
        try {
            File parent = dbFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new SQLException("Failed to create data directory: " + parent.getAbsolutePath());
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
                        CREATE TABLE IF NOT EXISTS bounties (
                            target_uuid TEXT PRIMARY KEY,
                            target_name TEXT NOT NULL,
                            total_cents INTEGER NOT NULL,
                            contributors INTEGER NOT NULL,
                            updated_ms INTEGER NOT NULL,
                            expires_ms INTEGER NOT NULL
                        );
                        """);
                st.execute("""
                        CREATE TABLE IF NOT EXISTS hunter_stats (
                            player_uuid TEXT PRIMARY KEY,
                            player_name TEXT NOT NULL,
                            claimed_count INTEGER NOT NULL,
                            total_earned_cents INTEGER NOT NULL
                        );
                        """);
            }

            activeBounties.clear();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT target_uuid, target_name, total_cents, contributors, updated_ms, expires_ms FROM bounties;");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        UUID uuid = UUID.fromString(rs.getString("target_uuid"));
                        BountyEntry entry = new BountyEntry(
                                uuid,
                                rs.getString("target_name"),
                                rs.getLong("total_cents"),
                                rs.getInt("contributors"),
                                rs.getLong("updated_ms"),
                                rs.getLong("expires_ms")
                        );
                        activeBounties.put(uuid, entry);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }

            hunterStats.clear();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT player_uuid, player_name, claimed_count, total_earned_cents FROM hunter_stats;");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        UUID uuid = UUID.fromString(rs.getString("player_uuid"));
                        HunterStats stats = new HunterStats(
                                uuid,
                                rs.getString("player_name"),
                                rs.getInt("claimed_count"),
                                rs.getLong("total_earned_cents")
                        );
                        hunterStats.put(uuid, stats);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }

            this.writer = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "SimpleBounties-SQLite-Writer");
                t.setDaemon(true);
                return t;
            });
            this.acceptingWrites = true;
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    /**
     * Atomically stacks a bounty in RAM if total stays <= maxTotalCents.
     * Returns the updated BountyEntry, or null if adding would exceed maxTotalCents or overflow.
     */
    public BountyEntry addBounty(
            UUID targetUuid,
            String targetName,
            long addCents,
            long nowMs,
            long expiresMs,
            long maxTotalCents
    ) {
        if (addCents <= 0) {
            return null;
        }
        final BountyEntry[] holder = new BountyEntry[1];
        activeBounties.compute(targetUuid, (uuid, existing) -> {
            if (existing == null || existing.expiresMs() <= nowMs) {
                if (addCents > maxTotalCents) {
                    holder[0] = null;
                    return existing;
                }
                BountyEntry created = new BountyEntry(uuid, targetName, addCents, 1, nowMs, expiresMs);
                holder[0] = created;
                return created;
            }
            if (existing.totalCents() > maxTotalCents - addCents) {
                holder[0] = null;
                return existing;
            }
            long newTotal = existing.totalCents() + addCents;
            int newContributors = existing.contributors() == Integer.MAX_VALUE
                    ? Integer.MAX_VALUE
                    : existing.contributors() + 1;
            long newExpires = Math.max(existing.expiresMs(), expiresMs);
            BountyEntry updated = new BountyEntry(uuid, targetName, newTotal, newContributors, nowMs, newExpires);
            holder[0] = updated;
            return updated;
        });

        BountyEntry saved = holder[0];
        if (saved != null) {
            upsertBountyAsync(saved);
        }
        return saved;
    }

    /**
     * Atomically removes and returns an active non-expired bounty so only one killer can claim it.
     */
    public BountyEntry claimBountyAtomically(UUID targetUuid, long nowMs) {
        final BountyEntry[] removed = new BountyEntry[1];
        activeBounties.computeIfPresent(targetUuid, (uuid, existing) -> {
            removed[0] = existing;
            return null;
        });
        BountyEntry entry = removed[0];
        if (entry == null) {
            return null;
        }
        deleteBountyAsync(targetUuid);
        if (entry.expiresMs() <= nowMs) {
            return null;
        }
        return entry;
    }

    /**
     * Restores a claimed bounty if Vault deposit fails so money is never lost.
     */
    public void restoreBounty(BountyEntry entry) {
        if (entry == null) {
            return;
        }
        activeBounties.put(entry.targetUuid(), entry);
        upsertBountyAsync(entry);
    }

    public BountyEntry removeBounty(UUID targetUuid) {
        BountyEntry removed = activeBounties.remove(targetUuid);
        if (removed != null) {
            deleteBountyAsync(targetUuid);
        }
        return removed;
    }

    public List<BountyEntry> purgeExpired(long nowMs) {
        List<BountyEntry> expired = new ArrayList<>();
        for (BountyEntry entry : activeBounties.values()) {
            if (entry.expiresMs() <= nowMs) {
                BountyEntry removed = activeBounties.remove(entry.targetUuid());
                if (removed != null) {
                    expired.add(removed);
                    deleteBountyAsync(removed.targetUuid());
                }
            }
        }
        return expired;
    }

    public HunterStats recordHunterClaim(UUID killerUuid, String killerName, long earnedCents) {
        HunterStats updated = hunterStats.compute(killerUuid, (uuid, existing) -> {
            if (existing == null) {
                return new HunterStats(uuid, killerName, 1, Math.max(0L, earnedCents));
            }
            int nextCount = existing.claimedCount() == Integer.MAX_VALUE
                    ? Integer.MAX_VALUE
                    : existing.claimedCount() + 1;
            long safeAdd = Math.max(0L, earnedCents);
            long nextEarned = existing.totalEarnedCents() > Long.MAX_VALUE - safeAdd
                    ? Long.MAX_VALUE
                    : existing.totalEarnedCents() + safeAdd;
            return new HunterStats(uuid, killerName, nextCount, nextEarned);
        });
        upsertHunterStatsAsync(updated);
        return updated;
    }

    public BountyEntry getBounty(UUID targetUuid, long nowMs) {
        BountyEntry entry = activeBounties.get(targetUuid);
        if (entry == null || entry.expiresMs() <= nowMs) {
            return null;
        }
        return entry;
    }

    public List<BountyEntry> getActiveBounties(SortMode sortMode, long nowMs) {
        List<BountyEntry> result = new ArrayList<>();
        for (BountyEntry entry : activeBounties.values()) {
            if (entry.expiresMs() > nowMs) {
                result.add(entry);
            }
        }
        Comparator<BountyEntry> cmp = sortMode == SortMode.NEWEST
                ? Comparator.comparingLong(BountyEntry::updatedMs).reversed()
                : Comparator.comparingLong(BountyEntry::totalCents).reversed();
        result.sort(cmp.thenComparing(BountyEntry::targetName, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    public int getActiveCount(long nowMs) {
        int count = 0;
        for (BountyEntry entry : activeBounties.values()) {
            if (entry.expiresMs() > nowMs) {
                count++;
            }
        }
        return count;
    }

    public HunterStats getHunterStats(UUID playerUuid) {
        return hunterStats.get(playerUuid);
    }

    public List<HunterStats> getTopHunters(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        List<HunterStats> all = new ArrayList<>(hunterStats.values());
        all.sort(Comparator.comparingLong(HunterStats::totalEarnedCents).reversed()
                .thenComparingInt(HunterStats::claimedCount).reversed()
                .thenComparing(HunterStats::playerName, String.CASE_INSENSITIVE_ORDER));
        return all.size() <= safeLimit ? all : all.subList(0, safeLimit);
    }

    private void upsertBountyAsync(BountyEntry entry) {
        submitWrite(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO bounties (target_uuid, target_name, total_cents, contributors, updated_ms, expires_ms)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(target_uuid) DO UPDATE SET
                        target_name = excluded.target_name,
                        total_cents = excluded.total_cents,
                        contributors = excluded.contributors,
                        updated_ms = excluded.updated_ms,
                        expires_ms = excluded.expires_ms;
                    """)) {
                ps.setString(1, entry.targetUuid().toString());
                ps.setString(2, entry.targetName());
                ps.setLong(3, entry.totalCents());
                ps.setInt(4, entry.contributors());
                ps.setLong(5, entry.updatedMs());
                ps.setLong(6, entry.expiresMs());
                ps.executeUpdate();
            } catch (SQLException ex) {
                logger.log(Level.WARNING, "Failed to persist bounty for " + entry.targetName(), ex);
            }
        });
    }

    private void deleteBountyAsync(UUID targetUuid) {
        submitWrite(() -> {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM bounties WHERE target_uuid = ?;")) {
                ps.setString(1, targetUuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                logger.log(Level.WARNING, "Failed to delete bounty " + targetUuid, ex);
            }
        });
    }

    private void upsertHunterStatsAsync(HunterStats stats) {
        submitWrite(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO hunter_stats (player_uuid, player_name, claimed_count, total_earned_cents)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT(player_uuid) DO UPDATE SET
                        player_name = excluded.player_name,
                        claimed_count = excluded.claimed_count,
                        total_earned_cents = excluded.total_earned_cents;
                    """)) {
                ps.setString(1, stats.playerUuid().toString());
                ps.setString(2, stats.playerName());
                ps.setInt(3, stats.claimedCount());
                ps.setLong(4, stats.totalEarnedCents());
                ps.executeUpdate();
            } catch (SQLException ex) {
                logger.log(Level.WARNING, "Failed to persist hunter stats for " + stats.playerName(), ex);
            }
        });
    }

    private void submitWrite(Runnable task) {
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites || writer == null || writer.isShutdown()) {
                return;
            }
            writer.execute(task);
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public void shutdown() {
        lifecycleLock.writeLock().lock();
        try {
            acceptingWrites = false;
            if (writer != null) {
                writer.shutdown();
                try {
                    if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
                        writer.shutdownNow();
                    }
                } catch (InterruptedException ex) {
                    writer.shutdownNow();
                    Thread.currentThread().interrupt();
                }
            }
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ex) {
                    logger.log(Level.WARNING, "Error closing SQLite connection", ex);
                }
                connection = null;
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }
}
