package ua.portfolio.capturepoints.manager;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.CapturePoint.CaptureState;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;
import ua.portfolio.capturepoints.storage.DataStore;
import ua.portfolio.capturepoints.util.MessageUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Runs the 3-state capture machine (UNCONTESTED, NEUTRALIZING, CONTESTED),
 * manages proximity BossBars, broadcasts state transitions, plays sound effects,
 * and awards periodic ownership points.
 */
public class CaptureManager {

    public static final double EPS = 1e-9;

    private final JavaPlugin plugin;
    private final DataStore dataStore;
    private final MessageUtil messageUtil;
    private final Logger logger;

    private final Map<String, BossBar> bossBars = new HashMap<>();

    // Configurable settings
    private double bossBarRadiusBuffer;
    private boolean decayWhenEmpty;
    private int pointsPerInterval;

    private String titleNeutral;
    private String titleCapturing;
    private String titleNeutralizing;
    private String titleOwned;
    private String titleContested;

    private Sound soundStart;
    private Sound soundCaptured;
    private Sound soundContested;
    private Sound soundNeutralized;

    public CaptureManager(JavaPlugin plugin, DataStore dataStore, MessageUtil messageUtil) {
        this.plugin = plugin;
        this.dataStore = dataStore;
        this.messageUtil = messageUtil;
        this.logger = plugin.getLogger();
        reloadSettings();
    }

    public void reloadSettings() {
        FileConfiguration cfg = plugin.getConfig();
        this.bossBarRadiusBuffer = Math.max(0.0, cfg.getDouble("bossbar-radius-buffer", 6.0));
        this.decayWhenEmpty = cfg.getBoolean("decay-when-empty", true);
        this.pointsPerInterval = Math.max(0, cfg.getInt("points-per-interval", 5));

        this.titleNeutral = cfg.getString("bossbar.title-neutral", "&f{point} &7(Neutral)");
        this.titleCapturing = cfg.getString("bossbar.title-capturing", "{color}{point} &7- Capturing ({team}&7) &e{progress}%");
        this.titleNeutralizing = cfg.getString("bossbar.title-neutralizing", "{color}{point} &7- Neutralizing ({team}&7) &e{progress}%");
        this.titleOwned = cfg.getString("bossbar.title-owned", "{color}{point} &7- Controlled by {color}{team}");
        this.titleContested = cfg.getString("bossbar.title-contested", "&e{point} &c- CONTESTED &7({progress}%)");

        this.soundStart = resolveSound(cfg.getString("sounds.start", "block.note_block.pling"), "sounds.start");
        this.soundCaptured = resolveSound(cfg.getString("sounds.captured", "entity.player.levelup"), "sounds.captured");
        this.soundContested = resolveSound(cfg.getString("sounds.contested", "block.note_block.bass"), "sounds.contested");
        this.soundNeutralized = resolveSound(cfg.getString("sounds.neutralized", "block.beacon.deactivate"), "sounds.neutralized");

        cleanupAllBossBars();
        for (CapturePoint point : dataStore.getPoints()) {
            BossBar bar = getOrCreateBossBar(point);
            updateBossBarAppearance(point, bar);
        }
    }

    private Sound resolveSound(String rawKey, String configPath) {
        if (rawKey == null || rawKey.isBlank()) {
            return null;
        }
        String normalized = rawKey.trim().toLowerCase(Locale.ROOT);
        NamespacedKey key = NamespacedKey.fromString(normalized);
        if (key == null) {
            logger.warning("Invalid sound key '" + rawKey + "' at " + configPath + "; sound disabled.");
            return null;
        }
        Sound sound = Registry.SOUND_EVENT.get(key);
        if (sound == null) {
            logger.warning("Unknown sound '" + key + "' at " + configPath + "; sound disabled.");
        }
        return sound;
    }

    /**
     * Executes one 1-second capture tick across all capture points.
     */
    public void tickCapture() {
        for (CapturePoint point : dataStore.getPoints()) {
            World world = Bukkit.getWorld(point.getWorldName());
            if (world == null) {
                BossBar existing = bossBars.get(pointKey(point));
                if (existing != null) {
                    existing.removeAll();
                }
                continue;
            }

            double radiusSq = point.getRadius() * point.getRadius();
            double barRadius = point.getRadius() + bossBarRadiusBuffer;
            double barRadiusSq = barRadius * barRadius;

            Set<String> teamsInRadius = new LinkedHashSet<>();
            List<Player> barPlayers = new ArrayList<>();
            BossBar bossBar = getOrCreateBossBar(point);

            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!player.isOnline()) {
                    bossBar.removePlayer(player);
                    continue;
                }
                // Mandatory world name check before any coordinate math
                if (!player.getWorld().getName().equals(point.getWorldName())) {
                    bossBar.removePlayer(player);
                    continue;
                }

                double dx = player.getX() - point.getX();
                double dy = player.getY() - point.getY();
                double dz = player.getZ() - point.getZ();
                double distSq = dx * dx + dy * dy + dz * dz;

                if (distSq <= barRadiusSq) {
                    if (!bossBar.getPlayers().contains(player)) {
                        bossBar.addPlayer(player);
                    }
                    barPlayers.add(player);
                } else {
                    bossBar.removePlayer(player);
                }

                if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
                    continue;
                }

                TeamData team = dataStore.getPlayerTeam(player.getUniqueId());
                if (team == null) {
                    continue;
                }

                if (distSq <= radiusSq) {
                    teamsInRadius.add(team.getName());
                }
            }

            processStateMachine(point, teamsInRadius, barPlayers);
            updateBossBarAppearance(point, bossBar);
        }
    }

    private void processStateMachine(
            CapturePoint point,
            Set<String> teamsInRadius,
            List<Player> barPlayers
    ) {
        double step = 1.0 / Math.max(1, point.getCaptureTimeSeconds());

        if (teamsInRadius.size() >= 2) {
            point.setState(CaptureState.CONTESTED);
            if (point.getLastAnnouncedState() != CaptureState.CONTESTED) {
                broadcastPointEvent("contested", point, null);
                playSoundToPlayers(soundContested, barPlayers);
                point.setLastAnnouncedState(CaptureState.CONTESTED);
            }
            return;
        }

        if (teamsInRadius.isEmpty()) {
            point.setState(CaptureState.UNCONTESTED);
            if (decayWhenEmpty) {
                if (point.getOwnerTeam() != null) {
                    if (point.getProgress() < 1.0) {
                        double next = Math.min(1.0, point.getProgress() + step);
                        if (next >= 1.0 - EPS) {
                            next = 1.0;
                        }
                        point.setProgress(next);
                        dataStore.markPointsDirty();
                    }
                    point.setLastAnnouncedState(CaptureState.UNCONTESTED);
                    point.setLastAnnouncedTeam(point.getOwnerTeam());
                } else {
                    if (point.getProgress() > 0.0) {
                        double next = Math.max(0.0, point.getProgress() - step);
                        if (next <= EPS) {
                            next = 0.0;
                        }
                        point.setProgress(next);
                        if (next == 0.0) {
                            point.setCapturingTeam(null);
                            point.setLastAnnouncedTeam(null);
                        }
                        dataStore.markPointsDirty();
                    } else {
                        point.setCapturingTeam(null);
                        point.setLastAnnouncedTeam(null);
                    }
                    point.setLastAnnouncedState(CaptureState.UNCONTESTED);
                }
            } else {
                point.setLastAnnouncedState(CaptureState.UNCONTESTED);
            }
            return;
        }

        // Exactly 1 team in radius
        String activeTeam = teamsInRadius.iterator().next();
        String ownerTeam = point.getOwnerTeam();
        String capturingTeam = point.getCapturingTeam();

        if (ownerTeam != null && ownerTeam.equalsIgnoreCase(activeTeam)) {
            point.setState(CaptureState.UNCONTESTED);
            point.setCapturingTeam(null);
            if (point.getProgress() < 1.0) {
                double next = Math.min(1.0, point.getProgress() + step);
                if (next >= 1.0 - EPS) {
                    next = 1.0;
                }
                point.setProgress(next);
                dataStore.markPointsDirty();
            }
            point.setLastAnnouncedState(CaptureState.UNCONTESTED);
            point.setLastAnnouncedTeam(ownerTeam);
            return;
        }

        if (ownerTeam != null) {
            // Enemy team neutralizing an owned point
            if (point.getLastAnnouncedState() != CaptureState.NEUTRALIZING
                    || !activeTeam.equalsIgnoreCase(point.getLastAnnouncedTeam())) {
                broadcastPointEvent("capture-neutralizing", point, activeTeam);
                playSoundToPlayers(soundStart, barPlayers);
                point.setLastAnnouncedState(CaptureState.NEUTRALIZING);
                point.setLastAnnouncedTeam(activeTeam);
            }

            double next = Math.max(0.0, point.getProgress() - step);
            if (next <= EPS) {
                next = 0.0;
            }
            point.setProgress(next);
            dataStore.markPointsDirty();

            if (next == 0.0) {
                point.setOwnerTeam(null);
                point.setCapturingTeam(activeTeam);
                point.setState(CaptureState.UNCONTESTED);
                broadcastPointEvent("point-neutralized", point, activeTeam);
                playSoundToPlayers(soundNeutralized, barPlayers);
                point.setLastAnnouncedState(CaptureState.UNCONTESTED);
                point.setLastAnnouncedTeam(activeTeam);
                dataStore.savePointsImmediate();
            } else {
                point.setState(CaptureState.NEUTRALIZING);
            }
            return;
        }

        if (capturingTeam != null && !capturingTeam.equalsIgnoreCase(activeTeam) && point.getProgress() > 0.0) {
            // Draining rival team's partial capture progress
            if (point.getLastAnnouncedState() != CaptureState.NEUTRALIZING
                    || !activeTeam.equalsIgnoreCase(point.getLastAnnouncedTeam())) {
                broadcastPointEvent("capture-neutralizing", point, activeTeam);
                playSoundToPlayers(soundStart, barPlayers);
                point.setLastAnnouncedState(CaptureState.NEUTRALIZING);
                point.setLastAnnouncedTeam(activeTeam);
            }

            double next = Math.max(0.0, point.getProgress() - step);
            if (next <= EPS) {
                next = 0.0;
            }
            point.setProgress(next);
            dataStore.markPointsDirty();

            if (next == 0.0) {
                point.setCapturingTeam(activeTeam);
                point.setState(CaptureState.UNCONTESTED);
                point.setLastAnnouncedTeam(null);
                point.setLastAnnouncedState(CaptureState.UNCONTESTED);
            } else {
                point.setState(CaptureState.NEUTRALIZING);
            }
            return;
        }

        // Unowned point, activeTeam is capturing (or resuming after CONTESTED)
        point.setState(CaptureState.UNCONTESTED);
        point.setCapturingTeam(activeTeam);

        if (!activeTeam.equalsIgnoreCase(point.getLastAnnouncedTeam())
                || point.getLastAnnouncedState() == CaptureState.CONTESTED) {
            broadcastPointEvent("capture-started", point, activeTeam);
            playSoundToPlayers(soundStart, barPlayers);
            point.setLastAnnouncedState(CaptureState.UNCONTESTED);
            point.setLastAnnouncedTeam(activeTeam);
        }

        double next = Math.min(1.0, point.getProgress() + step);
        if (next >= 1.0 - EPS) {
            next = 1.0;
        }
        point.setProgress(next);
        dataStore.markPointsDirty();

        if (next >= 1.0) {
            point.setProgress(1.0);
            point.setOwnerTeam(activeTeam);
            point.setCapturingTeam(null);
            point.setLastAnnouncedState(CaptureState.UNCONTESTED);
            point.setLastAnnouncedTeam(activeTeam);
            broadcastPointEvent("capture-completed", point, activeTeam);
            playSoundToPlayers(soundCaptured, barPlayers);
            dataStore.savePointsImmediate();
        }
    }

    /**
     * Awards periodic ownership points to teams that own capture points.
     */
    public void tickScore() {
        if (pointsPerInterval <= 0) {
            return;
        }
        boolean anyChanged = false;
        for (CapturePoint point : dataStore.getPoints()) {
            String ownerName = point.getOwnerTeam();
            if (ownerName == null) {
                continue;
            }
            TeamData owner = dataStore.getTeam(ownerName);
            if (owner != null) {
                owner.addScore(pointsPerInterval);
                anyChanged = true;
            }
        }
        if (anyChanged) {
            dataStore.markTeamsDirty();
        }
    }

    public void handlePlayerQuit(Player player) {
        if (player == null) {
            return;
        }
        for (BossBar bar : bossBars.values()) {
            bar.removePlayer(player);
        }
    }

    public void handlePointCreated(CapturePoint point) {
        if (point == null) {
            return;
        }
        BossBar bar = getOrCreateBossBar(point);
        updateBossBarAppearance(point, bar);
    }

    public void handlePointDeleted(String pointName) {
        if (pointName == null) {
            return;
        }
        BossBar bar = bossBars.remove(pointName.toLowerCase(Locale.ROOT));
        if (bar != null) {
            bar.removeAll();
        }
    }

    public void refreshAllBossBars() {
        for (CapturePoint point : dataStore.getPoints()) {
            BossBar bar = getOrCreateBossBar(point);
            updateBossBarAppearance(point, bar);
        }
    }

    public void cleanupAllBossBars() {
        for (BossBar bar : bossBars.values()) {
            bar.removeAll();
        }
        bossBars.clear();
    }

    public BossBar getBossBar(String pointName) {
        if (pointName == null) {
            return null;
        }
        return bossBars.get(pointName.toLowerCase(Locale.ROOT));
    }

    private BossBar getOrCreateBossBar(CapturePoint point) {
        String key = pointKey(point);
        return bossBars.computeIfAbsent(key, k -> Bukkit.createBossBar(point.getName(), BarColor.WHITE, BarStyle.SOLID));
    }

    private void updateBossBarAppearance(CapturePoint point, BossBar bar) {
        double clampedProgress = Math.max(0.0, Math.min(1.0, point.getProgress()));
        bar.setProgress(clampedProgress);

        BarColor barColor = resolveBarColor(point);
        bar.setColor(barColor);

        String pct = String.valueOf((int) Math.round(clampedProgress * 100.0));
        String activeTeamName = resolveDisplayTeamName(point);
        TeamData activeTeam = activeTeamName == null ? null : dataStore.getTeam(activeTeamName);
        String colorTag = activeTeam == null ? TeamColor.WHITE.getMiniMessageTag() : activeTeam.getColor().getMiniMessageTag();

        String template;
        if (point.getState() == CaptureState.CONTESTED) {
            template = titleContested;
        } else if (point.getState() == CaptureState.NEUTRALIZING) {
            template = titleNeutralizing;
        } else if (point.getOwnerTeam() != null) {
            template = titleOwned;
        } else if (point.getCapturingTeam() != null && clampedProgress > 0.0) {
            template = titleCapturing;
        } else {
            template = titleNeutral;
        }

        Map<String, String> unparsed = Map.of(
                "point", point.getName(),
                "team", activeTeamName == null ? "None" : activeTeamName,
                "progress", pct
        );
        Map<String, String> parsed = Map.of("color", colorTag);
        bar.setTitle(messageUtil.formatLegacyString(template, unparsed, parsed));
    }

    private String resolveDisplayTeamName(CapturePoint point) {
        if (point.getState() == CaptureState.NEUTRALIZING) {
            if (point.getLastAnnouncedTeam() != null) {
                return point.getLastAnnouncedTeam();
            }
            return point.getOwnerTeam() != null ? point.getOwnerTeam() : point.getCapturingTeam();
        }
        if (point.getOwnerTeam() != null) {
            return point.getOwnerTeam();
        }
        if (point.getCapturingTeam() != null) {
            return point.getCapturingTeam();
        }
        return "None";
    }

    private BarColor resolveBarColor(CapturePoint point) {
        if (point.getState() == CaptureState.CONTESTED) {
            return BarColor.YELLOW;
        }
        if (point.getOwnerTeam() != null) {
            TeamData owner = dataStore.getTeam(point.getOwnerTeam());
            return owner == null ? BarColor.WHITE : owner.getColor().getBarColor();
        }
        if (point.getCapturingTeam() != null && point.getProgress() > 0.0) {
            TeamData capturing = dataStore.getTeam(point.getCapturingTeam());
            return capturing == null ? BarColor.WHITE : capturing.getColor().getBarColor();
        }
        return BarColor.WHITE;
    }

    private void broadcastPointEvent(String messageKey, CapturePoint point, String teamName) {
        TeamData team = teamName == null ? null : dataStore.getTeam(teamName);
        String colorTag = team == null ? TeamColor.WHITE.getMiniMessageTag() : team.getColor().getMiniMessageTag();

        Map<String, String> unparsed = Map.of(
                "point", point.getName(),
                "team", teamName == null ? "None" : teamName
        );
        Map<String, String> parsed = Map.of("color", colorTag);
        messageUtil.broadcast(messageKey, unparsed, parsed);
    }

    private void playSoundToPlayers(Sound sound, List<Player> players) {
        if (sound == null || players == null || players.isEmpty()) {
            return;
        }
        for (Player player : players) {
            if (player.isOnline()) {
                player.playSound(player.getLocation(), sound, 1.0f, 1.0f);
            }
        }
    }

    private static String pointKey(CapturePoint point) {
        return point.getName().toLowerCase(Locale.ROOT);
    }
}
