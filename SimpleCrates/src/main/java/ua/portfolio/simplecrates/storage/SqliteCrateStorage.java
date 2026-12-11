package ua.portfolio.simplecrates.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Logger;

/**
 * RAM-cached, single-writer async SQLite WAL storage for virtual crate keys and daily reward streaks.
 * Zero SQLite I/O on the Paper main thread during gameplay.
 */
public class SqliteCrateStorage {

    public record DailyClaimRecord(long lastClaimMs, int streakDay) {
    }

    private record KeyId(UUID uuid, String crateId) {
    }

    private final File dbFile;
    private final Logger logger;
    private Connection connection;
    private ExecutorService writer;

    private final ConcurrentHashMap<KeyId, Integer> virtualKeyCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, DailyClaimRecord> dailyClaimCache = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private volatile boolean acceptingWrites = false;

    public SqliteCrateStorage(File dbFile, Logger logger) {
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
                throw new SQLException("SQLite JDBC driver not found", ex);
            }
            this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("PRAGMA busy_timeout=5000;");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS virtual_keys (
                            player_uuid TEXT NOT NULL,
                            crate_id TEXT NOT NULL,
                            amount INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY (player_uuid, crate_id)
                        );
                        """);
                st.execute("""
                        CREATE TABLE IF NOT EXISTS daily_claims (
                            player_uuid TEXT PRIMARY KEY,
                            last_claim_ms INTEGER NOT NULL,
                            streak_day INTEGER NOT NULL
                        );
                        """);
            }

            virtualKeyCache.clear();
            dailyClaimCache.clear();
            loadAllIntoCache();

            this.writer = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "SimpleCrates-SQLite-Writer");
                t.setDaemon(true);
                return t;
            });
            this.acceptingWrites = true;
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    private void loadAllIntoCache() throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT player_uuid, crate_id, amount FROM virtual_keys WHERE amount > 0;")) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString(1));
                    String crateId = rs.getString(2).toLowerCase(Locale.ROOT);
                    int amount = rs.getInt(3);
                    if (amount > 0) {
                        virtualKeyCache.put(new KeyId(uuid, crateId), amount);
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT player_uuid, last_claim_ms, streak_day FROM daily_claims;")) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString(1));
                    dailyClaimCache.put(uuid, new DailyClaimRecord(rs.getLong(2), rs.getInt(3)));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    public int getVirtualKeys(UUID uuid, String crateId) {
        if (uuid == null || crateId == null) {
            return 0;
        }
        return virtualKeyCache.getOrDefault(new KeyId(uuid, crateId.toLowerCase(Locale.ROOT)), 0);
    }

    public Map<String, Integer> getAllVirtualKeys(UUID uuid) {
        Map<String, Integer> out = new TreeMap<>();
        if (uuid == null) {
            return out;
        }
        for (Map.Entry<KeyId, Integer> e : virtualKeyCache.entrySet()) {
            if (e.getKey().uuid().equals(uuid) && e.getValue() != null && e.getValue() > 0) {
                out.put(e.getKey().crateId(), e.getValue());
            }
        }
        return out;
    }

    public void addVirtualKeys(UUID uuid, String crateId, int delta) {
        if (uuid == null || crateId == null || delta <= 0) {
            return;
        }
        String normId = crateId.toLowerCase(Locale.ROOT);
        KeyId key = new KeyId(uuid, normId);
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return;
            }
            int nextVal = virtualKeyCache.merge(key, delta, Integer::sum);
            enqueueWrite(() -> setVirtualKeysSql(uuid, normId, nextVal));
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public boolean consumeVirtualKey(UUID uuid, String crateId) {
        if (uuid == null || crateId == null) {
            return false;
        }
        String normId = crateId.toLowerCase(Locale.ROOT);
        KeyId key = new KeyId(uuid, normId);
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return false;
            }
            AtomicBoolean consumed = new AtomicBoolean(false);
            final int[] remaining = {0};
            virtualKeyCache.compute(key, (k, existing) -> {
                if (existing == null || existing <= 0) {
                    return existing;
                }
                consumed.set(true);
                int next = existing - 1;
                remaining[0] = next;
                return next > 0 ? next : null;
            });
            if (!consumed.get()) {
                return false;
            }
            int toPersist = remaining[0];
            enqueueWrite(() -> setVirtualKeysSql(uuid, normId, toPersist));
            return true;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public DailyClaimRecord getDailyClaim(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        return dailyClaimCache.get(uuid);
    }

    public void saveDailyClaim(UUID uuid, long lastClaimMs, int streakDay) {
        if (uuid == null) {
            return;
        }
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return;
            }
            dailyClaimCache.put(uuid, new DailyClaimRecord(lastClaimMs, streakDay));
            enqueueWrite(() -> saveDailyClaimSql(uuid, lastClaimMs, streakDay));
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

    private void setVirtualKeysSql(UUID uuid, String crateId, int amount) {
        if (connection == null) {
            return;
        }
        String sql = """
                INSERT INTO virtual_keys (player_uuid, crate_id, amount)
                VALUES (?, ?, ?)
                ON CONFLICT(player_uuid, crate_id)
                DO UPDATE SET amount = excluded.amount;
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, crateId);
            ps.setInt(3, Math.max(0, amount));
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to persist virtual keys: " + ex.getMessage());
        }
    }

    private void saveDailyClaimSql(UUID uuid, long lastClaimMs, int streakDay) {
        if (connection == null) {
            return;
        }
        String sql = """
                INSERT INTO daily_claims (player_uuid, last_claim_ms, streak_day)
                VALUES (?, ?, ?)
                ON CONFLICT(player_uuid)
                DO UPDATE SET last_claim_ms = excluded.last_claim_ms, streak_day = excluded.streak_day;
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setLong(2, lastClaimMs);
            ps.setInt(3, streakDay);
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to persist daily claim: " + ex.getMessage());
        }
    }

    public void shutdown() {
        lifecycleLock.writeLock().lock();
        try {
            acceptingWrites = false;
            if (writer != null) {
                writer.shutdown();
                try {
                    if (!writer.awaitTermination(15, TimeUnit.SECONDS)) {
                        logger.warning("Timed out waiting for SimpleCrates SQLite writer to drain.");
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
                    logger.warning("Error closing crates.db: " + ex.getMessage());
                }
                connection = null;
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }
}
