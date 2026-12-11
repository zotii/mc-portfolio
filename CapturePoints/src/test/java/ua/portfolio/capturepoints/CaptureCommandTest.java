package ua.portfolio.capturepoints;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BossBar;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CaptureCommandTest {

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

    private List<String> drainConsole(ConsoleCommandSenderMock console) {
        List<String> out = new ArrayList<>();
        Component msg;
        while ((msg = console.nextComponentMessage()) != null) {
            out.add(PlainTextComponentSerializer.plainText().serialize(msg));
        }
        return out;
    }

    private List<String> drainPlayer(PlayerMock player) {
        List<String> out = new ArrayList<>();
        Component msg;
        while ((msg = player.nextComponentMessage()) != null) {
            out.add(PlainTextComponentSerializer.plainText().serialize(msg));
        }
        return out;
    }

    @Test
    void createAndDeletePointValidation() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.teleport(new Location(world, 12.5, 65.0, -4.5));

        PlayerMock regular = server.addPlayer("Regular");
        ConsoleCommandSenderMock console = (ConsoleCommandSenderMock) server.getConsoleSender();

        // Console rejected for /cp create
        assertTrue(server.dispatchCommand(console, "cp create mid"));
        assertNull(plugin.getDataStore().getPoint("mid"));
        assertTrue(drainConsole(console).stream().anyMatch(m -> m.contains("only be executed by a player")));

        // Regular player rejected for /cp create
        assertTrue(server.dispatchCommand(regular, "cp create mid"));
        assertNull(plugin.getDataStore().getPoint("mid"));
        assertTrue(drainPlayer(regular).stream().anyMatch(m -> m.contains("permission")));

        // Invalid characters rejected
        assertTrue(server.dispatchCommand(admin, "cp create bad.name!"));
        assertNull(plugin.getDataStore().getPoint("bad.name!"));

        // Valid creation succeeds
        assertTrue(server.dispatchCommand(admin, "cp create Mid"));
        CapturePoint created = plugin.getDataStore().getPoint("Mid");
        assertNotNull(created);
        assertEquals(12.5, created.getX(), 1e-6);

        // Duplicate rejected (case-insensitive)
        assertTrue(server.dispatchCommand(admin, "cp create mid"));
        assertEquals(1, plugin.getDataStore().getPoints().size());

        // Tick once to populate BossBar viewer, then delete
        plugin.getCaptureManager().tickCapture();
        BossBar bar = plugin.getCaptureManager().getBossBar("Mid");
        assertNotNull(bar);
        assertTrue(bar.getPlayers().contains(admin));

        assertTrue(server.dispatchCommand(admin, "cp delete mid"));
        assertNull(plugin.getDataStore().getPoint("mid"));
        assertNull(plugin.getCaptureManager().getBossBar("mid"));
        assertTrue(bar.getPlayers().isEmpty());
    }

    @Test
    void teamCreateColorMappingAndInvalidColor() {
        ConsoleCommandSender console = server.getConsoleSender();
        String[] colors = {"RED", "BLUE", "GREEN", "YELLOW", "WHITE", "AQUA", "PURPLE", "PINK"};
        for (String color : colors) {
            assertTrue(server.dispatchCommand(console, "cp team create Team_" + color + " " + color));
            TeamData team = plugin.getDataStore().getTeam("Team_" + color);
            assertNotNull(team);
            if ("AQUA".equals(color)) {
                assertEquals(BarColor.BLUE, team.getColor().getBarColor());
            } else {
                assertEquals(TeamColor.valueOf(color).getBarColor(), team.getColor().getBarColor());
            }
        }

        // Duplicate rejected (case-insensitive)
        assertTrue(server.dispatchCommand(console, "cp team create team_red RED"));
        assertEquals(8, plugin.getDataStore().getTeams().size());

        // Invalid color rejected
        assertTrue(server.dispatchCommand(console, "cp team create BadTeam ORANGE"));
        assertNull(plugin.getDataStore().getTeam("BadTeam"));
    }

    @Test
    void teamJoinLeaveSelfAdminAndConsoleOffline() {
        ConsoleCommandSenderMock console = (ConsoleCommandSenderMock) server.getConsoleSender();
        server.dispatchCommand(console, "cp team create Red RED");
        server.dispatchCommand(console, "cp team create Blue BLUE");

        PlayerMock user = server.addPlayer("User1");
        PlayerMock target = server.addPlayer("Target1");

        // Self join and switch
        assertTrue(server.dispatchCommand(user, "cp team join Red"));
        assertEquals("Red", plugin.getDataStore().getPlayerTeam(user.getUniqueId()).getName());

        assertTrue(server.dispatchCommand(user, "cp team join Blue"));
        assertEquals("Blue", plugin.getDataStore().getPlayerTeam(user.getUniqueId()).getName());
        assertFalse(plugin.getDataStore().getTeam("Red").hasMember(user.getUniqueId()));

        // Self leave
        assertTrue(server.dispatchCommand(user, "cp team leave"));
        assertNull(plugin.getDataStore().getPlayerTeam(user.getUniqueId()));

        // Targeting another player without admin perm rejected
        drainPlayer(user);
        assertTrue(server.dispatchCommand(user, "cp team join Red Target1"));
        assertNull(plugin.getDataStore().getPlayerTeam(target.getUniqueId()));
        assertTrue(drainPlayer(user).stream().anyMatch(m -> m.contains("permission")));

        // Console adding offline player resolves deterministic offline UUID
        assertTrue(server.dispatchCommand(console, "cp team join Red OfflineUser"));
        UUID expectedOfflineUuid = UUID.nameUUIDFromBytes("OfflinePlayer:OfflineUser".getBytes(StandardCharsets.UTF_8));
        assertNotNull(plugin.getDataStore().getPlayerTeam(expectedOfflineUuid));
        assertEquals("Red", plugin.getDataStore().getPlayerTeam(expectedOfflineUuid).getName());

        // Console removing offline player
        assertTrue(server.dispatchCommand(console, "cp team leave OfflineUser"));
        assertNull(plugin.getDataStore().getPlayerTeam(expectedOfflineUuid));
    }

    @Test
    void teamDeleteClearsMembersAndPointReferences() {
        ConsoleCommandSender console = server.getConsoleSender();
        server.dispatchCommand(console, "cp team create Red RED");
        server.dispatchCommand(console, "cp team create Blue BLUE");

        PlayerMock pRed = server.addPlayer("RedPlayer");
        server.dispatchCommand(pRed, "cp team join Red");

        CapturePoint owned = plugin.getDataStore().createPoint("p1", "world", 0, 64, 0, 8.0, 10);
        owned.setOwnerTeam("Red");
        owned.setProgress(1.0);

        CapturePoint capturing = plugin.getDataStore().createPoint("p2", "world", 30, 64, 0, 8.0, 10);
        capturing.setCapturingTeam("Red");
        capturing.setProgress(0.5);

        assertTrue(server.dispatchCommand(console, "cp team delete Red"));
        assertNull(plugin.getDataStore().getTeam("Red"));
        assertNull(plugin.getDataStore().getPlayerTeam(pRed.getUniqueId()));

        assertNull(owned.getOwnerTeam());
        assertEquals(0.0, owned.getProgress(), 1e-9);
        assertNull(capturing.getCapturingTeam());
        assertEquals(0.0, capturing.getProgress(), 1e-9);

        BossBar bar1 = plugin.getCaptureManager().getBossBar("p1");
        assertNotNull(bar1);
        assertEquals(BarColor.WHITE, bar1.getColor());
    }

    @Test
    void topSortingConsoleAndEmptyTeams() {
        ConsoleCommandSenderMock console = (ConsoleCommandSenderMock) server.getConsoleSender();
        drainConsole(console);

        assertTrue(server.dispatchCommand(console, "cp top"));
        assertTrue(drainConsole(console).stream().anyMatch(m -> m.contains("No teams")));

        TeamData beta = plugin.getDataStore().createTeam("Beta", TeamColor.BLUE);
        TeamData alpha = plugin.getDataStore().createTeam("Alpha", TeamColor.RED);
        TeamData gamma = plugin.getDataStore().createTeam("Gamma", TeamColor.GREEN);
        beta.setScore(50);
        alpha.setScore(50);
        gamma.setScore(100);

        assertTrue(server.dispatchCommand(console, "cp top"));
        List<String> lines = drainConsole(console);
        List<String> rankLines = lines.stream().filter(l -> l.contains("#")).toList();
        assertEquals(3, rankLines.size());
        assertTrue(rankLines.get(0).contains("#1") && rankLines.get(0).contains("Gamma"));
        assertTrue(rankLines.get(1).contains("#2") && rankLines.get(1).contains("Alpha"));
        assertTrue(rankLines.get(2).contains("#3") && rankLines.get(2).contains("Beta"));
    }

    @Test
    void reloadRefreshesConfigWithoutLosingState() {
        ConsoleCommandSenderMock console = (ConsoleCommandSenderMock) server.getConsoleSender();
        server.dispatchCommand(console, "cp team create Red RED");
        plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);

        plugin.getConfig().set("points-per-interval", 25);
        plugin.saveConfig();

        assertTrue(server.dispatchCommand(console, "cp reload"));
        assertNotNull(plugin.getDataStore().getTeam("Red"));
        assertNotNull(plugin.getDataStore().getPoint("mid"));

        plugin.getDataStore().getPoint("mid").setOwnerTeam("Red");
        plugin.getCaptureManager().tickScore();
        assertEquals(25L, plugin.getDataStore().getTeam("Red").getScore());
    }

    @Test
    void listTeamListHelpAndTabCompletion() {
        ConsoleCommandSenderMock console = (ConsoleCommandSenderMock) server.getConsoleSender();
        PlayerMock player = server.addPlayer("Scout");
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);

        // Empty lists
        assertTrue(server.dispatchCommand(player, "cp list"));
        assertTrue(drainPlayer(player).stream().anyMatch(m -> m.contains("No capture points")));
        assertTrue(server.dispatchCommand(player, "cp team list"));
        assertTrue(drainPlayer(player).stream().anyMatch(m -> m.contains("No teams")));

        // Populated lists and help
        server.dispatchCommand(console, "cp team create Red RED");
        plugin.getDataStore().createPoint("mid", "world", 0, 64, 0, 8.0, 10);
        assertTrue(server.dispatchCommand(player, "cp list"));
        assertTrue(drainPlayer(player).stream().anyMatch(m -> m.contains("mid")));
        assertTrue(server.dispatchCommand(player, "cp team list"));
        assertTrue(drainPlayer(player).stream().anyMatch(m -> m.contains("Red")));
        assertTrue(server.dispatchCommand(player, "cp help"));
        assertTrue(drainPlayer(player).stream().anyMatch(m -> m.contains("CapturePoints Commands")));

        // Tab completion checks
        var cpCmd = plugin.getCommand("cp");
        assertNotNull(cpCmd);
        List<String> rootUser = cpCmd.tabComplete(player, "cp", new String[]{""});
        assertTrue(rootUser.contains("list"));
        assertTrue(rootUser.contains("top"));
        assertFalse(rootUser.contains("create"));

        List<String> rootAdmin = cpCmd.tabComplete(admin, "cp", new String[]{""});
        assertTrue(rootAdmin.contains("create"));
        assertTrue(rootAdmin.contains("delete"));

        List<String> colorComp = cpCmd.tabComplete(admin, "cp", new String[]{"team", "create", "Blue", "A"});
        assertEquals(List.of("AQUA"), colorComp);

        List<String> teamComp = cpCmd.tabComplete(player, "cp", new String[]{"team", "join", "R"});
        assertEquals(List.of("Red"), teamComp);
    }
}
