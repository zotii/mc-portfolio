package ua.portfolio.simplebounties.command;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.simplebounties.SimpleBountiesPlugin;
import ua.portfolio.simplebounties.model.BountyModels.SortMode;
import ua.portfolio.simplebounties.service.BountyService;
import ua.portfolio.simplebounties.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Handles /bounty [set|check|top|remove|reload].
 */
public final class BountyCommand implements TabExecutor {

    private final SimpleBountiesPlugin plugin;
    private final BountyService bountyService;
    private final MessageUtil messages;

    public BountyCommand(SimpleBountiesPlugin plugin, BountyService bountyService, MessageUtil messages) {
        this.plugin = plugin;
        this.bountyService = bountyService;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                bountyService.sendTopHunters(sender);
                return true;
            }
            if (!player.hasPermission("simplebounties.use")) {
                messages.send(player, "no-permission");
                return true;
            }
            bountyService.openBountyGui(player, 1, SortMode.HIGHEST);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "set" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "player-only");
                    return true;
                }
                if (!player.hasPermission("simplebounties.set")) {
                    messages.send(player, "no-permission");
                    return true;
                }
                if (args.length < 3) {
                    messages.send(player, "usage");
                    return true;
                }
                OfflinePlayer target = resolvePlayer(args[1]);
                if (target == null) {
                    messages.send(player, "invalid-player", java.util.Map.of("target", args[1]));
                    return true;
                }
                bountyService.setBounty(player, target, args[2]);
            }
            case "check" -> {
                if (!sender.hasPermission("simplebounties.use")) {
                    messages.send(sender, "no-permission");
                    return true;
                }
                if (args.length < 2) {
                    messages.send(sender, "usage");
                    return true;
                }
                OfflinePlayer target = resolvePlayer(args[1]);
                if (target == null) {
                    messages.send(sender, "invalid-player", java.util.Map.of("target", args[1]));
                    return true;
                }
                bountyService.checkBounty(sender, target);
            }
            case "top" -> {
                if (!sender.hasPermission("simplebounties.use")) {
                    messages.send(sender, "no-permission");
                    return true;
                }
                bountyService.sendTopHunters(sender);
            }
            case "remove" -> {
                if (!sender.hasPermission("simplebounties.admin")) {
                    messages.send(sender, "no-permission");
                    return true;
                }
                if (args.length < 2) {
                    messages.send(sender, "usage");
                    return true;
                }
                OfflinePlayer target = resolvePlayer(args[1]);
                if (target == null) {
                    messages.send(sender, "invalid-player", java.util.Map.of("target", args[1]));
                    return true;
                }
                bountyService.removeBounty(sender, target);
            }
            case "reload" -> {
                if (!sender.hasPermission("simplebounties.admin")) {
                    messages.send(sender, "no-permission");
                    return true;
                }
                plugin.reloadPluginConfig();
                messages.send(sender, "reload-success");
            }
            default -> messages.send(sender, "usage");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>();
            if (sender.hasPermission("simplebounties.use")) {
                subs.add("check");
                subs.add("top");
            }
            if (sender.hasPermission("simplebounties.set")) {
                subs.add("set");
            }
            if (sender.hasPermission("simplebounties.admin")) {
                subs.add("remove");
                subs.add("reload");
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return subs.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("set".equals(sub) || "check".equals(sub)
                    || ("remove".equals(sub) && sender.hasPermission("simplebounties.admin"))) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                return Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .toList();
            }
        }
        if (args.length == 3 && "set".equalsIgnoreCase(args[0]) && sender.hasPermission("simplebounties.set")) {
            return List.of("100", "500", "1000", "5000");
        }
        return List.of();
    }

    private OfflinePlayer resolvePlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        if (cached != null) {
            return cached;
        }
        return null;
    }
}
