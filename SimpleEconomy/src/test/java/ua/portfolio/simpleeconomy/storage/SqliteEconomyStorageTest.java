package ua.portfolio.simpleeconomy.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqliteEconomyStorageTest {

    private static final Logger LOGGER = Logger.getLogger(SqliteEconomyStorageTest.class.getName());

    @Test
    void initializesSchemaAndWalPragmas(@TempDir Path tempDir) throws Exception {
        File dbFile = tempDir.resolve("economy.db").toFile();
        SqliteEconomyStorage storage = new SqliteEconomyStorage(dbFile, LOGGER);
        try {
            List<AccountSnapshot> initial = storage.initAndLoadAll();
            assertTrue(initial.isEmpty());

            assertEquals("wal", storage.queryPragma("journal_mode").toLowerCase());
            assertEquals("5000", storage.queryPragma("busy_timeout"));
        } finally {
            storage.shutdown();
        }

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toPath().toAbsolutePath());
             Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='balances';")) {
                assertTrue(rs.next());
            }
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type='index' AND name='idx_balances_username_lower';")) {
                assertTrue(rs.next());
            }
        }
    }

    @Test
    void persistsAccountsAcrossShutdownAndReopen(@TempDir Path tempDir) throws Exception {
        File dbFile = tempDir.resolve("economy.db").toFile();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        SqliteEconomyStorage first = new SqliteEconomyStorage(dbFile, LOGGER);
        first.initAndLoadAll();
        first.saveAccountAsync(new AccountSnapshot(alice, "Alice", 12_345L, 1000L));
        first.saveAccountAsync(new AccountSnapshot(bob, "Bob", 50_000L, 2000L));
        first.shutdown();

        SqliteEconomyStorage second = new SqliteEconomyStorage(dbFile, LOGGER);
        try {
            List<AccountSnapshot> loaded = second.initAndLoadAll();
            assertEquals(2, loaded.size());
            assertEquals(alice, loaded.get(0).uuid());
            assertEquals("Alice", loaded.get(0).username());
            assertEquals(12_345L, loaded.get(0).balanceCents());
            assertEquals(1000L, loaded.get(0).updatedAt());

            assertEquals(bob, loaded.get(1).uuid());
            assertEquals("Bob", loaded.get(1).username());
            assertEquals(50_000L, loaded.get(1).balanceCents());
            assertEquals(2000L, loaded.get(1).updatedAt());
        } finally {
            second.shutdown();
        }
    }

    @Test
    void savesAtomicTransferAndRapidSequentialUpdates(@TempDir Path tempDir) throws Exception {
        File dbFile = tempDir.resolve("economy.db").toFile();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        SqliteEconomyStorage storage = new SqliteEconomyStorage(dbFile, LOGGER);
        storage.initAndLoadAll();
        for (int i = 1; i <= 100; i++) {
            storage.saveAccountAsync(new AccountSnapshot(alice, "Alice", i * 100L, 1000L + i));
        }
        storage.saveTransferAsync(
                new AccountSnapshot(alice, "Alice", 7500L, 5000L),
                new AccountSnapshot(bob, "Bob", 2500L, 5000L)
        );
        storage.shutdown();

        SqliteEconomyStorage reopened = new SqliteEconomyStorage(dbFile, LOGGER);
        try {
            List<AccountSnapshot> loaded = reopened.initAndLoadAll();
            assertEquals(2, loaded.size());
            AccountSnapshot loadedAlice = loaded.stream().filter(s -> s.uuid().equals(alice)).findFirst().orElse(null);
            AccountSnapshot loadedBob = loaded.stream().filter(s -> s.uuid().equals(bob)).findFirst().orElse(null);
            assertNotNull(loadedAlice);
            assertNotNull(loadedBob);
            assertEquals(7500L, loadedAlice.balanceCents());
            assertEquals(2500L, loadedBob.balanceCents());
        } finally {
            reopened.shutdown();
        }
    }
}
