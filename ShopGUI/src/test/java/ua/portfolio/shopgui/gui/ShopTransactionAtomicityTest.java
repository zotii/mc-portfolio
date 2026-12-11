package ua.portfolio.shopgui.gui;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.simulate.entity.PlayerSimulation;
import org.mockito.Mockito;
import ua.portfolio.shopgui.ShopGuiPlugin;
import ua.portfolio.shopgui.config.ShopConfig;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ShopTransactionAtomicityTest {

    private ServerMock server;
    private ShopGuiPlugin plugin;
    private Economy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(ShopGuiPlugin.class);

        economy = Mockito.mock(Economy.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.format(anyDouble())).thenAnswer(inv -> String.format("$%.2f", inv.getArgument(0, Double.class)));
        Bukkit.getServicesManager().register(Economy.class, economy, plugin, ServicePriority.Highest);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock openBlocksMenu() {
        PlayerMock player = server.addPlayer("Buyer");
        assertTrue(player.performCommand("shop"));
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);
        server.getScheduler().performOneTick();
        assertInstanceOf(ItemMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());
        return player;
    }

    @Test
    void buySuccessCleanStackAndBalance() {
        PlayerMock player = openBlocksMenu();
        when(economy.has(player, 32.0)).thenReturn(true);
        when(economy.withdrawPlayer(player, 32.0))
                .thenReturn(new EconomyResponse(32.0, 68.0, EconomyResponse.ResponseType.SUCCESS, null));
        when(economy.getBalance(player)).thenReturn(68.0);

        // Slot 11 in blocks = cobblestone 64x for 32.0
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 11);

        verify(economy, times(1)).withdrawPlayer(player, 32.0);
        ItemStack given = player.getInventory().getItem(0);
        assertNotNull(given);
        assertEquals(Material.COBBLESTONE, given.getType());
        assertEquals(64, given.getAmount());
        assertFalse(given.hasItemMeta() && given.getItemMeta().hasLore(),
                "Purchased survival item must be clean without shop price lore");

        String msg = player.nextMessage();
        assertNotNull(msg);
        assertTrue(msg.contains("Bought") && msg.contains("64x"), "Got: " + msg);
    }

    @Test
    void canFitUsesPartialStacksExcludesArmor() {
        // Case A: All 36 storage slots occupied, slot 0 has 32x OAK_LOG -> buying 16x OAK_LOG fits!
        PlayerMock playerA = openBlocksMenu();
        playerA.getInventory().setItem(0, new ItemStack(Material.OAK_LOG, 32));
        for (int i = 1; i < 36; i++) {
            playerA.getInventory().setItem(i, new ItemStack(Material.STONE, 64));
        }
        when(economy.has(playerA, 32.0)).thenReturn(true);
        when(economy.withdrawPlayer(playerA, 32.0))
                .thenReturn(new EconomyResponse(32.0, 100.0, EconomyResponse.ResponseType.SUCCESS, null));

        // Slot 10 in blocks = oak_log 16x for 32.0
        new PlayerSimulation(playerA).simulateInventoryClick(playerA.getOpenInventory(), ClickType.LEFT, 10);

        verify(economy, times(1)).withdrawPlayer(playerA, 32.0);
        assertEquals(48, playerA.getInventory().getItem(0).getAmount());

        // Case B: All 36 storage slots full with STONE, armor/offhand empty -> rejected pre-charge
        PlayerMock playerB = server.addPlayer("FullStorage");
        assertTrue(playerB.performCommand("shop"));
        new PlayerSimulation(playerB).simulateInventoryClick(playerB.getOpenInventory(), ClickType.LEFT, 10);
        server.getScheduler().performOneTick();
        for (int i = 0; i < 36; i++) {
            playerB.getInventory().setItem(i, new ItemStack(Material.STONE, 64));
        }
        when(economy.has(playerB, 32.0)).thenReturn(true);

        new PlayerSimulation(playerB).simulateInventoryClick(playerB.getOpenInventory(), ClickType.LEFT, 10);

        verify(economy, never()).withdrawPlayer(eq(playerB), anyDouble());
        String fullMsg = playerB.nextMessage();
        assertNotNull(fullMsg);
        assertTrue(fullMsg.contains("Not enough inventory space"), "Got: " + fullMsg);
    }

    @Test
    void insufficientFundsAndWithdrawFailure() {
        PlayerMock player = openBlocksMenu();
        when(economy.has(player, 32.0)).thenReturn(false);
        when(economy.getBalance(player)).thenReturn(5.0);

        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);
        verify(economy, never()).withdrawPlayer(eq(player), anyDouble());
        assertNull(player.getInventory().getItem(0));
        String msg1 = player.nextMessage();
        assertNotNull(msg1);
        assertTrue(msg1.contains("Insufficient funds"), "Got: " + msg1);

        when(economy.has(player, 32.0)).thenReturn(true);
        when(economy.withdrawPlayer(player, 32.0))
                .thenReturn(new EconomyResponse(0.0, 50.0, EconomyResponse.ResponseType.FAILURE, "Vault write error"));

        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);
        assertNull(player.getInventory().getItem(0));
        String msg2 = player.nextMessage();
        assertNotNull(msg2);
        assertTrue(msg2.contains("Purchase failed") && msg2.contains("Vault write error"), "Got: " + msg2);
    }

    @Test
    void leftoverRefundsViaDeposit() {
        PlayerMock basePlayer = server.addPlayer("RefundPlayer");
        PlayerMock playerSpy = Mockito.spy(basePlayer);
        PlayerInventory invSpy = Mockito.spy(basePlayer.getInventory());
        doReturn(invSpy).when(playerSpy).getInventory();
        doReturn(new HashMap<>(Map.of(0, new ItemStack(Material.OAK_LOG, 8)))).when(invSpy).addItem(any(ItemStack[].class));

        ShopConfig.ShopItem oakLog = plugin.shopConfig().category("blocks").itemsBySlot().get(10);
        assertNotNull(oakLog);

        when(economy.has(playerSpy, 32.0)).thenReturn(true);
        when(economy.withdrawPlayer(playerSpy, 32.0))
                .thenReturn(new EconomyResponse(32.0, 68.0, EconomyResponse.ResponseType.SUCCESS, null));
        when(economy.depositPlayer(playerSpy, 16.0))
                .thenReturn(new EconomyResponse(16.0, 84.0, EconomyResponse.ResponseType.SUCCESS, null));

        plugin.menuService().handlePurchase(playerSpy, oakLog);

        verify(economy, times(1)).withdrawPlayer(playerSpy, 32.0);
        verify(economy, times(1)).depositPlayer(playerSpy, 16.0);
        String msg = basePlayer.nextMessage();
        assertNotNull(msg);
        assertTrue(msg.contains("Not enough inventory space"), "Got: " + msg);
    }

    @Test
    void sellSuccessMissingDisabledAndRollback() {
        PlayerMock player = openBlocksMenu();

        // 1. Missing items (player has 10 oak logs, needs 16)
        player.getInventory().setItem(0, new ItemStack(Material.OAK_LOG, 10));
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.RIGHT, 10);
        verify(economy, never()).depositPlayer(eq(player), anyDouble());
        assertEquals(10, player.getInventory().getItem(0).getAmount());
        String missingMsg = player.nextMessage();
        assertNotNull(missingMsg);
        assertTrue(missingMsg.contains("need at least"), "Got: " + missingMsg);

        // 2. Deposit failure rolls back removed items
        player.getInventory().setItem(0, new ItemStack(Material.OAK_LOG, 16));
        when(economy.depositPlayer(player, 8.0))
                .thenReturn(new EconomyResponse(0.0, 10.0, EconomyResponse.ResponseType.FAILURE, "Deposit failed"));
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.RIGHT, 10);
        assertNotNull(player.getInventory().getItem(0));
        assertEquals(16, player.getInventory().getItem(0).getAmount(), "Items must be restored on deposit failure");
        String failMsg = player.nextMessage();
        assertNotNull(failMsg);
        assertTrue(failMsg.contains("Sale failed"), "Got: " + failMsg);

        // 3. Successful sell (20 -> 4 left, +8.0 deposited)
        player.getInventory().setItem(0, new ItemStack(Material.OAK_LOG, 20));
        when(economy.depositPlayer(player, 8.0))
                .thenReturn(new EconomyResponse(8.0, 108.0, EconomyResponse.ResponseType.SUCCESS, null));
        when(economy.getBalance(player)).thenReturn(108.0);
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.RIGHT, 10);
        verify(economy, times(2)).depositPlayer(player, 8.0);
        assertEquals(4, player.getInventory().getItem(0).getAmount());
        String soldMsg = player.nextMessage();
        assertNotNull(soldMsg);
        assertTrue(soldMsg.contains("Sold") && soldMsg.contains("16x"), "Got: " + soldMsg);

        // 4. Sell disabled item
        plugin.getConfig().set("categories.blocks.items.oak_log.sell-price", -1.0);
        plugin.saveConfig();
        server.dispatchCommand(server.getConsoleSender(), "shop reload");
        player.performCommand("shop");
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);
        server.getScheduler().performOneTick();
        // Consume reload/closed message if present
        while (player.nextMessage() != null) {
            // drain queue
        }
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.RIGHT, 10);
        String disabledMsg = player.nextMessage();
        assertNotNull(disabledMsg);
        assertTrue(disabledMsg.contains("cannot be sold"), "Got: " + disabledMsg);
    }

    @Test
    void handlesEconomyUnavailableGracefullyDuringTransaction() {
        PlayerMock player = openBlocksMenu();
        Bukkit.getServicesManager().unregisterAll(plugin);
        assertFalse(plugin.economyHook().isAvailable());

        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);
        String buyUnavailable = player.nextMessage();
        assertNotNull(buyUnavailable);
        assertTrue(buyUnavailable.contains("unavailable"), "Got: " + buyUnavailable);
        assertNull(player.getInventory().getItem(0));

        player.getInventory().setItem(0, new ItemStack(Material.OAK_LOG, 16));
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.RIGHT, 10);
        String sellUnavailable = player.nextMessage();
        assertNotNull(sellUnavailable);
        assertTrue(sellUnavailable.contains("unavailable"), "Got: " + sellUnavailable);
        assertEquals(16, player.getInventory().getItem(0).getAmount());
    }
}
