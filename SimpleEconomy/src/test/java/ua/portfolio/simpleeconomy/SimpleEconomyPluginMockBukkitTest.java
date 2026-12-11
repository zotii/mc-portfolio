package ua.portfolio.simpleeconomy;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.simpleeconomy.service.EconomyManager;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SimpleEconomyPluginMockBukkitTest {

    private ServerMock server;
    private SimpleEconomyPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin("Vault");
        plugin = MockBukkit.load(SimpleEconomyPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void persistsBalancesAcrossPluginDisableAndReenable() {
        server.dispatchCommand(server.getConsoleSender(), "eco set Alice 250.75");
        assertEquals(25_075L, plugin.getEconomyManager().getBalanceCents(
                plugin.getEconomyManager().resolvePlayer("Alice").orElseThrow().uuid()));

        server.getPluginManager().disablePlugin(plugin);
        server.getPluginManager().enablePlugin(plugin);

        UUID aliceUuid = plugin.getEconomyManager().resolvePlayer("Alice").orElseThrow().uuid();
        assertEquals(25_075L, plugin.getEconomyManager().getBalanceCents(aliceUuid));
    }

    @Test
    void playerJoinInitializesStartingBalanceAndPreservesOnRejoin() {
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals(10_000L, plugin.getEconomyManager().getBalanceCents(alice.getUniqueId()));

        plugin.getEconomyManager().deposit(alice.getUniqueId(), "Alice", 2500L);
        alice.disconnect();
        alice.reconnect();

        assertEquals(12_500L, plugin.getEconomyManager().getBalanceCents(alice.getUniqueId()));
    }

    @Test
    void balancePayAndEcoCommandsRespectPermissionsAndEdgeCases() {
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        alice.setOp(false);
        bob.setOp(false);

        // /balance self
        assertTrue(alice.performCommand("balance"));
        assertTrue(nextPlain(alice).contains("$100.00"));

        // /bal alias
        assertTrue(alice.performCommand("bal"));
        assertTrue(nextPlain(alice).contains("$100.00"));

        // /balance other without permission -> denied
        assertTrue(alice.performCommand("balance Bob"));
        assertTrue(nextPlain(alice).toLowerCase().contains("permission"));

        // /balance other with permission -> succeeds
        alice.addAttachment(plugin, "simpleeconomy.balance.others", true);
        assertTrue(alice.performCommand("balance Bob"));
        assertTrue(nextPlain(alice).contains("Bob's balance: $100.00"));

        // Console /balance without args shows usage, with arg shows balance
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "balance"));
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "balance Alice"));

        // /pay self -> rejected
        assertTrue(alice.performCommand("pay Alice 10"));
        assertTrue(nextPlain(alice).toLowerCase().contains("yourself"));

        // /pay invalid amounts -> rejected
        assertTrue(alice.performCommand("pay Bob 0"));
        assertTrue(nextPlain(alice).toLowerCase().contains("invalid"));
        assertTrue(alice.performCommand("pay Bob -5"));
        assertTrue(nextPlain(alice).toLowerCase().contains("invalid"));
        assertTrue(alice.performCommand("pay Bob NaN"));
        assertTrue(nextPlain(alice).toLowerCase().contains("invalid"));
        assertTrue(alice.performCommand("pay Bob 0.004"));
        assertTrue(nextPlain(alice).toLowerCase().contains("invalid"));

        // /pay insufficient funds -> rejected
        assertTrue(alice.performCommand("pay Bob 999"));
        assertTrue(nextPlain(alice).toLowerCase().contains("insufficient"));

        // /pay from console -> player-only
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "pay Bob 10"));

        // /pay valid -> atomic transfer + notifications
        assertTrue(alice.performCommand("pay Bob 25.50"));
        assertTrue(nextPlain(alice).contains("Sent $25.50 to Bob"));
        assertTrue(nextPlain(bob).contains("Received $25.50 from Alice"));
        assertEquals(7_450L, plugin.getEconomyManager().getBalanceCents(alice.getUniqueId()));
        assertEquals(12_550L, plugin.getEconomyManager().getBalanceCents(bob.getUniqueId()));

        // /eco non-op denied
        assertTrue(alice.performCommand("eco give Bob 10"));
        assertTrue(nextPlain(alice).toLowerCase().contains("permission"));

        // /eco give|take|set from console
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "eco give Bob 10.25"));
        assertEquals(13_575L, plugin.getEconomyManager().getBalanceCents(bob.getUniqueId()));

        assertTrue(server.dispatchCommand(server.getConsoleSender(), "eco take Bob 200"));
        assertEquals(13_575L, plugin.getEconomyManager().getBalanceCents(bob.getUniqueId()));

        assertTrue(server.dispatchCommand(server.getConsoleSender(), "eco take Bob 35.75"));
        assertEquals(10_000L, plugin.getEconomyManager().getBalanceCents(bob.getUniqueId()));

        assertTrue(server.dispatchCommand(server.getConsoleSender(), "eco set Bob 0"));
        assertEquals(0L, plugin.getEconomyManager().getBalanceCents(bob.getUniqueId()));
    }

    @Test
    void vaultProviderRegistersHighestAndHandlesNullNameOfflinePlayerAndStrings() {
        RegisteredServiceProvider<Economy> registration = server.getServicesManager().getRegistration(Economy.class);
        assertNotNull(registration);
        assertEquals(ServicePriority.Highest, registration.getPriority());

        Economy economy = registration.getProvider();
        assertTrue(economy.isEnabled());
        assertEquals("SimpleEconomy", economy.getName());
        assertFalse(economy.hasBankSupport());
        assertEquals(2, economy.fractionalDigits());
        assertEquals("$1,234.50", economy.format(1234.5d));
        assertEquals("Dollar", economy.currencyNameSingular());
        assertEquals("Dollars", economy.currencyNamePlural());

        // OfflinePlayer with null getName() proves AbstractEconomy's getName() fallback is overridden
        UUID uuidOnlyId = UUID.randomUUID();
        OfflinePlayer uuidOnly = mock(OfflinePlayer.class);
        when(uuidOnly.getUniqueId()).thenReturn(uuidOnlyId);
        when(uuidOnly.getName()).thenReturn(null);

        assertFalse(economy.hasAccount(uuidOnly));
        assertEquals(0.0d, economy.getBalance(uuidOnly));
        assertTrue(economy.createPlayerAccount(uuidOnly));
        assertTrue(economy.hasAccount(uuidOnly));
        assertEquals(100.0d, economy.getBalance(uuidOnly));

        EconomyResponse dep = economy.depositPlayer(uuidOnly, 50.25d);
        assertTrue(dep.transactionSuccess());
        assertEquals(50.25d, dep.amount);
        assertEquals(150.25d, dep.balance);
        assertNull(dep.errorMessage);

        assertTrue(economy.has(uuidOnly, 150.25d));
        assertFalse(economy.has(uuidOnly, 150.26d));
        assertFalse(economy.has(uuidOnly, Double.NaN));
        assertFalse(economy.has(uuidOnly, -1.0d));

        EconomyResponse wd = economy.withdrawPlayer(uuidOnly, 50.25d);
        assertTrue(wd.transactionSuccess());
        assertEquals(100.0d, wd.balance);

        EconomyResponse invalidSubCent = economy.depositPlayer(uuidOnly, 0.004d);
        assertFalse(invalidSubCent.transactionSuccess());
        assertEquals(ResponseType.FAILURE, invalidSubCent.type);

        // Deprecated String + world overloads on fresh offline name start from 0L
        EconomyResponse strDep = economy.depositPlayer("OfflineShopper", 12.34d);
        assertTrue(strDep.transactionSuccess());
        assertEquals(12.34d, strDep.balance);
        EconomyResponse worldWd = economy.withdrawPlayer("OfflineShopper", "world_nether", 2.34d);
        assertTrue(worldWd.transactionSuccess());
        assertEquals(10.0d, economy.getBalance("OfflineShopper", "world_the_end"));

        // Bank methods return NOT_IMPLEMENTED
        assertTrue(economy.getBanks().isEmpty());
        assertEquals(ResponseType.NOT_IMPLEMENTED, economy.bankBalance("guild").type);
        assertEquals(ResponseType.NOT_IMPLEMENTED, economy.createBank("guild", uuidOnly).type);
    }

    @Test
    void respectsAllowOfflinePlayersFalseAndTabCompletion() {
        plugin.getConfig().set("allow-offline-players", false);
        plugin.saveConfig();
        server.getPluginManager().disablePlugin(plugin);
        server.getPluginManager().enablePlugin(plugin);

        PlayerMock alice = server.addPlayer("Alice");
        alice.setOp(true);
        assertTrue(alice.performCommand("eco give GhostPlayer 10"));
        assertTrue(nextPlain(alice).toLowerCase().contains("could not be found"));

        List<String> ecoSubs = server.getCommandTabComplete(alice, "eco g");
        assertEquals(List.of("give"), ecoSubs);

        List<String> balPlayers = server.getCommandTabComplete(alice, "balance Al");
        assertTrue(balPlayers.contains("Alice"));

        List<String> payPlayers = server.getCommandTabComplete(alice, "pay ");
        assertFalse(payPlayers.contains("Alice"));
        List<String> payAmounts = server.getCommandTabComplete(alice, "pay Bob 1");
        assertTrue(payAmounts.contains("10"));
    }

    @Test
    void resolvesDisconnectedCachedPlayerViaBukkitCache() {
        PlayerMock charlie = server.addPlayer("Charlie");
        UUID charlieUuid = charlie.getUniqueId();
        charlie.disconnect();

        assertTrue(server.dispatchCommand(server.getConsoleSender(), "eco give Charlie 45.25"));
        assertEquals(14_525L, plugin.getEconomyManager().getBalanceCents(charlieUuid));
    }

    @Test
    void offlineDepositBeforeCachedPlayerJoinsDoesNotOverwriteWithStartingBalance() {
        String offlineName = "EarlyBird";
        UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + offlineName).getBytes(StandardCharsets.UTF_8));
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "eco give EarlyBird 500"));
        assertEquals(50_000L, plugin.getEconomyManager().getBalanceCents(offlineUuid));

        plugin.getEconomyManager().handlePlayerJoin(offlineUuid, offlineName);
        assertEquals(50_000L, plugin.getEconomyManager().getBalanceCents(offlineUuid));
    }

    private static String nextPlain(PlayerMock player) {
        Component msg = player.nextComponentMessage();
        assertNotNull(msg, "Expected a chat message for " + player.getName());
        return PlainTextComponentSerializer.plainText().serialize(msg);
    }
}
