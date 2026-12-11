package ua.portfolio.capturepoints;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BossBar;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;

import static org.junit.jupiter.api.Assertions.*;

class WorldAndEligibilityTest {

    private ServerMock server;
    private CapturePointsPlugin plugin;
    private World world;
    private World nether;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        nether = server.addSimpleWorld("world_nether");
        plugin = MockBukkit.load(CapturePointsPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void crossWorldPlayerIgnoredWithoutException() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        CapturePoint point = plugin.getDataStore().createPoint("mid", "world", 10, 64, 10, 8.0, 10);
        PlayerMock player = server.addPlayer("NetherPlayer");
        plugin.getDataStore().joinTeam(player.getUniqueId(), player.getName(), red);
        player.teleport(new Location(nether, 10, 64, 10));

        assertDoesNotThrow(() -> plugin.getCaptureManager().tickCapture());
        assertEquals(0.0, point.getProgress(), 1e-9);
        assertNull(point.getCapturingTeam());

        BossBar bar = plugin.getCaptureManager().getBossBar("mid");
        assertNotNull(bar);
        assertFalse(bar.getPlayers().contains(player));
    }

    @Test
    void unloadedWorldSkipsPointGracefully() {
        CapturePoint missing = plugin.getDataStore().createPoint("arena", "arena_missing", 0, 64, 0, 8.0, 10);
        assertDoesNotThrow(() -> plugin.getCaptureManager().tickCapture());
        assertNotNull(plugin.getDataStore().getPoint("arena"));
        assertEquals(0.0, missing.getProgress(), 1e-9);
    }

    @Test
    void spectatorDeadTeamlessIgnoredForCapture() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        CapturePoint point = plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);

        PlayerMock spectator = server.addPlayer("Spec");
        plugin.getDataStore().joinTeam(spectator.getUniqueId(), spectator.getName(), red);
        spectator.setGameMode(GameMode.SPECTATOR);
        spectator.teleport(new Location(world, 0, 64, 0));

        PlayerMock dead = server.addPlayer("Dead");
        plugin.getDataStore().joinTeam(dead.getUniqueId(), dead.getName(), red);
        dead.setHealth(0.0);
        dead.teleport(new Location(world, 0, 64, 0));

        PlayerMock teamless = server.addPlayer("Teamless");
        teamless.teleport(new Location(world, 0, 64, 0));

        plugin.getCaptureManager().tickCapture();
        assertEquals(0.0, point.getProgress(), 1e-9);
        assertNull(point.getCapturingTeam());
        assertNull(point.getOwnerTeam());
    }

    @Test
    void bossBarProximityAndCleanup() {
        plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);
        PlayerMock player = server.addPlayer("Viewer");
        player.setOp(true);
        // radius = 8.0, buffer = 6.0 -> bar visible within 14.0
        player.teleport(new Location(world, 12, 64, 0));

        plugin.getCaptureManager().tickCapture();
        BossBar bar = plugin.getCaptureManager().getBossBar("mid");
        assertNotNull(bar);
        assertTrue(bar.getPlayers().contains(player), "Player within radius+buffer should see BossBar");

        // Move outside 14.0
        player.teleport(new Location(world, 20, 64, 0));
        plugin.getCaptureManager().tickCapture();
        assertFalse(bar.getPlayers().contains(player), "Player outside radius+buffer should not see BossBar");

        // Move back inside, then quit -> BossBar viewer removed
        player.teleport(new Location(world, 5, 64, 0));
        plugin.getCaptureManager().tickCapture();
        assertTrue(bar.getPlayers().contains(player));
        player.disconnect();
        assertFalse(bar.getPlayers().contains(player), "Disconnected player must be removed from BossBar");

        // Reconnect inside, test /cp reload cleanup and re-population
        PlayerMock player2 = server.addPlayer("Viewer2");
        player2.setOp(true);
        player2.teleport(new Location(world, 5, 64, 0));
        plugin.getCaptureManager().tickCapture();
        assertTrue(plugin.getCaptureManager().getBossBar("mid").getPlayers().contains(player2));

        server.dispatchCommand(player2, "cp reload");
        BossBar reloadedBar = plugin.getCaptureManager().getBossBar("mid");
        assertNotNull(reloadedBar);
        assertFalse(reloadedBar.getPlayers().contains(player2), "Reload clears old viewers until next tick");

        // Tick restores viewer, then /cp delete removes BossBar completely
        plugin.getCaptureManager().tickCapture();
        assertTrue(reloadedBar.getPlayers().contains(player2));
        server.dispatchCommand(player2, "cp delete mid");
        assertNull(plugin.getCaptureManager().getBossBar("mid"));
        assertTrue(reloadedBar.getPlayers().isEmpty());

        // Test onDisable cleanup
        plugin.getDataStore().createPoint("alpha", "world", 0, 64, 0, 8.0, 10);
        plugin.getCaptureManager().tickCapture();
        BossBar alphaBar = plugin.getCaptureManager().getBossBar("alpha");
        assertTrue(alphaBar.getPlayers().contains(player2));
        plugin.onDisable();
        assertTrue(alphaBar.getPlayers().isEmpty());
        assertNull(plugin.getCaptureManager().getBossBar("alpha"));
    }
}
