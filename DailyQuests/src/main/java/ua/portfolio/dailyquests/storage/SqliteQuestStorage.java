package ua.portfolio.dailyquests.storage;

import ua.portfolio.dailyquests.model.QuestModels.LeaderboardEntry;
import ua.portfolio.dailyquests.model.QuestModels.QuestProgress;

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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Logger;

/**
 * RAM-cached, single-writer async SQLite WAL persistence for per-period quest progress
 * and lifetime completion leaderboard. Zero SQLite I/O on the Paper main thread during gameplay.
 */
public class SqliteQuestStorage {

    private record ProgressKey(UUID uuid, String questId, String periodKey) {}
    private record StatsRecord(String playerName, int completedTotal) {}

    private final File dbFile;
    private final Logger logger;
    private Connection connection;
    private ExecutorService writer;

    private final ConcurrentHashMap<ProgressKey, QuestProgress> progressCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, StatsRecord> statsCache = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private volatile boolean acceptingWrites = false;

    public SqliteQuestStorage(File dbFile, Logger logger) {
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
                        CREATE TABLE IF NOT EXISTS quest_progress (
                            player_uuid TEXT NOT NULL,
                            quest_id TEXT NOT NULL,
                            period_key TEXT NOT NULL,
                            progress INTEGER NOT NULL DEFAULT 0,
                            claimed INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY (player_uuid, quest_id, period_key)
                        );
                        """);
                st.execute("""
                        CREATE TABLE IF NOT EXISTS quest_stats (
                            player_uuid TEXT PRIMARY KEY,
                            player_name TEXT NOT NULL,
                            completed_total INTEGER NOT NULL DEFAULT 0
                        );
                        """);
            }

            progressCache.clear();
            statsCache.clear();
            loadAllIntoCache();

            this.writer = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "DailyQuests-SQLite-Writer");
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
             ResultSet rs = st.executeQuery("SELECT player_uuid, quest_id, period_key, progress, claimed FROM quest_progress;")) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString(1));
                    String questId = rs.getString(2).toLowerCase(Locale.ROOT);
                    String periodKey = rs.getString(3);
                    int progress = Math.max(0, rs.getInt(4));
                    boolean claimed = rs.getInt(5) != 0;
                    progressCache.put(new ProgressKey(uuid, questId, periodKey), new QuestProgress(progress, claimed));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT player_uuid, player_name, completed_total FROM quest_stats;")) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString(1));
                    statsCache.put(uuid, new StatsRecord(rs.getString(2), Math.max(0, rs.getInt(3))));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    public QuestProgress getProgress(UUID uuid, String questId, String periodKey) {
        if (uuid == null || questId == null || periodKey == null) {
            return QuestProgress.EMPTY;
        }
        return progressCache.getOrDefault(
                new ProgressKey(uuid, questId.toLowerCase(Locale.ROOT), periodKey),
                QuestProgress.EMPTY);
    }

    public int addProgress(UUID uuid, String questId, String periodKey, int delta, int goal) {
        if (uuid == null || questId == null || periodKey == null || delta <= 0) {
            return getProgress(uuid, questId, periodKey).progress();
        }
        String normId = questId.toLowerCase(Locale.ROOT);
        ProgressKey key = new ProgressKey(uuid, normId, periodKey);

        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return getProgress(uuid, normId, periodKey).progress();
            }
            QuestProgress updated = progressCache.compute(key, (k, existing) -> {
                QuestProgress cur = existing != null ? existing : QuestProgress.EMPTY;
                int next = (int) Math.min((long) goal, (long) cur.progress() + (long) delta);
                return new QuestProgress(next, cur.claimed());
            });
            int finalVal = updated.progress();
            enqueueWrite(() -> upsertProgressSql(uuid, normId, periodKey, finalVal));
            return finalVal;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * Atomically marks a completed quest as claimed in RAM (returns true only once per period),
     * increments the player's lifetime completed count, and persists asynchronously.
     */
    public boolean claimAtomically(UUID uuid, String playerName, String questId, String periodKey, int goal) {
        if (uuid == null || questId == null || periodKey == null) {
            return false;
        }
        String normId = questId.toLowerCase(Locale.ROOT);
        ProgressKey key = new ProgressKey(uuid, normId, periodKey);
        String safeName = playerName != null ? playerName : uuid.toString();

        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return false;
            }
            AtomicBoolean succeeded = new AtomicBoolean(false);
            progressCache.compute(key, (k, existing) -> {
                if (existing == null || existing.claimed() || existing.progress() < goal) {
                    return existing;
                }
                succeeded.set(true);
                return new QuestProgress(existing.progress(), true);
            });
            if (!succeeded.get()) {
                return false;
            }

            statsCache.compute(uuid, (u, existing) ->
                    new StatsRecord(safeName, (existing != null ? existing.completedTotal() : 0) + 1));

            enqueueWrite(() -> claimSql(uuid, safeName, normId, periodKey, goal));
            return true;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public void resetPlayer(UUID uuid, String questIdOrNull) {
        if (uuid == null) {
            return;
        }
        String normId = questIdOrNull != null ? questIdOrNull.toLowerCase(Locale.ROOT) : null;
        lifecycleLock.readLock().lock();
        try {
            if (!acceptingWrites) {
                return;
            }
            progressCache.keySet().removeIf(k -> k.uuid().equals(uuid)
                    && (normId == null || k.questId().equals(normId)));
            enqueueWrite(() -> resetSql(uuid, normId));
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    public int getCompletedTotal(UUID uuid) {
        if (uuid == null) {
            return 0;
        }
        StatsRecord rec = statsCache.get(uuid);
        return rec != null ? rec.completedTotal() : 0;
    }

    public List<LeaderboardEntry> getTopCompleters(int limit) {
        int safeLimit = Math.max(1, limit);
        List<LeaderboardEntry> all = new ArrayList<>();
        for (StatsRecord rec : statsCache.values()) {
            if (rec.completedTotal() > 0) {
                all.add(new LeaderboardEntry(rec.playerName(), rec.completedTotal()));
            }
        }
        all.sort(Comparator.comparingInt(LeaderboardEntry::completedCount).reversed()
                .thenComparing(LeaderboardEntry::playerName, String.CASE_INSENSITIVE_ORDER));
        return all.size() <= safeLimit ? all : new ArrayList<>(all.subList(0, safeLimit));
    }

    private void enqueueWrite(Runnable task) {
        ExecutorService exec = this.writer;
        if (exec != null && !exec.isShutdown()) {
            exec.execute(task);
        }
    }

    private void upsertProgressSql(UUID uuid, String questId, String periodKey, int progress) {
        if (connection == null) {
            return;
        }
        String sql = """
                INSERT INTO quest_progress (player_uuid, quest_id, period_key, progress, claimed)
                VALUES (?, ?, ?, ?, 0)
                ON CONFLICT(player_uuid, quest_id, period_key)
                DO UPDATE SET progress = excluded.progress;
                """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, questId);
            ps.setString(3, periodKey);
            ps.setInt(4, progress);
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.severe("Failed to persist quest progress: " + ex.getMessage());
        }
    }

    private void claimSql(UUID uuid, String playerName, String questId, String periodKey, int goal) {
        if (connection == null) {
            return;
        }
        String sql = """
                UPDATE quest_progress
                SET claimed = 1
                WHERE player_uuid = ? AND quest_id = ? AND period_key = ? AND progress >= ? AND claimed = 0;
                """;
        String statsSql = """
                INSERT INTO quest_stats (player_uuid, player_name, completed_total)
                VALUES (?, ?, 1)
                ON CONFLICT(player_uuid)
                DO UPDATE SET player_name = excluded.player_name, completed_total = completed_total + 1;
                """;
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, questId);
                ps.setString(3, periodKey);
                ps.setInt(4, goal);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement(statsSql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, playerName);
                ps.executeUpdate();
            }
            connection.commit();
        } catch (SQLException ex) {
            try {
                connection.rollback();
            } catch (SQLException ignored) {
            }
            logger.severe("Failed to persist quest claim: " + ex.getMessage());
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
            }
        }
    }

    private void resetSql(UUID uuid, String questIdOrNull) {
        if (connection == null) {
            return;
        }
        try {
            if (questIdOrNull == null) {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM quest_progress WHERE player_uuid = ?;")) {
                    ps.setString(1, uuid.toString());
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM quest_progress WHERE player_uuid = ? AND quest_id = ?;")) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, questIdOrNull);
                    ps.executeUpdate();
                }
            }
        } catch (SQLException ex) {
            logger.severe("Failed to reset quest progress in SQLite: " + ex.getMessage());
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
                        logger.warning("Timed out waiting for DailyQuests SQLite writer to drain.");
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
                    logger.warning("Error closing quests.db: " + ex.getMessage());
                }
                connection = null;
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }
}
