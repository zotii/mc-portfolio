package ua.portfolio.shopgui.command;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.simulate.entity.PlayerSimulation;
import org.mockito.Mockito;
import ua.portfolio.shopgui.ShopGuiPlugin;
import ua.portfolio.shopgui.gui.CategoryMenuHolder;
import ua.portfolio.shopgui.gui.ItemMenuHolder;
import ua.portfolio.shopgui.gui.ShopHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class ShopCommandAndMenuTest {

    private ServerMock server;
    private ShopGuiPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(ShopGuiPlugin.class);

        Economy economy = Mockito.mock(Economy.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.format(Mockito.anyDouble())).thenAnswer(inv -> String.format("$%.2f", inv.getArgument(0, Double.class)));
        Bukkit.getServicesManager().register(Economy.class, economy, plugin, ServicePriority.Highest);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void commandPermissionsAndConsoleGuard() {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        assertTrue(server.dispatchCommand(console, "shop"));
        String consoleMsg = console.nextMessage();
        assertNotNull(consoleMsg);
        assertTrue(consoleMsg.contains("Only players"), "Console /shop should receive player-only message, got: " + consoleMsg);

        PlayerMock noUsePlayer = server.addPlayer("NoUsePlayer");
        noUsePlayer.addAttachment(plugin, "shopgui.use", false);
        assertTrue(noUsePlayer.performCommand("shop"));
        String noUseMsg = noUsePlayer.nextMessage();
        assertNotNull(noUseMsg);
        assertTrue(noUseMsg.contains("do not have permission"), "Expected no-permission message, got: " + noUseMsg);
        assertTrue(noUsePlayer.getOpenInventory() == null
                || noUsePlayer.getOpenInventory().getTopInventory() == null
                || !(noUsePlayer.getOpenInventory().getTopInventory().getHolder() instanceof ShopHolder));

        PlayerMock normalPlayer = server.addPlayer("NormalPlayer");
        assertTrue(normalPlayer.performCommand("shop reload"));
        String noAdminMsg = normalPlayer.nextMessage();
        assertNotNull(noAdminMsg);
        assertTrue(noAdminMsg.contains("do not have permission"), "Expected no-permission for reload, got: " + noAdminMsg);

        assertTrue(normalPlayer.performCommand("shop invalidarg"));
        String usageMsg = normalPlayer.nextMessage();
        assertNotNull(usageMsg);
        assertTrue(usageMsg.contains("Usage:"), "Expected usage message, got: " + usageMsg);

        PluginCommand shopCmd = plugin.getCommand("shop");
        assertNotNull(shopCmd);
        assertEquals(List.of(), shopCmd.tabComplete(normalPlayer, "shop", new String[]{""}));
        assertEquals(List.of("reload"), shopCmd.tabComplete(console, "shop", new String[]{""}));
    }

    @Test
    void opensMainCategoryAndBackOnNextTick() {
        PlayerMock player = server.addPlayer("Shopper");
        assertTrue(player.performCommand("shop"));

        assertInstanceOf(CategoryMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());

        PlayerSimulation simulation = new PlayerSimulation(player);
        simulation.simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);

        // Transition must happen on the next tick, never synchronously
        assertInstanceOf(CategoryMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());

        server.getScheduler().performOneTick();
        assertInstanceOf(ItemMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());
        ItemMenuHolder itemHolder = (ItemMenuHolder) player.getOpenInventory().getTopInventory().getHolder();
        assertEquals("blocks", itemHolder.categoryId());

        // Click back button at slot 22
        simulation.simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, itemHolder.backSlot());
        assertInstanceOf(ItemMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());

        server.getScheduler().performOneTick();
        assertInstanceOf(CategoryMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());
    }

    @Test
    void categoryPermissionEnforced() {
        plugin.getConfig().set("categories.vip.name", "&dVIP");
        plugin.getConfig().set("categories.vip.icon", "NETHER_STAR");
        plugin.getConfig().set("categories.vip.slot", 13);
        plugin.getConfig().set("categories.vip.permission", "shopgui.vip");
        plugin.getConfig().set("categories.vip.title", "&dVIP Shop");
        plugin.getConfig().set("categories.vip.size", 27);
        plugin.getConfig().set("categories.vip.back-slot", 22);
        plugin.getConfig().set("categories.vip.items.beacon.material", "BEACON");
        plugin.getConfig().set("categories.vip.items.beacon.amount", 1);
        plugin.getConfig().set("categories.vip.items.beacon.slot", 13);
        plugin.getConfig().set("categories.vip.items.beacon.buy-price", 1000.0);
        plugin.saveConfig();

        assertTrue(server.dispatchCommand(server.getConsoleSender(), "shop reload"));

        PlayerMock pleb = server.addPlayer("Pleb");
        assertTrue(pleb.performCommand("shop"));
        PlayerSimulation plebSim = new PlayerSimulation(pleb);
        plebSim.simulateInventoryClick(pleb.getOpenInventory(), ClickType.LEFT, 13);
        server.getScheduler().performOneTick();

        assertInstanceOf(CategoryMenuHolder.class, pleb.getOpenInventory().getTopInventory().getHolder());
        String deniedMsg = pleb.nextMessage();
        assertNotNull(deniedMsg);
        assertTrue(deniedMsg.contains("do not have permission to open"), "Got: " + deniedMsg);

        PlayerMock vip = server.addPlayer("VipPlayer");
        vip.addAttachment(plugin, "shopgui.vip", true);
        assertTrue(vip.performCommand("shop"));
        new PlayerSimulation(vip).simulateInventoryClick(vip.getOpenInventory(), ClickType.LEFT, 13);
        server.getScheduler().performOneTick();

        assertInstanceOf(ItemMenuHolder.class, vip.getOpenInventory().getTopInventory().getHolder());
    }

    @Test
    void reloadClosesOpenShopInventoriesAndRejectsStaleClicks() {
        PlayerMock player = server.addPlayer("Browser");
        assertTrue(player.performCommand("shop"));
        new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, 10);
        server.getScheduler().performOneTick();
        assertInstanceOf(ItemMenuHolder.class, player.getOpenInventory().getTopInventory().getHolder());
        var staleView = player.getOpenInventory();

        assertTrue(server.dispatchCommand(server.getConsoleSender(), "shop reload"));

        assertTrue(player.getOpenInventory() == null
                || player.getOpenInventory().getTopInventory() == null
                || !(player.getOpenInventory().getTopInventory().getHolder() instanceof ShopHolder),
                "Open shop inventory must be closed on /shop reload");
        String closedMsg = player.nextMessage();
        assertNotNull(closedMsg);
        assertTrue(closedMsg.contains("reloaded"), "Got: " + closedMsg);

        // Clicking an old-generation ShopHolder view must cancel and schedule close
        var staleClick = new PlayerSimulation(player).simulateInventoryClick(staleView, ClickType.LEFT, 10);
        assertTrue(staleClick.isCancelled());
        server.getScheduler().performOneTick();
        String staleClosedMsg = player.nextMessage();
        assertNotNull(staleClosedMsg);
        assertTrue(staleClosedMsg.contains("reloaded"), "Got: " + staleClosedMsg);
    }
}
