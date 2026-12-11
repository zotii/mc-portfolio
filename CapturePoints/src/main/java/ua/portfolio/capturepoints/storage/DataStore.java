package ua.portfolio.capturepoints.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.CapturePoint.CaptureState;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Handles YAML persistence for teams (teams.yml) and capture points (points.yml).
 * Always loads teams before points so stale team references on points can be reconciled.
 */
public class DataStore {

    private final JavaPlugin plugin;
    private final Logger logger;
    private final File teamsFile;
    private final File pointsFile;

    private final Map<String, TeamData> teams = new LinkedHashMap<>();
    private final Map<String, CapturePoint> points = new LinkedHashMap<>();
    private final Map<UUID, String> playerToTeam = new HashMap<>();
    private final Map<UUID, String> memberNames = new HashMap<>();

    private boolean teamsDirty;
    private boolean pointsDirty;

    public DataStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.teamsFile = new File(plugin.getDataFolder(), "teams.yml");
        this.pointsFile = new File(plugin.getDataFolder(), "points.yml");
    }

    public void loadAll(double defaultRadius, int defaultCaptureTimeSeconds) {
        loadTeams();
        loadPoints(defaultRadius, defaultCaptureTimeSeconds);
    }

    public void loadTeams() {
        teams.clear();
        playerToTeam.clear();
        memberNames.clear();
        teamsDirty = false;

        if (!teamsFile.exists()) {
            return;
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(teamsFile);
        ConfigurationSection section = yaml.getConfigurationSection("teams");
        if (section == null) {
            return;
        }

        for (String teamKey : section.getKeys(false)) {
            ConfigurationSection teamSec = section.getConfigurationSection(teamKey);
            if (teamSec == null) {
                continue;
            }

            String rawColor = teamSec.getString("color", "WHITE");
            TeamColor color = TeamColor.parse(rawColor).orElseGet(() -> {
                logger.warning("Invalid color '" + rawColor + "' for team '" + teamKey + "', defaulting to WHITE.");
                return TeamColor.WHITE;
            });

            long score = Math.max(0L, teamSec.getLong("score", 0L));
            TeamData team = new TeamData(teamKey, color, score, Collections.emptySet());

            List<String> rawMembers = teamSec.getStringList("members");
            for (String uuidStr : rawMembers) {
                UUID uuid;
                try {
                    uuid = UUID.fromString(uuidStr);
                } catch (IllegalArgumentException ex) {
                    logger.warning("Skipping invalid UUID '" + uuidStr + "' in team '" + teamKey + "'.");
                    continue;
                }
                if (playerToTeam.containsKey(uuid)) {
                    logger.warning("Player UUID " + uuid + " appears in multiple teams; skipping duplicate in '" + teamKey + "'.");
                    continue;
                }
                team.addMember(uuid);
                playerToTeam.put(uuid, team.getName());
            }

            ConfigurationSection namesSec = teamSec.getConfigurationSection("member-names");
            if (namesSec != null) {
                for (String uuidStr : namesSec.getKeys(false)) {
                    try {
                        UUID uuid = UUID.fromString(uuidStr);
                        String playerName = namesSec.getString(uuidStr);
                        if (playerName != null && !playerName.isBlank()) {
                            memberNames.put(uuid, playerName);
                        }
                    } catch (IllegalArgumentException ex) {
                        logger.warning("Skipping invalid UUID '" + uuidStr + "' in member-names of team '" + teamKey + "'.");
                    }
                }
            }

            teams.put(teamKey.toLowerCase(Locale.ROOT), team);
        }
    }

    public void loadPoints(double defaultRadius, int defaultCaptureTimeSeconds) {
        points.clear();
        pointsDirty = false;

        if (!pointsFile.exists()) {
            return;
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(pointsFile);
        ConfigurationSection section = yaml.getConfigurationSection("points");
        if (section == null) {
            return;
        }

        for (String pointKey : section.getKeys(false)) {
            ConfigurationSection pointSec = section.getConfigurationSection(pointKey);
            if (pointSec == null) {
                continue;
            }

            String worldName = pointSec.getString("world");
            if (worldName == null || worldName.isBlank()) {
                logger.warning("Skipping capture point '" + pointKey + "': missing world name.");
                continue;
            }

            double x = pointSec.getDouble("x");
            double y = pointSec.getDouble("y");
            double z = pointSec.getDouble("z");
            double radius = pointSec.getDouble("radius", defaultRadius);
            if (radius <= 0.0 || !Double.isFinite(radius)) {
                logger.warning("Invalid radius for point '" + pointKey + "', using default " + defaultRadius + ".");
                radius = defaultRadius > 0.0 ? defaultRadius : 8.0;
            }

            int captureTime = pointSec.getInt("capture-time-seconds", defaultCaptureTimeSeconds);
            if (captureTime < 1) {
                captureTime = Math.max(1, defaultCaptureTimeSeconds);
            }

            String ownerTeam = pointSec.getString("owner-team");
            if (ownerTeam != null && ownerTeam.isBlank()) {
                ownerTeam = null;
            }
            String capturingTeam = pointSec.getString("capturing-team");
            if (capturingTeam != null && capturingTeam.isBlank()) {
                capturingTeam = null;
            }
            double progress = pointSec.getDouble("progress", 0.0);

            String rawState = pointSec.getString("state", "UNCONTESTED");
            CaptureState state;
            try {
                state = CaptureState.valueOf(rawState.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                logger.warning("Invalid state '" + rawState + "' for point '" + pointKey + "', defaulting to UNCONTESTED.");
                state = CaptureState.UNCONTESTED;
            }

            // Reconcile team references against loaded teams
            if (ownerTeam != null) {
                TeamData resolvedOwner = getTeam(ownerTeam);
                if (resolvedOwner == null) {
                    logger.warning("Point '" + pointKey + "' references unknown owner team '" + ownerTeam + "'; resetting ownership.");
                    ownerTeam = null;
                    capturingTeam = null;
                    progress = 0.0;
                    state = CaptureState.UNCONTESTED;
                } else {
                    ownerTeam = resolvedOwner.getName();
                    capturingTeam = null;
                }
            }

            if (capturingTeam != null) {
                TeamData resolvedCapturing = getTeam(capturingTeam);
                if (resolvedCapturing == null) {
                    logger.warning("Point '" + pointKey + "' references unknown capturing team '" + capturingTeam + "'; clearing.");
                    capturingTeam = null;
                    progress = 0.0;
                    state = CaptureState.UNCONTESTED;
                } else {
                    capturingTeam = resolvedCapturing.getName();
                }
            }

            if (ownerTeam == null && progress <= 0.0) {
                capturingTeam = null;
            }

            CapturePoint point = new CapturePoint(
                    pointKey,
                    worldName,
                    x,
                    y,
                    z,
                    radius,
                    captureTime,
                    ownerTeam,
                    capturingTeam,
                    progress,
                    state
            );
            points.put(pointKey.toLowerCase(Locale.ROOT), point);
        }
    }

    public void saveTeamsImmediate() {
        ensureDataFolder();
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.createSection("teams");
        for (TeamData team : teams.values()) {
            String base = "teams." + team.getName();
            yaml.set(base + ".color", team.getColor().name());
            yaml.set(base + ".score", team.getScore());

            List<String> memberIds = new ArrayList<>(team.getMembers().size());
            for (UUID uuid : team.getMembers()) {
                memberIds.add(uuid.toString());
                String cachedName = memberNames.get(uuid);
                if (cachedName != null && !cachedName.isBlank()) {
                    yaml.set(base + ".member-names." + uuid, cachedName);
                }
            }
            yaml.set(base + ".members", memberIds);
        }
        try {
            yaml.save(teamsFile);
            teamsDirty = false;
        } catch (IOException ex) {
            logger.severe("Failed to save teams.yml: " + ex.getMessage());
        }
    }

    public void savePointsImmediate() {
        ensureDataFolder();
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.createSection("points");
        for (CapturePoint point : points.values()) {
            String base = "points." + point.getName();
            yaml.set(base + ".world", point.getWorldName());
            yaml.set(base + ".x", point.getX());
            yaml.set(base + ".y", point.getY());
            yaml.set(base + ".z", point.getZ());
            yaml.set(base + ".radius", point.getRadius());
            yaml.set(base + ".capture-time-seconds", point.getCaptureTimeSeconds());
            yaml.set(base + ".owner-team", point.getOwnerTeam());
            yaml.set(base + ".capturing-team", point.getCapturingTeam());
            yaml.set(base + ".progress", point.getProgress());
            yaml.set(base + ".state", point.getState().name());
        }
        try {
            yaml.save(pointsFile);
            pointsDirty = false;
        } catch (IOException ex) {
            logger.severe("Failed to save points.yml: " + ex.getMessage());
        }
    }

    public void saveIfDirty() {
        if (teamsDirty) {
            saveTeamsImmediate();
        }
        if (pointsDirty) {
            savePointsImmediate();
        }
    }

    public void saveAll() {
        saveTeamsImmediate();
        savePointsImmediate();
    }

    public void markTeamsDirty() {
        this.teamsDirty = true;
    }

    public void markPointsDirty() {
        this.pointsDirty = true;
    }

    private void ensureDataFolder() {
        File dir = plugin.getDataFolder();
        if (!dir.exists() && !dir.mkdirs()) {
            logger.warning("Could not create plugin data folder: " + dir.getAbsolutePath());
        }
    }

    // --- Team Operations ---

    public Collection<TeamData> getTeams() {
        return Collections.unmodifiableCollection(teams.values());
    }

    public TeamData getTeam(String name) {
        if (name == null) {
            return null;
        }
        return teams.get(name.toLowerCase(Locale.ROOT));
    }

    public boolean teamExists(String name) {
        return getTeam(name) != null;
    }

    public TeamData createTeam(String name, TeamColor color) {
        TeamData team = new TeamData(name, color);
        teams.put(name.toLowerCase(Locale.ROOT), team);
        saveTeamsImmediate();
        return team;
    }

    public TeamData getPlayerTeam(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        String teamName = playerToTeam.get(uuid);
        return teamName == null ? null : getTeam(teamName);
    }

    public void joinTeam(UUID uuid, String playerName, TeamData targetTeam) {
        TeamData previous = getPlayerTeam(uuid);
        if (previous != null) {
            previous.removeMember(uuid);
        }
        targetTeam.addMember(uuid);
        playerToTeam.put(uuid, targetTeam.getName());
        if (playerName != null && !playerName.isBlank()) {
            memberNames.put(uuid, playerName);
        }
        saveTeamsImmediate();
    }

    public TeamData leaveTeam(UUID uuid) {
        TeamData current = getPlayerTeam(uuid);
        if (current == null) {
            return null;
        }
        current.removeMember(uuid);
        playerToTeam.remove(uuid);
        saveTeamsImmediate();
        return current;
    }

    public boolean deleteTeam(String name) {
        TeamData team = getTeam(name);
        if (team == null) {
            return false;
        }
        String canonical = team.getName();
        for (UUID memberId : new ArrayList<>(team.getMembers())) {
            playerToTeam.remove(memberId);
        }
        team.getMembers().clear();
        teams.remove(canonical.toLowerCase(Locale.ROOT));

        for (CapturePoint point : points.values()) {
            if (canonical.equalsIgnoreCase(point.getOwnerTeam())) {
                point.setOwnerTeam(null);
                point.setCapturingTeam(null);
                point.setProgress(0.0);
                point.setState(CaptureState.UNCONTESTED);
                point.resetAnnouncementTrackers();
            } else if (canonical.equalsIgnoreCase(point.getCapturingTeam())) {
                point.setCapturingTeam(null);
                point.setProgress(0.0);
                point.setState(CaptureState.UNCONTESTED);
                point.resetAnnouncementTrackers();
            }
        }

        saveAll();
        return true;
    }

    public void updateMemberName(UUID uuid, String playerName) {
        if (uuid == null || playerName == null || playerName.isBlank()) {
            return;
        }
        if (playerToTeam.containsKey(uuid)) {
            String prev = memberNames.get(uuid);
            if (!playerName.equals(prev)) {
                memberNames.put(uuid, playerName);
                teamsDirty = true;
            }
        }
    }

    public Optional<UUID> findMemberUuidByName(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return Optional.empty();
        }
        for (Map.Entry<UUID, String> entry : memberNames.entrySet()) {
            if (entry.getValue() != null && entry.getValue().equalsIgnoreCase(playerName)) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    public String getMemberName(UUID uuid) {
        return memberNames.get(uuid);
    }

    // --- CapturePoint Operations ---

    public Collection<CapturePoint> getPoints() {
        return Collections.unmodifiableCollection(points.values());
    }

    public CapturePoint getPoint(String name) {
        if (name == null) {
            return null;
        }
        return points.get(name.toLowerCase(Locale.ROOT));
    }

    public boolean pointExists(String name) {
        return getPoint(name) != null;
    }

    public CapturePoint createPoint(
            String name,
            String worldName,
            double x,
            double y,
            double z,
            double radius,
            int captureTimeSeconds
    ) {
        CapturePoint point = new CapturePoint(name, worldName, x, y, z, radius, captureTimeSeconds);
        points.put(name.toLowerCase(Locale.ROOT), point);
        savePointsImmediate();
        return point;
    }

    public boolean deletePoint(String name) {
        if (name == null) {
            return false;
        }
        CapturePoint removed = points.remove(name.toLowerCase(Locale.ROOT));
        if (removed == null) {
            return false;
        }
        savePointsImmediate();
        return true;
    }
}
