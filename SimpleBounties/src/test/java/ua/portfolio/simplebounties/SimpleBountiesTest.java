package ua.portfolio.simplebounties;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.Mockito;
import ua.portfolio.simplebounties.model.BountyModels.BountyEntry;
import ua.portfolio.simplebounties.model.BountyModels.HunterStats;
import ua.portfolio.simplebounties.model.BountyModels.SortMode;
import ua.portfolio.simplebounties.service.BountyService;
import ua.portfolio.simplebounties.service.BountyService.BountyGuiHolder;
import ua.portfolio.simplebounties.storage.SqliteBountyStorage;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@SuppressWarnings("deprecation")
class SimpleBountiesTest {

    private ServerMock server;
    private SimpleBountiesPlugin plugin;
    private Economy mockEco;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        mockEco = Mockito.mock(Economy.class);
        when(mockEco.has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        when(mockEco.withdrawPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 10000, EconomyResponse.ResponseType.SUCCESS, ""));
        when(mockEco.depositPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 10000, EconomyResponse.ResponseType.SUCCESS, ""));

        plugin = MockBukkit.load(SimpleBountiesPlugin.class);
        Bukkit.getServicesManager().register(Economy.class, mockEco, plugin, ServicePriority.Normal);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void parsePositiveCentsRejectsInvalidAndExtremeInputs() {
        assertEquals(5000L, BountyService.parsePositiveCents("50"));
        assertEquals(12345L, BountyService.parsePositiveCents("123.45"));
        assertEquals(-1L, BountyService.parsePositiveCents("0"));
        assertEquals(-1L, BountyService.parsePositiveCents("-10"));
        assertEquals(-1L, BountyService.parsePositiveCents("10.123"));
        assertEquals(-1L, BountyService.parsePositiveCents("NaN"));
        assertEquals(-1L, BountyService.parsePositiveCents("1e2147483647"));
    }

    @Test
    void setAndStackBountyWithdrawsWithCreationTax() {
        PlayerMock setter1 = server.addPlayer("SetterOne");
        PlayerMock setter2 = server.addPlayer("SetterTwo");
        PlayerMock target = server.addPlayer("TargetPlayer");

        assertTrue(plugin.getBountyService().setBounty(setter1, target, "100"));
        // 100 + 5% creation tax = 105.00 withdrawn
        verify(mockEco).withdrawPlayer(eq(setter1), eq(105.0d));

        assertTrue(plugin.getBountyService().setBounty(setter2, target, "250"));
        // 250 + 5% creation tax = 262.50 withdrawn
        verify(mockEco).withdrawPlayer(eq(setter2), eq(262.5d));

        BountyEntry active = plugin.getStorage().getBounty(target.getUniqueId(), System.currentTimeMillis());
        assertNotNull(active);
        assertEquals(35000L, active.totalCents());
        assertEquals(2, active.contributors());
    }

    @Test
    void rejectsSelfBountyMinMaxAndCooldown() {
        PlayerMock setter = server.addPlayer("CooldownUser");
        PlayerMock target = server.addPlayer("AnotherTarget");

        // Self bounty blocked
        assertFalse(plugin.getBountyService().setBounty(setter, setter, "100"));
        // Below min ($50 default) blocked
        assertFalse(plugin.getBountyService().setBounty(setter, target, "49.99"));
        // Above max ($1,000,000 default) blocked
        assertFalse(plugin.getBountyService().setBounty(setter, target, "1000001"));

        // First valid bounty succeeds and triggers 30s cooldown
        assertTrue(plugin.getBountyService().setBounty(setter, target, "100"));
        assertFalse(plugin.getBountyService().setBounty(setter, target, "100"));
        verify(mockEco, times(1)).withdrawPlayer(any(OfflinePlayer.class), anyDouble());
    }

    @Test
    void atomicPvpKillClaimPreventsDoublePayoutAndUpdatesHunterStats() {
        PlayerMock setter = server.addPlayer("RichSetter");
        PlayerMock victim = server.addPlayer("HuntedOne");
        PlayerMock killer = server.addPlayer("BountyHunter");

        assertTrue(plugin.getBountyService().setBounty(setter, victim, "500"));

        Player victimSpy = Mockito.spy(victim);
        Player killerSpy = Mockito.spy(killer);
        when(victimSpy.getAddress()).thenReturn(new InetSocketAddress("10.10.0.1", 25565));
        when(killerSpy.getAddress()).thenReturn(new InetSocketAddress("10.10.0.2", 25565));

        assertTrue(plugin.getBountyService().handlePvpKill(victimSpy, killerSpy));
        // Second simultaneous claim must fail atomically
        assertFalse(plugin.getBountyService().handlePvpKill(victimSpy, killerSpy));

        verify(mockEco, times(1)).depositPlayer(eq(killerSpy), eq(500.0d));
        assertNull(plugin.getStorage().getBounty(victim.getUniqueId(), System.currentTimeMillis()));

        HunterStats stats = plugin.getStorage().getHunterStats(killer.getUniqueId());
        assertNotNull(stats);
        assertEquals(1, stats.claimedCount());
        assertEquals(50000L, stats.totalEarnedCents());
    }

    @Test
    void sameIpAntiFarmBlocksBountyClaim() {
        PlayerMock setter = server.addPlayer("AltSetter");
        PlayerMock victim = server.addPlayer("AltVictim");
        PlayerMock killer = server.addPlayer("AltKiller");

        assertTrue(plugin.getBountyService().setBounty(setter, victim, "200"));

        Player victimSpy = Mockito.spy(victim);
        Player killerSpy = Mockito.spy(killer);
        InetSocketAddress sharedIp = new InetSocketAddress("192.168.1.55", 25565);
        when(victimSpy.getAddress()).thenReturn(sharedIp);
        when(killerSpy.getAddress()).thenReturn(sharedIp);

        assertFalse(plugin.getBountyService().handlePvpKill(victimSpy, killerSpy));
        verify(mockEco, never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
        assertNotNull(plugin.getStorage().getBounty(victim.getUniqueId(), System.currentTimeMillis()));
    }

    @Test
    void adminRemoveAndCommandTopAndReloadWork() {
        PlayerMock admin = server.addPlayer("AdminUser");
        admin.setOp(true);
        PlayerMock target = server.addPlayer("WantedGuy");

        assertTrue(plugin.getBountyService().setBounty(admin, target, "250"));
        assertTrue(server.dispatchCommand(admin, "bounty remove WantedGuy"));
        assertNull(plugin.getStorage().getBounty(target.getUniqueId(), System.currentTimeMillis()));

        assertTrue(server.dispatchCommand(admin, "bounty top"));
        assertTrue(server.dispatchCommand(admin, "bounty reload"));

        PlayerMock regular = server.addPlayer("RegularUser");
        assertTrue(plugin.getCommand("bounty").getTabCompleter()
                .onTabComplete(regular, plugin.getCommand("bounty"), "bounty", new String[]{""})
                .stream().noneMatch(s -> s.equals("remove") || s.equals("reload")));
    }

    @Test
    void guiClickDragExploitProtectionAndPaginationSortWork() {
        PlayerMock viewer = server.addPlayer("GuiViewer");
        plugin.getBountyService().openBountyGui(viewer, 1, SortMode.HIGHEST);

        InventoryView view = viewer.getOpenInventory();
        assertTrue(view.getTopInventory().getHolder() instanceof BountyGuiHolder);
        BountyGuiHolder initialHolder = (BountyGuiHolder) view.getTopInventory().getHolder();
        assertEquals(SortMode.HIGHEST, initialHolder.getSortMode());

        // Click slot 49 (info book) -> must be cancelled
        InventoryClickEvent infoClick = new InventoryClickEvent(
                view, InventoryType.SlotType.CONTAINER, BountyService.SLOT_INFO,
                ClickType.LEFT, InventoryAction.PICKUP_ALL
        );
        server.getPluginManager().callEvent(infoClick);
        assertTrue(infoClick.isCancelled());

        // Click slot 50 (sort toggle) -> switches to NEWEST and cancels
        InventoryClickEvent sortClick = new InventoryClickEvent(
                view, InventoryType.SlotType.CONTAINER, BountyService.SLOT_SORT,
                ClickType.LEFT, InventoryAction.PICKUP_ALL
        );
        server.getPluginManager().callEvent(sortClick);
        assertTrue(sortClick.isCancelled());
        BountyGuiHolder sortedHolder = (BountyGuiHolder) viewer.getOpenInventory().getTopInventory().getHolder();
        assertEquals(SortMode.NEWEST, sortedHolder.getSortMode());

        // Drag across GUI -> must be cancelled
        InventoryDragEvent drag = new InventoryDragEvent(
                viewer.getOpenInventory(), null, new ItemStack(Material.DIAMOND),
                false, Map.of(0, new ItemStack(Material.DIAMOND))
        );
        server.getPluginManager().callEvent(drag);
        assertTrue(drag.isCancelled());
    }

    @Test
    void expirySweeperAndSqliteRestartPersistence(@TempDir Path tempDir) throws Exception {
        Path dbPath = tempDir.resolve("bounties.db");
        Logger log = Logger.getLogger("SimpleBountiesTest");
        SqliteBountyStorage storage1 = new SqliteBountyStorage(dbPath.toFile(), log);
        storage1.init();

        UUID targetId = UUID.randomUUID();
        UUID expiredId = UUID.randomUUID();
        UUID hunterId = UUID.randomUUID();
        long now = System.currentTimeMillis();

        storage1.addBounty(targetId, "ActiveTarget", 75000L, now, now + 60_000L, 10_000_000L);
        storage1.addBounty(expiredId, "ExpiredTarget", 25000L, now - 10_000L, now - 1_000L, 10_000_000L);
        storage1.recordHunterClaim(hunterId, "AceHunter", 120000L);

        List<BountyEntry> purged = storage1.purgeExpired(now);
        assertEquals(1, purged.size());
        assertEquals("ExpiredTarget", purged.get(0).targetName());
        storage1.shutdown();

        SqliteBountyStorage storage2 = new SqliteBountyStorage(dbPath.toFile(), log);
        storage2.init();
        try {
            BountyEntry persisted = storage2.getBounty(targetId, now + 1000L);
            assertNotNull(persisted);
            assertEquals(75000L, persisted.totalCents());
            assertNull(storage2.getBounty(expiredId, now + 1000L));

            List<HunterStats> top = storage2.getTopHunters(5);
            assertEquals(1, top.size());
            assertEquals("AceHunter", top.get(0).playerName());
            assertEquals(120000L, top.get(0).totalEarnedCents());
        } finally {
            storage2.shutdown();
        }
    }

    @Test
    void bountyCheckCommandShowsActiveAndMissingSafely() {
        PlayerMock setter = server.addPlayer("CheckerSetter");
        PlayerMock target = server.addPlayer("CheckerTarget");

        assertTrue(server.dispatchCommand(setter, "bounty check CheckerTarget"));
        assertTrue(plugin.getBountyService().setBounty(setter, target, "75"));
        assertTrue(server.dispatchCommand(setter, "bounty check CheckerTarget"));
        assertNotNull(plugin.getStorage().getBounty(target.getUniqueId(), System.currentTimeMillis()));
    }

    @Test
    void failedVaultDepositRollsBackClaimedBountySafely() {
        PlayerMock setter = server.addPlayer("RollbackSetter");
        PlayerMock victim = server.addPlayer("RollbackVictim");
        PlayerMock killer = server.addPlayer("RollbackKiller");

        assertTrue(plugin.getBountyService().setBounty(setter, victim, "300"));
        when(mockEco.depositPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Economy error"));

        Player victimSpy = Mockito.spy(victim);
        Player killerSpy = Mockito.spy(killer);
        when(victimSpy.getAddress()).thenReturn(new InetSocketAddress("10.20.0.1", 25565));
        when(killerSpy.getAddress()).thenReturn(new InetSocketAddress("10.20.0.2", 25565));

        assertFalse(plugin.getBountyService().handlePvpKill(victimSpy, killerSpy));
        // Bounty must be restored in RAM/storage because killer did not receive money
        BountyEntry restored = plugin.getStorage().getBounty(victim.getUniqueId(), System.currentTimeMillis());
        assertNotNull(restored);
        assertEquals(30000L, restored.totalCents());
        assertNull(plugin.getStorage().getHunterStats(killer.getUniqueId()));
    }
}
