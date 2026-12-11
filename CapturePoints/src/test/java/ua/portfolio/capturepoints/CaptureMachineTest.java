package ua.portfolio.capturepoints;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BossBar;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.CapturePoint.CaptureState;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CaptureMachineTest {

    private ServerMock server;
    private CapturePointsPlugin plugin;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        plugin = MockBukkit.load(CapturePointsPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private List<String> drainMessages(PlayerMock player) {
        List<String> out = new ArrayList<>();
        Component msg;
        while ((msg = player.nextComponentMessage()) != null) {
            out.add(PlainTextComponentSerializer.plainText().serialize(msg));
        }
        return out;
    }

    @Test
    void unownedCaptureExactTickCount() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        CapturePoint point = plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);
        PlayerMock player = server.addPlayer("RedPlayer");
        plugin.getDataStore().joinTeam(player.getUniqueId(), player.getName(), red);
        player.teleport(new Location(world, 2, 64, 2));

        for (int tick = 1; tick <= 9; tick++) {
            plugin.getCaptureManager().tickCapture();
            assertTrue(point.getProgress() < 1.0, "Tick " + tick + " should not complete capture");
            assertNull(point.getOwnerTeam(), "Tick " + tick + " should still have null owner");
            assertEquals("Red", point.getCapturingTeam());
        }

        plugin.getCaptureManager().tickCapture();
        assertEquals(1.0, point.getProgress(), 1e-9);
        assertEquals("Red", point.getOwnerTeam());
        assertNull(point.getCapturingTeam());
        assertEquals(CaptureState.UNCONTESTED, point.getState());
    }

    @Test
    void zeroOrNegativeCaptureTimeGuarded() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        CapturePoint point = plugin.getDataStore().createPoint("badtime", "world", 0, 64, 0, 8.0, -5);
        assertEquals(1, point.getCaptureTimeSeconds());

        PlayerMock player = server.addPlayer("RedPlayer");
        plugin.getDataStore().joinTeam(player.getUniqueId(), player.getName(), red);
        player.teleport(new Location(world, 0, 64, 0));

        plugin.getCaptureManager().tickCapture();
        assertTrue(Double.isFinite(point.getProgress()));
        assertEquals(1.0, point.getProgress(), 1e-9);
        assertEquals("Red", point.getOwnerTeam());
    }

    @Test
    void emptyDecayAndOwnerRecovery() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        CapturePoint unowned = plugin.getDataStore().createPoint("unowned", "world", 0, 64, 0, 8.0, 10);
        unowned.setCapturingTeam("Red");
        unowned.setProgress(0.2);

        plugin.getCaptureManager().tickCapture();
        assertEquals(0.1, unowned.getProgress(), 1e-6);
        assertEquals("Red", unowned.getCapturingTeam());

        plugin.getCaptureManager().tickCapture();
        assertEquals(0.0, unowned.getProgress(), 1e-9);
        assertNull(unowned.getCapturingTeam());

        CapturePoint owned = plugin.getDataStore().createPoint("owned", "world", 100, 64, 100, 8.0, 10);
        owned.setOwnerTeam(red.getName());
        owned.setProgress(0.8);

        plugin.getCaptureManager().tickCapture();
        assertEquals(0.9, owned.getProgress(), 1e-6);
        plugin.getCaptureManager().tickCapture();
        assertEquals(1.0, owned.getProgress(), 1e-9);
        assertEquals("Red", owned.getOwnerTeam());
    }

    @Test
    void emptyFreezeWhenDecayDisabled() {
        plugin.getConfig().set("decay-when-empty", false);
        plugin.getCaptureManager().reloadSettings();

        plugin.getDataStore().createTeam("Red", TeamColor.RED);
        CapturePoint point = plugin.getDataStore().createPoint("frozen", "world", 0, 64, 0, 8.0, 10);
        point.setCapturingTeam("Red");
        point.setProgress(0.4);

        plugin.getCaptureManager().tickCapture();
        plugin.getCaptureManager().tickCapture();
        assertEquals(0.4, point.getProgress(), 1e-9);
        assertEquals("Red", point.getCapturingTeam());
    }

    @Test
    void contestedFreezesProgressAndYellowBar() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        TeamData blue = plugin.getDataStore().createTeam("Blue", TeamColor.BLUE);
        CapturePoint point = plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);
        point.setCapturingTeam("Red");
        point.setProgress(0.5);

        PlayerMock pRed = server.addPlayer("RedPlayer");
        PlayerMock pBlue = server.addPlayer("BluePlayer");
        plugin.getDataStore().joinTeam(pRed.getUniqueId(), pRed.getName(), red);
        plugin.getDataStore().joinTeam(pBlue.getUniqueId(), pBlue.getName(), blue);
        pRed.teleport(new Location(world, 1, 64, 0));
        pBlue.teleport(new Location(world, -1, 64, 0));

        drainMessages(pRed);
        for (int i = 0; i < 5; i++) {
            plugin.getCaptureManager().tickCapture();
        }

        assertEquals(CaptureState.CONTESTED, point.getState());
        assertEquals(0.5, point.getProgress(), 1e-9);
        BossBar bar = plugin.getCaptureManager().getBossBar("mid");
        assertNotNull(bar);
        assertEquals(BarColor.YELLOW, bar.getColor());

        List<String> msgs = drainMessages(pRed);
        long contestedBroadcasts = msgs.stream().filter(m -> m.contains("CONTESTED")).count();
        assertEquals(1, contestedBroadcasts, "Contested message must fire once across 5 ticks");
    }

    @Test
    void neutralizeThenCaptureOwnedPoint() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        TeamData blue = plugin.getDataStore().createTeam("Blue", TeamColor.BLUE);
        CapturePoint point = plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);
        point.setOwnerTeam(red.getName());
        point.setProgress(1.0);
        point.resetAnnouncementTrackers();

        PlayerMock pBlue = server.addPlayer("BluePlayer");
        plugin.getDataStore().joinTeam(pBlue.getUniqueId(), pBlue.getName(), blue);
        pBlue.teleport(new Location(world, 0, 64, 0));
        drainMessages(pBlue);

        for (int i = 1; i <= 9; i++) {
            plugin.getCaptureManager().tickCapture();
            assertEquals(CaptureState.NEUTRALIZING, point.getState());
            assertEquals("Red", point.getOwnerTeam());
        }
        plugin.getCaptureManager().tickCapture();
        assertNull(point.getOwnerTeam());
        assertEquals(0.0, point.getProgress(), 1e-9);
        assertEquals("Blue", point.getCapturingTeam());

        List<String> midMsgs = drainMessages(pBlue);
        assertEquals(1, midMsgs.stream().filter(m -> m.contains("neutralized")).count());
        assertEquals(1, midMsgs.stream().filter(m -> m.contains("neutralizing")).count());

        for (int i = 1; i <= 9; i++) {
            plugin.getCaptureManager().tickCapture();
            assertEquals(CaptureState.UNCONTESTED, point.getState());
            assertNull(point.getOwnerTeam());
        }
        plugin.getCaptureManager().tickCapture();
        assertEquals("Blue", point.getOwnerTeam());
        assertNull(point.getCapturingTeam());
        assertEquals(1.0, point.getProgress(), 1e-9);

        List<String> endMsgs = drainMessages(pBlue);
        assertEquals(1, endMsgs.stream().filter(m -> m.contains("captured")).count());
    }

    @Test
    void drainCompetingCapturingTeamBeforeAdvancing() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        TeamData blue = plugin.getDataStore().createTeam("Blue", TeamColor.BLUE);
        CapturePoint point = plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);
        point.setCapturingTeam(red.getName());
        point.setProgress(0.2);

        PlayerMock pBlue = server.addPlayer("BluePlayer");
        plugin.getDataStore().joinTeam(pBlue.getUniqueId(), pBlue.getName(), blue);
        pBlue.teleport(new Location(world, 0, 64, 0));

        plugin.getCaptureManager().tickCapture();
        assertEquals(CaptureState.NEUTRALIZING, point.getState());
        assertEquals(0.1, point.getProgress(), 1e-6);
        assertEquals("Red", point.getCapturingTeam());

        plugin.getCaptureManager().tickCapture();
        assertEquals(0.0, point.getProgress(), 1e-9);
        assertEquals("Blue", point.getCapturingTeam());
        assertEquals(CaptureState.UNCONTESTED, point.getState());

        plugin.getCaptureManager().tickCapture();
        assertEquals(0.1, point.getProgress(), 1e-6);
        assertEquals("Blue", point.getCapturingTeam());
    }

    @Test
    void transitionOnlyBroadcastNoSpam() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 5);
        PlayerMock pRed = server.addPlayer("RedPlayer");
        plugin.getDataStore().joinTeam(pRed.getUniqueId(), pRed.getName(), red);
        pRed.teleport(new Location(world, 0, 64, 0));
        drainMessages(pRed);

        for (int i = 0; i < 20; i++) {
            plugin.getCaptureManager().tickCapture();
        }

        List<String> msgs = drainMessages(pRed);
        long started = msgs.stream().filter(m -> m.contains("started capturing")).count();
        long completed = msgs.stream().filter(m -> m.contains("captured")).count();
        assertEquals(1, started, "capture-started should fire once");
        assertEquals(1, completed, "capture-completed should fire once");
    }

    @Test
    void periodicScoreAccumulation() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        TeamData blue = plugin.getDataStore().createTeam("Blue", TeamColor.BLUE);

        CapturePoint p1 = plugin.getDataStore().createPoint("p1", "world", 0, 64, 0, 8.0, 10);
        p1.setOwnerTeam("Red");
        CapturePoint p2 = plugin.getDataStore().createPoint("p2", "world", 50, 64, 0, 8.0, 10);
        p2.setOwnerTeam("Red");
        plugin.getDataStore().createPoint("p3", "world", 100, 64, 0, 8.0, 10); // unowned

        int pointsPerInterval = plugin.getConfig().getInt("points-per-interval", 5);
        plugin.getCaptureManager().tickScore();

        assertEquals(pointsPerInterval * 2L, red.getScore());
        assertEquals(0L, blue.getScore());
    }
}
