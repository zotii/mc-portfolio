package ua.portfolio.capturepoints.command;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import ua.portfolio.capturepoints.CapturePointsPlugin;
import ua.portfolio.capturepoints.manager.CaptureManager;
import ua.portfolio.capturepoints.model.CapturePoint;
import ua.portfolio.capturepoints.model.TeamData;
import ua.portfolio.capturepoints.model.TeamData.TeamColor;
import ua.portfolio.capturepoints.storage.DataStore;
import ua.portfolio.capturepoints.util.MessageUtil;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Handles /cp (alias /capturepoints) subcommands and tab completion.
 */
public class CaptureCommand implements CommandExecutor, TabCompleter {

    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");
    private static final Pattern VALID_PLAYER_NAME = Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    private final CapturePointsPlugin plugin;
    private final DataStore dataStore;
    private final CaptureManager captureManager;
    private final MessageUtil messageUtil;

    public CaptureCommand(
            CapturePointsPlugin plugin,
            DataStore dataStore,
            CaptureManager captureManager,
            MessageUtil messageUtil
    ) {
        this.plugin = plugin;
        this.dataStore = dataStore;
        this.captureManager = captureManager;
        this.messageUtil = messageUtil;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            if (!checkPermission(sender, "capturepoints.use")) {
                return true;
            }
            sendHelp(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "create" -> handleCreate(sender, args);
            case "delete" -> handleDelete(sender, args);
            case "list" -> handleList(sender);
            case "top" -> handleTop(sender);
            case "team" -> handleTeam(sender, args);
            case "reload" -> handleReload(sender);
            default -> messageUtil.send(sender, "unknown-subcommand");
        }
        return true;
    }

    private void handleCreate(CommandSender sender, String[] args) {
        if (!checkPermission(sender, "capturepoints.admin")) {
            return;
        }
        if (!(sender instanceof Player player)) {
            messageUtil.send(sender, "player-only");
            return;
        }
        if (args.length < 2) {
            messageUtil.send(sender, "usage-create");
            return;
        }

        String name = args[1];
        if (!VALID_NAME.matcher(name).matches()) {
            messageUtil.send(sender, "invalid-name", Map.of("name", name));
            return;
        }
        if (dataStore.pointExists(name)) {
            messageUtil.send(sender, "point-already-exists", Map.of("point", name));
            return;
        }

        double defaultRadius = plugin.getConfig().getDouble("default-radius", 8.0);
        if (defaultRadius <= 0.0 || !Double.isFinite(defaultRadius)) {
            defaultRadius = 8.0;
        }
        int defaultTime = Math.max(1, plugin.getConfig().getInt("default-capture-time-seconds", 15));

        Location loc = player.getLocation();
        String worldName = loc.getWorld().getName();
        CapturePoint point = dataStore.createPoint(
                name,
                worldName,
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                defaultRadius,
                defaultTime
        );
        captureManager.handlePointCreated(point);

        messageUtil.send(sender, "point-created", Map.of(
                "point", point.getName(),
                "world", worldName,
                "x", String.format(Locale.ROOT, "%.1f", point.getX()),
                "y", String.format(Locale.ROOT, "%.1f", point.getY()),
                "z", String.format(Locale.ROOT, "%.1f", point.getZ()),
                "radius", String.format(Locale.ROOT, "%.1f", point.getRadius())
        ));
    }

    private void handleDelete(CommandSender sender, String[] args) {
        if (!checkPermission(sender, "capturepoints.admin")) {
            return;
        }
        if (args.length < 2) {
            messageUtil.send(sender, "usage-delete");
            return;
        }

        String name = args[1];
        CapturePoint existing = dataStore.getPoint(name);
        if (existing == null) {
            messageUtil.send(sender, "point-not-found", Map.of("point", name));
            return;
        }

        String canonical = existing.getName();
        captureManager.handlePointDeleted(canonical);
        dataStore.deletePoint(canonical);
        messageUtil.send(sender, "point-deleted", Map.of("point", canonical));
    }

    private void handleList(CommandSender sender) {
        if (!checkPermission(sender, "capturepoints.use")) {
            return;
        }
        if (dataStore.getPoints().isEmpty()) {
            messageUtil.send(sender, "no-points");
            return;
        }

        List<CapturePoint> sorted = new ArrayList<>(dataStore.getPoints());
        sorted.sort(Comparator.comparing(p -> p.getName().toLowerCase(Locale.ROOT)));

        messageUtil.send(sender, "list-header");
        for (CapturePoint point : sorted) {
            String owner = point.getOwnerTeam() == null ? "None" : point.getOwnerTeam();
            TeamData ownerTeam = point.getOwnerTeam() == null ? null : dataStore.getTeam(point.getOwnerTeam());
            String colorTag = ownerTeam == null
                    ? TeamColor.WHITE.getMiniMessageTag()
                    : ownerTeam.getColor().getMiniMessageTag();

            messageUtil.send(sender, "list-entry",
                    Map.of(
                            "point", point.getName(),
                            "world", point.getWorldName(),
                            "x", String.format(Locale.ROOT, "%.1f", point.getX()),
                            "y", String.format(Locale.ROOT, "%.1f", point.getY()),
                            "z", String.format(Locale.ROOT, "%.1f", point.getZ()),
                            "radius", String.format(Locale.ROOT, "%.1f", point.getRadius()),
                            "owner", owner,
                            "state", point.getState().name()
                    ),
                    Map.of("color", colorTag)
            );
        }
    }

    private void handleTop(CommandSender sender) {
        if (!checkPermission(sender, "capturepoints.top")) {
            return;
        }
        if (dataStore.getTeams().isEmpty()) {
            messageUtil.send(sender, "no-teams");
            return;
        }

        int limit = Math.max(1, plugin.getConfig().getInt("top-limit", 10));
        List<TeamData> sorted = new ArrayList<>(dataStore.getTeams());
        sorted.sort(Comparator.comparingLong(TeamData::getScore).reversed()
                .thenComparing(t -> t.getName().toLowerCase(Locale.ROOT)));

        messageUtil.send(sender, "top-header");
        int count = Math.min(limit, sorted.size());
        for (int i = 0; i < count; i++) {
            TeamData team = sorted.get(i);
            messageUtil.send(sender, "top-entry",
                    Map.of(
                            "rank", String.valueOf(i + 1),
                            "team", team.getName(),
                            "score", String.valueOf(team.getScore()),
                            "members", String.valueOf(team.getMembers().size())
                    ),
                    Map.of("color", team.getColor().getMiniMessageTag())
            );
        }
    }

    private void handleTeam(CommandSender sender, String[] args) {
        if (args.length < 2) {
            if (!checkPermission(sender, "capturepoints.use")) {
                return;
            }
            sendHelp(sender);
            return;
        }

        String teamSub = args[1].toLowerCase(Locale.ROOT);
        switch (teamSub) {
            case "create" -> handleTeamCreate(sender, args);
            case "delete" -> handleTeamDelete(sender, args);
            case "join" -> handleTeamJoin(sender, args);
            case "leave" -> handleTeamLeave(sender, args);
            case "list" -> handleTeamList(sender);
            default -> messageUtil.send(sender, "unknown-subcommand");
        }
    }

    private void handleTeamCreate(CommandSender sender, String[] args) {
        if (!checkPermission(sender, "capturepoints.admin")) {
            return;
        }
        if (args.length < 3) {
            messageUtil.send(sender, "usage-team-create");
            return;
        }

        String name = args[2];
        if (!VALID_NAME.matcher(name).matches()) {
            messageUtil.send(sender, "invalid-name", Map.of("name", name));
            return;
        }
        if (dataStore.teamExists(name)) {
            messageUtil.send(sender, "team-already-exists", Map.of("team", name));
            return;
        }

        TeamColor color = TeamColor.WHITE;
        if (args.length >= 4) {
            Optional<TeamColor> parsed = TeamColor.parse(args[3]);
            if (parsed.isEmpty()) {
                messageUtil.send(sender, "invalid-color", Map.of("color", args[3]));
                return;
            }
            color = parsed.get();
        }

        TeamData created = dataStore.createTeam(name, color);
        messageUtil.send(sender, "team-created",
                Map.of("team", created.getName()),
                Map.of("color", created.getColor().getMiniMessageTag())
        );
    }

    private void handleTeamDelete(CommandSender sender, String[] args) {
        if (!checkPermission(sender, "capturepoints.admin")) {
            return;
        }
        if (args.length < 3) {
            messageUtil.send(sender, "usage-team-delete");
            return;
        }

        String name = args[2];
        TeamData existing = dataStore.getTeam(name);
        if (existing == null) {
            messageUtil.send(sender, "team-not-found", Map.of("team", name));
            return;
        }

        String canonical = existing.getName();
        dataStore.deleteTeam(canonical);
        captureManager.refreshAllBossBars();
        messageUtil.send(sender, "team-deleted", Map.of("team", canonical));
    }

    private void handleTeamJoin(CommandSender sender, String[] args) {
        if (args.length < 3) {
            if (!sender.hasPermission("capturepoints.team.join") && !sender.hasPermission("capturepoints.admin")) {
                messageUtil.send(sender, "no-permission");
                return;
            }
            messageUtil.send(sender, "usage-team-join");
            return;
        }

        boolean targetingOther = args.length >= 4;
        if (targetingOther) {
            if (!checkPermission(sender, "capturepoints.admin")) {
                return;
            }
        } else {
            if (!checkPermission(sender, "capturepoints.team.join")) {
                return;
            }
            if (!(sender instanceof Player)) {
                messageUtil.send(sender, "player-only");
                return;
            }
        }

        TeamData targetTeam = dataStore.getTeam(args[2]);
        if (targetTeam == null) {
            messageUtil.send(sender, "team-not-found", Map.of("team", args[2]));
            return;
        }

        UUID targetUuid;
        String targetName;
        if (!targetingOther) {
            Player self = (Player) sender;
            targetUuid = self.getUniqueId();
            targetName = self.getName();
        } else {
            ResolvedTarget resolved = resolveTargetPlayer(args[3]);
            if (resolved == null) {
                messageUtil.send(sender, "player-not-found", Map.of("player", args[3]));
                return;
            }
            targetUuid = resolved.uuid();
            targetName = resolved.name();
        }

        TeamData current = dataStore.getPlayerTeam(targetUuid);
        if (current != null && current.getName().equalsIgnoreCase(targetTeam.getName())) {
            messageUtil.send(sender, "team-already-in",
                    Map.of("player", targetName, "team", targetTeam.getName()),
                    Map.of("color", targetTeam.getColor().getMiniMessageTag())
            );
            return;
        }

        dataStore.joinTeam(targetUuid, targetName, targetTeam);
        if (!targetingOther) {
            messageUtil.send(sender, "team-joined",
                    Map.of("team", targetTeam.getName()),
                    Map.of("color", targetTeam.getColor().getMiniMessageTag())
            );
        } else {
            messageUtil.send(sender, "team-joined-other",
                    Map.of("player", targetName, "team", targetTeam.getName()),
                    Map.of("color", targetTeam.getColor().getMiniMessageTag())
            );
        }
    }

    private void handleTeamLeave(CommandSender sender, String[] args) {
        boolean targetingOther = args.length >= 3;
        if (targetingOther) {
            if (!checkPermission(sender, "capturepoints.admin")) {
                return;
            }
        } else {
            if (!checkPermission(sender, "capturepoints.team.leave")) {
                return;
            }
            if (!(sender instanceof Player)) {
                messageUtil.send(sender, "player-only");
                return;
            }
        }

        UUID targetUuid;
        String targetName;
        if (!targetingOther) {
            Player self = (Player) sender;
            targetUuid = self.getUniqueId();
            targetName = self.getName();
        } else {
            ResolvedTarget resolved = resolveTargetPlayer(args[2]);
            if (resolved == null) {
                messageUtil.send(sender, "player-not-found", Map.of("player", args[2]));
                return;
            }
            targetUuid = resolved.uuid();
            targetName = resolved.name();
        }

        TeamData left = dataStore.leaveTeam(targetUuid);
        if (left == null) {
            messageUtil.send(sender, "team-not-in", Map.of("player", targetName));
            return;
        }

        if (!targetingOther) {
            messageUtil.send(sender, "team-left", Map.of("team", left.getName()));
        } else {
            messageUtil.send(sender, "team-left-other", Map.of("player", targetName, "team", left.getName()));
        }
    }

    private void handleTeamList(CommandSender sender) {
        if (!checkPermission(sender, "capturepoints.use")) {
            return;
        }
        if (dataStore.getTeams().isEmpty()) {
            messageUtil.send(sender, "no-teams");
            return;
        }

        List<TeamData> sorted = new ArrayList<>(dataStore.getTeams());
        sorted.sort(Comparator.comparing(t -> t.getName().toLowerCase(Locale.ROOT)));

        messageUtil.send(sender, "team-list-header");
        for (TeamData team : sorted) {
            messageUtil.send(sender, "team-list-entry",
                    Map.of(
                            "team", team.getName(),
                            "members", String.valueOf(team.getMembers().size()),
                            "score", String.valueOf(team.getScore())
                    ),
                    Map.of("color", team.getColor().getMiniMessageTag())
            );
        }
    }

    private void handleReload(CommandSender sender) {
        if (!checkPermission(sender, "capturepoints.admin")) {
            return;
        }
        plugin.reloadPlugin();
        messageUtil.send(sender, "reload-success");
    }

    private void sendHelp(CommandSender sender) {
        messageUtil.send(sender, "help-header");
        for (String line : messageUtil.getRawList("help-lines")) {
            sender.sendMessage(messageUtil.format(line));
        }
    }

    private boolean checkPermission(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }
        messageUtil.send(sender, "no-permission");
        return false;
    }

    /**
     * Non-blocking player resolution chain:
     * 1. Online exact match
     * 2. Paper cached offline player (non-blocking)
     * 3. DataStore known member-names cache
     * 4. Deterministic offline UUID when allow-offline-players is true
     */
    private ResolvedTarget resolveTargetPlayer(String inputName) {
        if (inputName == null || inputName.isBlank()) {
            return null;
        }

        Player online = Bukkit.getPlayerExact(inputName);
        if (online != null) {
            return new ResolvedTarget(online.getUniqueId(), online.getName());
        }

        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(inputName);
        if (cached != null) {
            String resolvedName = cached.getName() != null ? cached.getName() : inputName;
            return new ResolvedTarget(cached.getUniqueId(), resolvedName);
        }

        Optional<UUID> storedUuid = dataStore.findMemberUuidByName(inputName);
        if (storedUuid.isPresent()) {
            UUID uuid = storedUuid.get();
            String storedName = dataStore.getMemberName(uuid);
            return new ResolvedTarget(uuid, storedName != null ? storedName : inputName);
        }

        boolean allowOffline = plugin.getConfig().getBoolean("allow-offline-players", true);
        if (allowOffline && VALID_PLAYER_NAME.matcher(inputName).matches()) {
            UUID offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + inputName).getBytes(StandardCharsets.UTF_8));
            return new ResolvedTarget(offlineUuid, inputName);
        }

        return null;
    }

    private record ResolvedTarget(UUID uuid, String name) {
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> candidates = new ArrayList<>();
            if (sender.hasPermission("capturepoints.use")) {
                candidates.add("list");
                candidates.add("team");
                candidates.add("help");
            }
            if (sender.hasPermission("capturepoints.top")) {
                candidates.add("top");
            }
            if (sender.hasPermission("capturepoints.admin")) {
                candidates.add("create");
                candidates.add("delete");
                candidates.add("reload");
            }
            return filterPrefix(candidates, args[0]);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            if (sub.equals("delete") && sender.hasPermission("capturepoints.admin")) {
                List<String> pointNames = dataStore.getPoints().stream().map(CapturePoint::getName).toList();
                return filterPrefix(pointNames, args[1]);
            }
            if (sub.equals("team")) {
                List<String> teamSubs = new ArrayList<>();
                if (sender.hasPermission("capturepoints.use")) {
                    teamSubs.add("list");
                }
                if (sender.hasPermission("capturepoints.team.join")) {
                    teamSubs.add("join");
                }
                if (sender.hasPermission("capturepoints.team.leave")) {
                    teamSubs.add("leave");
                }
                if (sender.hasPermission("capturepoints.admin")) {
                    teamSubs.add("create");
                    teamSubs.add("delete");
                }
                return filterPrefix(teamSubs, args[1]);
            }
            return List.of();
        }

        if (sub.equals("team")) {
            String teamSub = args[1].toLowerCase(Locale.ROOT);
            if (args.length == 3) {
                if ((teamSub.equals("delete") && sender.hasPermission("capturepoints.admin"))
                        || (teamSub.equals("join") && (sender.hasPermission("capturepoints.team.join")
                        || sender.hasPermission("capturepoints.admin")))) {
                    List<String> teamNames = dataStore.getTeams().stream().map(TeamData::getName).toList();
                    return filterPrefix(teamNames, args[2]);
                }
                if (teamSub.equals("leave") && sender.hasPermission("capturepoints.admin")) {
                    return filterPrefix(onlinePlayerNames(), args[2]);
                }
            } else if (args.length == 4) {
                if (teamSub.equals("create") && sender.hasPermission("capturepoints.admin")) {
                    List<String> colors = Arrays.stream(TeamColor.values()).map(Enum::name).toList();
                    return filterPrefix(colors, args[3]);
                }
                if (teamSub.equals("join") && sender.hasPermission("capturepoints.admin")) {
                    return filterPrefix(onlinePlayerNames(), args[3]);
                }
            }
        }

        return List.of();
    }

    private static List<String> onlinePlayerNames() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
    }

    private static List<String> filterPrefix(List<String> candidates, String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String candidate : candidates) {
            if (candidate.toLowerCase(Locale.ROOT).startsWith(lower)) {
                matches.add(candidate);
            }
        }
        matches.sort(String.CASE_INSENSITIVE_ORDER);
        return matches;
    }
}
