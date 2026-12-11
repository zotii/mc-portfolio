package ua.portfolio.capturepoints;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DataStoreAndMessageTest {

    private ServerMock server;
    private CapturePointsPlugin plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        plugin = MockBukkit.load(CapturePointsPlugin.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void yamlPersistenceAcrossPluginRestart() {
        TeamData red = plugin.getDataStore().createTeam("Red", TeamColor.RED);
        red.setScore(42);
        PlayerMock p = server.addPlayer("Steve");
        plugin.getDataStore().joinTeam(p.getUniqueId(), p.getName(), red);

        CapturePoint mid = plugin.getDataStore().createPoint("mid", "world", 15.5, 70.0, -9.5, 10.0, 20);
        mid.setOwnerTeam("Red");
        mid.setProgress(1.0);
        plugin.getDataStore().saveAll();

        // Simulate reload of DataStore from disk (teams.yml & points.yml)
        plugin.getDataStore().loadAll(8.0, 15);

        TeamData loadedTeam = plugin.getDataStore().getTeam("Red");
        assertNotNull(loadedTeam);
        assertEquals(TeamColor.RED, loadedTeam.getColor());
        assertEquals(42L, loadedTeam.getScore());
        assertTrue(loadedTeam.hasMember(p.getUniqueId()));
        assertEquals("Steve", plugin.getDataStore().getMemberName(p.getUniqueId()));

        CapturePoint loadedPoint = plugin.getDataStore().getPoint("mid");
        assertNotNull(loadedPoint);
        assertEquals("world", loadedPoint.getWorldName());
        assertEquals(15.5, loadedPoint.getX(), 1e-6);
        assertEquals(70.0, loadedPoint.getY(), 1e-6);
        assertEquals(-9.5, loadedPoint.getZ(), 1e-6);
        assertEquals("Red", loadedPoint.getOwnerTeam());
        assertEquals(1.0, loadedPoint.getProgress(), 1e-9);
    }

    @Test
    void corruptedYamlResilience() throws IOException {
        File dataFolder = plugin.getDataFolder();
        assertTrue(dataFolder.exists() || dataFolder.mkdirs());

        YamlConfiguration teamsYaml = new YamlConfiguration();
        teamsYaml.set("teams.Broken.color", "NOT_A_COLOR");
        teamsYaml.set("teams.Broken.score", -10);
        teamsYaml.set("teams.Broken.members", List.of("not-a-uuid", "8667ba71-b85a-4004-af54-457a9734eed7"));
        teamsYaml.save(new File(dataFolder, "teams.yml"));

        YamlConfiguration pointsYaml = new YamlConfiguration();
        pointsYaml.set("points.Orphan.world", "world");
        pointsYaml.set("points.Orphan.x", 0.0);
        pointsYaml.set("points.Orphan.y", 64.0);
        pointsYaml.set("points.Orphan.z", 0.0);
        pointsYaml.set("points.Orphan.radius", -5.0);
        pointsYaml.set("points.Orphan.owner-team", "GhostTeam");
        pointsYaml.set("points.Orphan.progress", 1.0);
        pointsYaml.set("points.Orphan.state", "INVALID_STATE");
        pointsYaml.save(new File(dataFolder, "points.yml"));

        assertDoesNotThrow(() -> plugin.getDataStore().loadAll(8.0, 15));

        TeamData broken = plugin.getDataStore().getTeam("Broken");
        assertNotNull(broken);
        assertEquals(TeamColor.WHITE, broken.getColor());
        assertEquals(0L, broken.getScore());
        assertEquals(1, broken.getMembers().size());

        CapturePoint orphan = plugin.getDataStore().getPoint("Orphan");
        assertNotNull(orphan);
        assertNull(orphan.getOwnerTeam(), "Stale team reference must be reconciled to null");
        assertEquals(0.0, orphan.getProgress(), 1e-9);
        assertEquals(8.0, orphan.getRadius(), 1e-6);
    }

    @Test
    void messageUtilLegacyMiniMessageAndInjectionSafety() {
        Component rendered = plugin.getMessageUtil().format(
                "<prefix>&aTeam {team} &lcapturing &e{point}",
                Map.of("team", "<red>Evil&cTeam", "point", "<obfuscated>Mid"),
                Map.of()
        );
        String plain = PlainTextComponentSerializer.plainText().serialize(rendered);
        assertTrue(plain.contains("<red>Evil&cTeam"), "Unparsed placeholder must preserve literal angle brackets/codes");
        assertTrue(plain.contains("<obfuscated>Mid"));
        assertTrue(plain.contains("[CapturePoints]"));
    }

    @Test
    void defaultConfigSoundKeysResolveViaSoundEventRegistry() {
        ConfigurationSection sounds = plugin.getConfig().getConfigurationSection("sounds");
        assertNotNull(sounds);
        for (String key : List.of("start", "captured", "contested", "neutralized")) {
            String raw = sounds.getString(key);
            assertNotNull(raw, "Missing sound key in config.yml: " + key);
            NamespacedKey namespaced = NamespacedKey.fromString(raw.toLowerCase(Locale.ROOT));
            assertNotNull(namespaced, "Invalid NamespacedKey for sound '" + key + "': " + raw);
            assertNotNull(Registry.SOUND_EVENT.get(namespaced),
                    "Sound key '" + raw + "' does not resolve via Registry.SOUND_EVENT");
        }
    }
}
