package ua.portfolio.simpleeconomy.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQLite WAL persistence layer using a single writer connection on a dedicated FIFO executor.
 */
public final class SqliteEconomyStorage {

    private static final String UPSERT_SQL = """
            INSERT INTO balances (uuid, username, balance_cents, updated_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(uuid) DO UPDATE SET
                username = excluded.username,
                balance_cents = excluded.balance_cents,
                updated_at = excluded.updated_at;
            """;

    private final File dbFile;
    private final Logger logger;
    private final AtomicBoolean acceptingWrites = new AtomicBoolean(false);

    private Connection connection;
    private ExecutorService writerExecutor;

    public SqliteEconomyStorage(File dbFile, Logger logger) {
        this.dbFile = Objects.requireNonNull(dbFile, "dbFile");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Initializes SQLite schema + WAL PRAGMAs synchronously and loads all existing accounts ordered by updated_at ASC.
     */
    public synchronized List<AccountSnapshot> initAndLoadAll() throws SQLException {
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new SQLException("Failed to create plugin data directory: " + parent.getAbsolutePath());
        }

        String jdbcUrl = "jdbc:sqlite:" + dbFile.toPath().toAbsolutePath();
        Connection conn = DriverManager.getConnection(jdbcUrl);
        try {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("PRAGMA journal_mode=WAL;");
                stmt.execute("PRAGMA synchronous=NORMAL;");
                stmt.execute("PRAGMA busy_timeout=5000;");
                stmt.execute("""
                        CREATE TABLE IF NOT EXISTS balances (
                            uuid TEXT PRIMARY KEY,
                            username TEXT NOT NULL,
                            balance_cents INTEGER NOT NULL,
                            updated_at INTEGER NOT NULL
                        );
                        """);
                stmt.execute("""
                        CREATE INDEX IF NOT EXISTS idx_balances_username_lower
                        ON balances(LOWER(username));
                        """);
            }

            List<AccountSnapshot> loaded = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT uuid, username, balance_cents, updated_at FROM balances ORDER BY updated_at ASC;");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String rawUuid = rs.getString("uuid");
                    String username = rs.getString("username");
                    long balanceCents = rs.getLong("balance_cents");
                    long updatedAt = rs.getLong("updated_at");
                    try {
                        UUID uuid = UUID.fromString(rawUuid);
                        loaded.add(new AccountSnapshot(uuid, username != null ? username : uuid.toString(), balanceCents, updatedAt));
                    } catch (IllegalArgumentException ex) {
                        logger.log(Level.WARNING, "Skipping invalid UUID row in economy.db: " + rawUuid, ex);
                    }
                }
            }

            this.connection = conn;
            this.writerExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "SimpleEconomy-SQLite-Writer");
                thread.setDaemon(false);
                return thread;
            });
            this.acceptingWrites.set(true);
            return loaded;
        } catch (SQLException | RuntimeException ex) {
            try {
                conn.close();
            } catch (SQLException closeEx) {
                ex.addSuppressed(closeEx);
            }
            throw ex;
        }
    }

    public void saveAccountAsync(AccountSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (!acceptingWrites.get()) {
            return;
        }
        ExecutorService executor = this.writerExecutor;
        if (executor == null || executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(() -> upsertSingle(snapshot));
        } catch (RejectedExecutionException ignored) {
            // Shutdown in progress
        }
    }

    public void saveTransferAsync(AccountSnapshot from, AccountSnapshot to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!acceptingWrites.get()) {
            return;
        }
        ExecutorService executor = this.writerExecutor;
        if (executor == null || executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(() -> upsertTransfer(from, to));
        } catch (RejectedExecutionException ignored) {
            // Shutdown in progress
        }
    }

    public void stopAcceptingWrites() {
        acceptingWrites.set(false);
    }

    /**
     * Waits for all queued writes to drain on the writer executor (useful in tests).
     */
    public void flush() {
        ExecutorService executor = this.writerExecutor;
        if (executor == null || executor.isShutdown()) {
            return;
        }
        try {
            CompletableFuture<Void> marker = CompletableFuture.runAsync(() -> { }, executor);
            marker.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            logger.log(Level.WARNING, "Interrupted while flushing SQLite write queue", ex);
        } catch (ExecutionException | TimeoutException | RejectedExecutionException ex) {
            logger.log(Level.WARNING, "Failed to flush SQLite write queue cleanly", ex);
        }
    }

    /**
     * Queries a SQLite PRAGMA on the writer thread (diagnostic / testing helper).
     */
    public String queryPragma(String pragmaName) {
        Objects.requireNonNull(pragmaName, "pragmaName");
        if (!pragmaName.matches("[a-zA-Z0-9_]+")) {
            throw new IllegalArgumentException("Invalid pragma name: " + pragmaName);
        }
        ExecutorService executor = this.writerExecutor;
        if (executor == null || executor.isShutdown()) {
            return null;
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                Connection conn = this.connection;
                if (conn == null) {
                    return null;
                }
                try (Statement stmt = conn.createStatement();
                     ResultSet rs = stmt.executeQuery("PRAGMA " + pragmaName + ";")) {
                    return rs.next() ? rs.getString(1) : null;
                } catch (SQLException ex) {
                    logger.log(Level.WARNING, "Failed to query PRAGMA " + pragmaName, ex);
                    return null;
                }
            }, executor).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | TimeoutException | RejectedExecutionException ex) {
            return null;
        }
    }

    /**
     * Stops accepting writes, checkpoints WAL, closes the connection on the writer thread,
     * and awaits termination for up to 10 seconds.
     */
    public synchronized void shutdown() {
        acceptingWrites.set(false);
        ExecutorService executor = this.writerExecutor;
        if (executor == null) {
            closeConnectionQuietly();
            return;
        }

        if (!executor.isShutdown()) {
            try {
                executor.execute(this::checkpointAndCloseOnWriter);
            } catch (RejectedExecutionException ignored) {
                // Already shutting down
            }
            executor.shutdown();
        }

        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.severe("Timed out waiting for SQLite writer executor to terminate; forcing shutdown.");
                executor.shutdownNow();
                closeConnectionQuietly();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            logger.log(Level.SEVERE, "Interrupted while shutting down SQLite storage", ex);
            executor.shutdownNow();
            closeConnectionQuietly();
        } finally {
            this.writerExecutor = null;
        }
    }

    private void upsertSingle(AccountSnapshot snapshot) {
        Connection conn = this.connection;
        if (conn == null) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            bindUpsert(ps, snapshot);
            ps.executeUpdate();
        } catch (SQLException ex) {
            logger.log(Level.SEVERE, "Failed to save account snapshot for " + snapshot.uuid(), ex);
        }
    }

    private void upsertTransfer(AccountSnapshot from, AccountSnapshot to) {
        Connection conn = this.connection;
        if (conn == null) {
            return;
        }
        try {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
                bindUpsert(ps, from);
                ps.addBatch();
                bindUpsert(ps, to);
                ps.addBatch();
                ps.executeBatch();
                conn.commit();
            } catch (SQLException ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                throw ex;
            } finally {
                try {
                    conn.setAutoCommit(previousAutoCommit);
                } catch (SQLException restoreEx) {
                    logger.log(Level.WARNING, "Failed to restore autoCommit after transfer", restoreEx);
                }
            }
        } catch (SQLException ex) {
            logger.log(Level.SEVERE, "Failed to save atomic transfer " + from.uuid() + " -> " + to.uuid(), ex);
        }
    }

    private static void bindUpsert(PreparedStatement ps, AccountSnapshot snapshot) throws SQLException {
        ps.setString(1, snapshot.uuid().toString());
        ps.setString(2, snapshot.username());
        ps.setLong(3, snapshot.balanceCents());
        ps.setLong(4, snapshot.updatedAt());
    }

    private void checkpointAndCloseOnWriter() {
        Connection conn = this.connection;
        if (conn == null) {
            return;
        }
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA wal_checkpoint(TRUNCATE);");
        } catch (SQLException ex) {
            logger.log(Level.WARNING, "Failed to checkpoint SQLite WAL on shutdown", ex);
        } finally {
            closeConnectionQuietly();
        }
    }

    private void closeConnectionQuietly() {
        Connection conn = this.connection;
        if (conn != null) {
            try {
                if (!conn.isClosed()) {
                    conn.close();
                }
            } catch (SQLException ex) {
                logger.log(Level.WARNING, "Error closing SQLite connection", ex);
            } finally {
                this.connection = null;
            }
        }
    }
}
