package ua.portfolio.simpleeconomy.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ua.portfolio.simpleeconomy.service.EconomyManager.BalanceMutationResult;
import ua.portfolio.simpleeconomy.service.EconomyManager.OperationStatus;
import ua.portfolio.simpleeconomy.service.EconomyManager.ParsedAmount;
import ua.portfolio.simpleeconomy.service.EconomyManager.TransferResult;
import ua.portfolio.simpleeconomy.storage.AccountSnapshot;
import ua.portfolio.simpleeconomy.storage.SqliteEconomyStorage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EconomyManagerTest {

    private static final Logger LOGGER = Logger.getLogger(EconomyManagerTest.class.getName());
    private SqliteEconomyStorage storage;

    @AfterEach
    void tearDown() {
        if (storage != null) {
            storage.shutdown();
            storage = null;
        }
    }

    private EconomyManager createManager(Path tempDir, PlayerLookup lookup, boolean allowOffline, double starting, double max)
            throws Exception {
        storage = new SqliteEconomyStorage(tempDir.resolve("economy.db").toFile(), LOGGER);
        List<AccountSnapshot> initial = storage.initAndLoadAll();
        EconomyManager manager = new EconomyManager(
                storage, lookup, starting, max, "$", "Dollar", "Dollars", allowOffline);
        manager.loadInitialAccounts(initial);
        return manager;
    }

    @Test
    void validatesCommandAndVaultAmountsCorrectly(@TempDir Path tempDir) throws Exception {
        EconomyManager manager = createManager(tempDir, emptyLookup(), true, 100.0, 1_000_000.0);

        ParsedAmount nineteenNinetyNine = manager.parseCommandAmount("19.99", false);
        assertTrue(nineteenNinetyNine.isSuccess());
        assertEquals(1999L, nineteenNinetyNine.cents());

        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("0", false).status());
        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("0.00", false).status());
        assertEquals(OperationStatus.SUCCESS, manager.parseCommandAmount("0.00", true).status());
        assertEquals(0L, manager.parseCommandAmount("0.00", true).cents());

        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("-5.00", false).status());
        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("0.004", false).status());
        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("10.123", false).status());
        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("NaN", false).status());
        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("Infinity", false).status());
        assertEquals(OperationStatus.INVALID_AMOUNT, manager.parseCommandAmount("-Infinity", false).status());
        assertEquals(OperationStatus.MAX_BALANCE_EXCEEDED, manager.parseCommandAmount("1000001", false).status());
        // Regression: huge exponents must not throw ArithmeticException
        assertFalse(manager.parseCommandAmount("1e2147483647", false).isSuccess());
        assertFalse(manager.parseCommandAmount("1e2147483646", false).isSuccess());
        assertFalse(manager.parseCommandAmount("1e-2147483647", false).isSuccess());
        assertEquals(OperationStatus.SUCCESS, manager.parseCommandAmount("0e2147483647", true).status());

        assertEquals(1L, manager.parseVaultPositiveAmount(0.005d).cents());
        assertFalse(manager.parseVaultPositiveAmount(0.004d).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(0.0d).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(-1.0d).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(Double.NaN).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(Double.POSITIVE_INFINITY).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(Double.NEGATIVE_INFINITY).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(Double.MAX_VALUE).isSuccess());
        assertFalse(manager.parseVaultPositiveAmount(1e30d).isSuccess());

        assertTrue(manager.parseVaultNonNegativeAmount(0.0d).isSuccess());
        assertFalse(manager.parseVaultNonNegativeAmount(Double.NaN).isSuccess());
        assertFalse(manager.parseVaultNonNegativeAmount(-0.01d).isSuccess());
    }

    @Test
    void enforcesMaxBalanceAndNoNegativeOnWithdraw(@TempDir Path tempDir) throws Exception {
        EconomyManager manager = createManager(tempDir, emptyLookup(), true, 100.0, 500.0);
        UUID alice = UUID.randomUUID();
        manager.handlePlayerJoin(alice, "Alice");

        BalanceMutationResult overflow = manager.deposit(alice, "Alice", 40_001L);
        assertEquals(OperationStatus.MAX_BALANCE_EXCEEDED, overflow.status());
        assertEquals(10_000L, manager.getBalanceCents(alice));

        BalanceMutationResult ok = manager.deposit(alice, "Alice", 40_000L);
        assertTrue(ok.isSuccess());
        assertEquals(50_000L, manager.getBalanceCents(alice));

        BalanceMutationResult overdraw = manager.withdraw(alice, "Alice", 50_001L);
        assertEquals(OperationStatus.INSUFFICIENT_FUNDS, overdraw.status());
        assertEquals(50_000L, manager.getBalanceCents(alice));
    }

    @Test
    void bidirectionalConcurrentTransfersAreDeadlockFreeAndConserveTotal(@TempDir Path tempDir) throws Exception {
        EconomyManager manager = createManager(tempDir, emptyLookup(), true, 0.0, 1_000_000_000.0);
        UUID alice = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID bob = UUID.fromString("00000000-0000-0000-0000-000000000002");

        manager.setBalance(alice, "Alice", 100_000L);
        manager.setBalance(bob, "Bob", 100_000L);

        int iterations = 500;
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> t1 = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                for (int i = 0; i < iterations; i++) {
                    TransferResult res = manager.transfer(alice, "Alice", bob, "Bob", 100L);
                    assertTrue(res.isSuccess() || res.status() == OperationStatus.INSUFFICIENT_FUNDS);
                }
            });
            Future<?> t2 = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                for (int i = 0; i < iterations; i++) {
                    TransferResult res = manager.transfer(bob, "Bob", alice, "Alice", 100L);
                    assertTrue(res.isSuccess() || res.status() == OperationStatus.INSUFFICIENT_FUNDS);
                }
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            t1.get(5, TimeUnit.SECONDS);
            t2.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(200_000L, manager.getBalanceCents(alice) + manager.getBalanceCents(bob));
    }

    @Test
    void fourStepResolutionAndRenamePreservesUniquenessAndOfflineBalance(@TempDir Path tempDir) throws Exception {
        Map<String, ResolvedPlayer> online = new ConcurrentHashMap<>();
        Map<String, ResolvedPlayer> cached = new ConcurrentHashMap<>();
        PlayerLookup lookup = new PlayerLookup() {
            @Override
            public Optional<ResolvedPlayer> findOnlineExact(String name) {
                return Optional.ofNullable(online.get(name));
            }

            @Override
            public Optional<ResolvedPlayer> findOfflineCached(String name) {
                return Optional.ofNullable(cached.get(name));
            }
        };

        EconomyManager manager = createManager(tempDir, lookup, true, 100.0, 1_000_000.0);

        // Step 4: Deterministic offline UUID when unknown everywhere
        Optional<ResolvedPlayer> preJoinResolved = manager.resolvePlayer("TestUser");
        assertTrue(preJoinResolved.isPresent());
        UUID offlineTestUuid = UUID.nameUUIDFromBytes("OfflinePlayer:TestUser".getBytes(StandardCharsets.UTF_8));
        assertEquals(offlineTestUuid, preJoinResolved.get().uuid());

        // /eco give before join starts from 0L, then join preserves 500.00
        manager.deposit(offlineTestUuid, "TestUser", 50_000L);
        assertEquals(50_000L, manager.getBalanceCents(offlineTestUuid));
        manager.handlePlayerJoin(offlineTestUuid, "TestUser");
        assertEquals(50_000L, manager.getBalanceCents(offlineTestUuid));

        // Step 3: Case-insensitive DB/cache lookup
        Optional<ResolvedPlayer> caseInsensitive = manager.resolvePlayer("tEsTuSeR");
        assertTrue(caseInsensitive.isPresent());
        assertEquals(offlineTestUuid, caseInsensitive.get().uuid());
        assertEquals("TestUser", caseInsensitive.get().name());

        // Rename TestUser -> RenamedUser, then another player joins as TestUser
        manager.handlePlayerJoin(offlineTestUuid, "RenamedUser");
        UUID newPlayerUuid = UUID.randomUUID();
        manager.handlePlayerJoin(newPlayerUuid, "TestUser");
        assertEquals(50_000L, manager.getBalanceCents(offlineTestUuid));
        assertEquals(10_000L, manager.getBalanceCents(newPlayerUuid));
        assertEquals(newPlayerUuid, manager.resolvePlayer("testuser").orElseThrow().uuid());
        assertEquals(offlineTestUuid, manager.resolvePlayer("renameduser").orElseThrow().uuid());

        // Step 2 & Step 1 priority
        UUID cachedUuid = UUID.randomUUID();
        cached.put("CachedPlayer", new ResolvedPlayer(cachedUuid, "CachedPlayer"));
        assertEquals(cachedUuid, manager.resolvePlayer("CachedPlayer").orElseThrow().uuid());

        UUID onlineUuid = UUID.randomUUID();
        online.put("CachedPlayer", new ResolvedPlayer(onlineUuid, "CachedPlayer"));
        assertEquals(onlineUuid, manager.resolvePlayer("CachedPlayer").orElseThrow().uuid());
    }

    @Test
    void rejectsUnknownOfflinePlayerWhenAllowOfflinePlayersIsFalse(@TempDir Path tempDir) throws Exception {
        EconomyManager manager = createManager(tempDir, emptyLookup(), false, 100.0, 1_000_000.0);
        assertTrue(manager.resolvePlayer("UnknownUser").isEmpty());
    }

    private static PlayerLookup emptyLookup() {
        return new PlayerLookup() {
            @Override
            public Optional<ResolvedPlayer> findOnlineExact(String name) {
                return Optional.empty();
            }

            @Override
            public Optional<ResolvedPlayer> findOfflineCached(String name) {
                return Optional.empty();
            }
        };
    }
}
