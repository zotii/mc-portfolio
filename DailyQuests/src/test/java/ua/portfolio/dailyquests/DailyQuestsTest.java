package ua.portfolio.dailyquests;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.dailyquests.model.QuestModels.QuestDefinition;
import ua.portfolio.dailyquests.model.QuestModels.QuestPeriod;
import ua.portfolio.dailyquests.model.QuestModels.QuestProgress;
import ua.portfolio.dailyquests.model.QuestModels.QuestType;
import ua.portfolio.dailyquests.service.QuestService.QuestBoardHolder;
import ua.portfolio.dailyquests.storage.SqliteQuestStorage;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class DailyQuestsTest {

    private ServerMock server;
    private DailyQuestsPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(DailyQuestsPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void loadsDailyAndWeeklyQuestsAndOpensGui() {
        assertFalse(plugin.getQuestConfig().getQuestsByPeriod(QuestPeriod.DAILY).isEmpty());
        assertFalse(plugin.getQuestConfig().getQuestsByPeriod(QuestPeriod.WEEKLY).isEmpty());

        PlayerMock player = server.addPlayer("QuestHero");
        assertTrue(server.dispatchCommand(player, "quests"));
        assertInstanceOf(QuestBoardHolder.class, player.getOpenInventory().getTopInventory().getHolder());
    }

    @Test
    void trackingClaimAndDoubleClaimPreventionWork() {
        PlayerMock player = server.addPlayer("Miner");
        QuestDefinition q = plugin.getQuestConfig().getQuest("daily_miner");
        assertNotNull(q);

        plugin.getQuestService().recordAction(player, QuestType.BLOCK_BREAK, "STONE", 64);
        String key = q.period().currentPeriodKey(plugin.getQuestService().getClock());
        QuestProgress prog = plugin.getStorage().getProgress(player.getUniqueId(), q.id(), key);
        assertEquals(64, prog.progress());
        assertFalse(prog.claimed());

        // Claim via click handler
        plugin.getQuestService().handleQuestClick(player, q.id());
        QuestProgress after = plugin.getStorage().getProgress(player.getUniqueId(), q.id(), key);
        assertTrue(after.claimed());
        assertEquals(1, plugin.getStorage().getTopCompleters(5).get(0).completedCount());

        // Attempting a second claim must NOT increment leaderboard again
        plugin.getQuestService().handleQuestClick(player, q.id());
        assertEquals(1, plugin.getStorage().getTopCompleters(5).get(0).completedCount());
    }

    @Test
    void antiFarmIgnoresPlayerPlacedBlocks() {
        assertFalse(plugin.getQuestService().consumePlacedBlock("world", 10, 64, 10));
        plugin.getQuestService().markBlockPlaced("world", 10, 64, 10);
        assertTrue(plugin.getQuestService().consumePlacedBlock("world", 10, 64, 10));
        assertFalse(plugin.getQuestService().consumePlacedBlock("world", 10, 64, 10));
    }

    @Test
    void collectQuestTurnsInItemsFromInventoryAndAutoResetsNextDay() {
        PlayerMock player = server.addPlayer("Farmer");
        Clock day1 = Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC);
        plugin.getQuestService().setClock(day1);

        player.getInventory().addItem(new ItemStack(Material.WHEAT, 32));
        plugin.getQuestService().handleQuestClick(player, "daily_deliver_wheat");

        // All 32 wheat delivered and quest claimed immediately
        assertFalse(player.getInventory().contains(Material.WHEAT));
        QuestProgress d1Prog = plugin.getStorage().getProgress(
                player.getUniqueId(), "daily_deliver_wheat", QuestPeriod.DAILY.currentPeriodKey(day1));
        assertTrue(d1Prog.claimed());

        // On day 2, period key rotates -> fresh unclaimed progress!
        Clock day2 = Clock.fixed(Instant.parse("2026-12-10T01:00:00Z"), ZoneOffset.UTC);
        QuestProgress d2Prog = plugin.getStorage().getProgress(
                player.getUniqueId(), "daily_deliver_wheat", QuestPeriod.DAILY.currentPeriodKey(day2));
        assertEquals(0, d2Prog.progress());
        assertFalse(d2Prog.claimed());
    }

    @Test
    void sqliteStoragePersistsProgressAcrossReopen(@TempDir Path tempDir) throws Exception {
        UUID uuid = UUID.randomUUID();
        SqliteQuestStorage db1 = new SqliteQuestStorage(tempDir.resolve("quests.db").toFile(), Logger.getLogger("test"));
        db1.init();
        db1.addProgress(uuid, "daily_miner", "D-2026-12-09", 64, 64);
        assertTrue(db1.claimAtomically(uuid, "PersistPlayer", "daily_miner", "D-2026-12-09", 64));
        assertFalse(db1.claimAtomically(uuid, "PersistPlayer", "daily_miner", "D-2026-12-09", 64));
        db1.shutdown();

        SqliteQuestStorage db2 = new SqliteQuestStorage(tempDir.resolve("quests.db").toFile(), Logger.getLogger("test"));
        db2.init();
        QuestProgress p = db2.getProgress(uuid, "daily_miner", "D-2026-12-09");
        assertEquals(64, p.progress());
        assertTrue(p.claimed());
        assertEquals(1, db2.getTopCompleters(5).size());
        assertEquals("PersistPlayer", db2.getTopCompleters(5).get(0).playerName());
        db2.shutdown();
    }

    @Test
    void collectQuestSkipsRenamedOrCustomMetaItemsAndHidesFillerTooltips() {
        PlayerMock player = server.addPlayer("MetaKeeper");
        ItemStack customWheat = new ItemStack(Material.WHEAT, 32);
        var meta = customWheat.getItemMeta();
        meta.displayName(net.kyori.adventure.text.Component.text("Special Relic Wheat"));
        customWheat.setItemMeta(meta);
        player.getInventory().addItem(customWheat);

        plugin.getQuestService().handleQuestClick(player, "daily_deliver_wheat");
        // Custom-meta wheat must remain untouched!
        assertTrue(player.getInventory().containsAtLeast(customWheat, 32));
        String key = QuestPeriod.DAILY.currentPeriodKey(plugin.getQuestService().getClock());
        assertEquals(0, plugin.getStorage().getProgress(player.getUniqueId(), "daily_deliver_wheat", key).progress());

        // Filler glass pane in GUI must hide tooltip
        plugin.getQuestService().openQuestBoard(player);
        ItemStack filler = player.getOpenInventory().getTopInventory().getItem(9);
        assertNotNull(filler);
        assertTrue(filler.getItemMeta().isHideTooltip());
    }
}
