package ua.portfolio.simplecrates;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.simplecrates.model.CrateModels.CrateDefinition;
import ua.portfolio.simplecrates.model.CrateModels.CrateReward;
import ua.portfolio.simplecrates.service.CrateService;
import ua.portfolio.simplecrates.service.CrateService.DailyClaimResult;
import ua.portfolio.simplecrates.service.CrateService.PreviewHolder;
import ua.portfolio.simplecrates.service.CrateService.SpinHolder;
import ua.portfolio.simplecrates.storage.SqliteCrateStorage;

import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class SimpleCratesTest {

    private ServerMock server;
    private SimpleCratesPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(SimpleCratesPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void loadsDefaultCratesAndWeightedRollWorks() {
        CrateDefinition vote = plugin.getCrateConfig().getCrate("vote");
        CrateDefinition mythic = plugin.getCrateConfig().getCrate("mythic");
        assertNotNull(vote);
        assertNotNull(mythic);
        assertEquals(5, vote.rewards().size());
        assertEquals(100.0, vote.totalWeight(), 1e-6);

        Random rng = new Random(42L);
        for (int i = 0; i < 100; i++) {
            CrateReward rolled = vote.roll(rng);
            assertNotNull(rolled);
            assertTrue(vote.chancePercent(rolled) > 0.0);
        }
    }

    @Test
    void physicalKeyHasUnforgeablePdcTag() {
        CrateDefinition vote = plugin.getCrateConfig().getCrate("vote");
        ItemStack genuineKey = plugin.getCrateService().createPhysicalKey(vote, 1);
        assertEquals("vote", plugin.getCrateService().readPhysicalKeyCrateId(genuineKey));

        // Forged key renamed to look identical lacks PDC tag -> must be rejected
        ItemStack forged = new ItemStack(Material.TRIPWIRE_HOOK, 1);
        ItemMeta meta = forged.getItemMeta();
        meta.displayName(genuineKey.getItemMeta().displayName());
        forged.setItemMeta(meta);
        assertNull(plugin.getCrateService().readPhysicalKeyCrateId(forged));
    }

    @Test
    void giveKeyVirtualAndPhysicalAndPreviewWork() {
        PlayerMock player = server.addPlayer("CrateTester");

        // Give virtual key from console
        assertTrue(server.dispatchCommand(server.getConsoleSender(), "crate givekey CrateTester vote 2 virtual"));
        assertEquals(2, plugin.getStorage().getVirtualKeys(player.getUniqueId(), "vote"));

        // Open preview GUI
        assertTrue(server.dispatchCommand(player, "crate preview vote"));
        assertInstanceOf(PreviewHolder.class, player.getOpenInventory().getTopInventory().getHolder());
        player.closeInventory();

        // Open crate using virtual key -> consumes 1 virtual key and opens SpinHolder
        assertTrue(server.dispatchCommand(player, "crate open vote"));
        assertEquals(1, plugin.getStorage().getVirtualKeys(player.getUniqueId(), "vote"));
        assertInstanceOf(SpinHolder.class, player.getOpenInventory().getTopInventory().getHolder());

        // Closing early delivers reward immediately and marks granted (no double grant)
        SpinHolder spin = (SpinHolder) player.getOpenInventory().getTopInventory().getHolder();
        player.closeInventory();
        assertFalse(spin.markGranted(), "Reward should already have been granted on close");
    }

    @Test
    void physicalKeyInHandIsConsumedBeforeVirtualKeys() {
        PlayerMock player = server.addPlayer("KeyPlayer");
        plugin.getStorage().addVirtualKeys(player.getUniqueId(), "vote", 1);

        CrateDefinition vote = plugin.getCrateConfig().getCrate("vote");
        player.getInventory().setItemInMainHand(plugin.getCrateService().createPhysicalKey(vote, 2));

        assertTrue(plugin.getCrateService().tryOpenCrate(player, vote));
        assertEquals(1, player.getInventory().getItemInMainHand().getAmount());
        assertEquals(1, plugin.getStorage().getVirtualKeys(player.getUniqueId(), "vote"));
    }

    @Test
    void dailyRewardCooldownAndStreakProgressionWork() {
        PlayerMock player = server.addPlayer("DailyPlayer");
        long t0 = 1_700_000_000_000L;

        DailyClaimResult day1 = plugin.getCrateService().claimDaily(player, t0);
        assertTrue(day1.success());
        assertEquals(1, day1.streakDay());
        assertEquals(1, plugin.getStorage().getVirtualKeys(player.getUniqueId(), "vote"));

        // Claiming 1 hour later is blocked by 24h cooldown
        DailyClaimResult tooEarly = plugin.getCrateService().claimDaily(player, t0 + 3600_000L);
        assertFalse(tooEarly.success());
        assertTrue(tooEarly.remainingMs() > 0L);

        // Claiming 25 hours later advances streak to Day 2
        DailyClaimResult day2 = plugin.getCrateService().claimDaily(player, t0 + 25L * 3600_000L);
        assertTrue(day2.success());
        assertEquals(2, day2.streakDay());

        // Claiming 72 hours later (>48h reset window) resets streak back to Day 1
        DailyClaimResult resetDay = plugin.getCrateService().claimDaily(player, t0 + (25L + 72L) * 3600_000L);
        assertTrue(resetDay.success());
        assertEquals(1, resetDay.streakDay());
    }

    @Test
    void sqliteStoragePersistsKeysAndStreaksAcrossReopen(@TempDir Path tempDir) throws Exception {
        UUID id = UUID.randomUUID();
        SqliteCrateStorage db1 = new SqliteCrateStorage(tempDir.resolve("crates.db").toFile(), Logger.getLogger("test"));
        db1.init();
        db1.addVirtualKeys(id, "mythic", 5);
        assertTrue(db1.consumeVirtualKey(id, "mythic"));
        db1.saveDailyClaim(id, 123456789L, 4);
        db1.shutdown();

        SqliteCrateStorage db2 = new SqliteCrateStorage(tempDir.resolve("crates.db").toFile(), Logger.getLogger("test"));
        db2.init();
        assertEquals(4, db2.getVirtualKeys(id, "mythic"));
        SqliteCrateStorage.DailyClaimRecord rec = db2.getDailyClaim(id);
        assertNotNull(rec);
        assertEquals(123456789L, rec.lastClaimMs());
        assertEquals(4, rec.streakDay());
        db2.shutdown();
    }

    @Test
    void formatDurationOutputsReadableStrings() {
        assertEquals("2h 30m", CrateService.formatDuration((2 * 3600L + 30 * 60L) * 1000L));
        assertEquals("5m 10s", CrateService.formatDuration((5 * 60L + 10L) * 1000L));
        assertEquals("45s", CrateService.formatDuration(45_000L));
    }

    @Test
    void enchantedRewardDeliversEnchantmentsAndPreviewHidesFillerTooltips() {
        CrateDefinition mythic = plugin.getCrateConfig().getCrate("mythic");
        assertNotNull(mythic);
        CrateReward blade = mythic.rewards().stream()
                .filter(r -> r.id().equals("mythic_blade"))
                .findFirst()
                .orElseThrow();

        ItemStack delivered = plugin.getCrateService().createRewardItemStack(blade);
        assertEquals(Material.DIAMOND_SWORD, delivered.getType());
        assertFalse(delivered.getEnchantments().isEmpty());

        PlayerMock player = server.addPlayer("PreviewCheck");
        plugin.getCrateService().openPreviewGui(player, mythic);
        ItemStack filler = player.getOpenInventory().getTopInventory().getItem(26);
        assertNotNull(filler);
        assertTrue(filler.getItemMeta().isHideTooltip());
    }
}
