package ua.portfolio.dailyquests.command;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.dailyquests.DailyQuestsPlugin;
import ua.portfolio.dailyquests.config.QuestConfig;
import ua.portfolio.dailyquests.model.QuestModels.LeaderboardEntry;
import ua.portfolio.dailyquests.model.QuestModels.QuestDefinition;
import ua.portfolio.dailyquests.model.QuestModels.QuestProgress;
import ua.portfolio.dailyquests.service.QuestService;
import ua.portfolio.dailyquests.storage.SqliteQuestStorage;
import ua.portfolio.dailyquests.util.MessageUtil;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Handles /quests [list|top|reset|addprogress|reload].
 */
public class QuestsCommand implements TabExecutor {

    private final DailyQuestsPlugin plugin;
    private final QuestConfig config;
    private final SqliteQuestStorage storage;
    private final QuestService service;
    private final MessageUtil messages;

    public QuestsCommand(
            DailyQuestsPlugin plugin,
            QuestConfig config,
            SqliteQuestStorage storage,
            QuestService service,
            MessageUtil messages
    ) {
        this.plugin = plugin;
        this.config = config;
        this.storage = storage;
        this.service = service;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                messages.send(sender, "player-only");
                return true;
            }
            if (!player.hasPermission("dailyquests.use")) {
                messages.send(player, "no-permission");
                return true;
            }
            service.openQuestBoard(player);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list" -> handleList(sender);
            case "top" -> handleTop(sender);
            case "reset" -> handleReset(sender, args);
            case "addprogress" -> handleAddProgress(sender, args);
            case "reload" -> handleReload(sender);
            default -> {
                if (sender instanceof Player player && player.hasPermission("dailyquests.use")) {
                    service.openQuestBoard(player);
                } else {
                    handleList(sender);
                }
            }
        }
        return true;
    }

    private void handleList(CommandSender sender) {
        if (!sender.hasPermission("dailyquests.use")) {
            messages.send(sender, "no-permission");
            return;
        }
        messages.send(sender, "list-header");
        UUID playerUuid = sender instanceof Player p ? p.getUniqueId() : null;
        for (QuestDefinition q : config.getQuests()) {
            QuestProgress prog = playerUuid != null
                    ? storage.getProgress(playerUuid, q.id(), q.period().currentPeriodKey(service.getClock()))
                    : QuestProgress.EMPTY;
            String status = prog.claimed() ? "&a[CLAIMED]"
                    : (prog.progress() >= q.goal() ? "&e[READY]" : "&7[ACTIVE]");
            messages.send(sender, "list-entry", Map.of(
                    "period", q.period().name(),
                    "quest", q.displayName(),
                    "progress", String.valueOf(prog.progress()),
                    "goal", String.valueOf(q.goal()),
                    "status", status
            ));
        }
    }

    private void handleTop(CommandSender sender) {
        if (!sender.hasPermission("dailyquests.use")) {
            messages.send(sender, "no-permission");
            return;
        }
        List<LeaderboardEntry> top = storage.getTopCompleters(10);
        if (top.isEmpty()) {
            messages.send(sender, "top-empty");
            return;
        }
        messages.send(sender, "top-header");
        int rank = 1;
        for (LeaderboardEntry e : top) {
            messages.send(sender, "top-entry", Map.of(
                    "rank", String.valueOf(rank++),
                    "player", e.playerName(),
                    "count", String.valueOf(e.completedCount())
            ));
        }
    }

    private void handleReset(CommandSender sender, String[] args) {
        if (!sender.hasPermission("dailyquests.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        if (args.length < 2) {
            messages.send(sender, "usage-reset");
            return;
        }
        UUID uuid = resolveUuid(args[1]);
        if (uuid == null) {
            messages.send(sender, "player-not-found", Map.of("player", args[1]));
            return;
        }
        String questId = (args.length >= 3 && !args[2].equalsIgnoreCase("all")) ? args[2] : null;
        if (questId != null && config.getQuest(questId) == null) {
            messages.send(sender, "quest-not-found", Map.of("quest", questId));
            return;
        }
        storage.resetPlayer(uuid, questId);
        messages.send(sender, "reset-done", Map.of("player", args[1]));
    }

    private void handleAddProgress(CommandSender sender, String[] args) {
        if (!sender.hasPermission("dailyquests.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        if (args.length < 4) {
            messages.send(sender, "usage-addprogress");
            return;
        }
        QuestDefinition q = config.getQuest(args[2]);
        if (q == null) {
            messages.send(sender, "quest-not-found", Map.of("quest", args[2]));
            return;
        }
        int amount;
        try {
            amount = Integer.parseInt(args[3]);
        } catch (NumberFormatException ex) {
            messages.send(sender, "invalid-amount");
            return;
        }
        if (amount <= 0) {
            messages.send(sender, "invalid-amount");
            return;
        }
        UUID uuid = resolveUuid(args[1]);
        if (uuid == null) {
            messages.send(sender, "player-not-found", Map.of("player", args[1]));
            return;
        }
        int newProg = service.addManualProgress(uuid, q, amount);
        messages.send(sender, "addprogress-done", Map.of(
                "amount", String.valueOf(amount),
                "quest", q.id(),
                "player", args[1],
                "progress", String.valueOf(newProg),
                "goal", String.valueOf(q.goal())
        ));
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission("dailyquests.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        plugin.reloadAll();
        messages.send(sender, "reload-success");
    }

    private static UUID resolveUuid(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        if (cached != null) {
            return cached.getUniqueId();
        }
        if (!Bukkit.getOnlineMode()) {
            return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("list", "top"));
            if (sender.hasPermission("dailyquests.admin")) {
                subs.addAll(List.of("reset", "addprogress", "reload"));
            }
            for (String s : subs) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && sender.hasPermission("dailyquests.admin")
                && (args[0].equalsIgnoreCase("reset") || args[0].equalsIgnoreCase("addprogress"))) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(p.getName());
                }
            }
        } else if (args.length == 3 && sender.hasPermission("dailyquests.admin")
                && (args[0].equalsIgnoreCase("reset") || args[0].equalsIgnoreCase("addprogress"))) {
            for (QuestDefinition q : config.getQuests()) {
                if (q.id().startsWith(args[2].toLowerCase(Locale.ROOT))) {
                    out.add(q.id());
                }
            }
        }
        return out;
    }
}
