package ua.portfolio.simpleauction.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.simpleauction.SimpleAuctionPlugin;
import ua.portfolio.simpleauction.model.AuctionModels.SortMode;
import ua.portfolio.simpleauction.service.AuctionService;
import ua.portfolio.simpleauction.storage.SqliteAuctionStorage;
import ua.portfolio.simpleauction.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Handles /ah [sell <price>|expired|listings|stats|reload].
 */
public class AuctionCommand implements TabExecutor {

    private final SimpleAuctionPlugin plugin;
    private final SqliteAuctionStorage storage;
    private final AuctionService service;
    private final MessageUtil messages;

    public AuctionCommand(
            SimpleAuctionPlugin plugin,
            SqliteAuctionStorage storage,
            AuctionService service,
            MessageUtil messages
    ) {
        this.plugin = plugin;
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
            if (!player.hasPermission("simpleauction.use")) {
                messages.send(player, "no-permission");
                return true;
            }
            service.openMarket(player, 1, SortMode.NEWEST);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "sell" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "player-only");
                    return true;
                }
                if (!player.hasPermission("simpleauction.sell")) {
                    messages.send(player, "no-permission");
                    return true;
                }
                if (args.length < 2) {
                    messages.send(player, "usage-sell");
                    return true;
                }
                service.createListingFromHand(player, args[1]);
            }
            case "search", "find" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "player-only");
                    return true;
                }
                if (!player.hasPermission("simpleauction.use")) {
                    messages.send(player, "no-permission");
                    return true;
                }
                if (args.length < 2) {
                    messages.send(player, "usage-search");
                    return true;
                }
                String query = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)).trim();
                service.openMarket(player, 1, SortMode.NEWEST, query);
            }
            case "expired", "claim", "bin" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "player-only");
                    return true;
                }
                if (!player.hasPermission("simpleauction.use")) {
                    messages.send(player, "no-permission");
                    return true;
                }
                service.openClaimBin(player);
            }
            case "listings", "mine" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "player-only");
                    return true;
                }
                if (!player.hasPermission("simpleauction.use")) {
                    messages.send(player, "no-permission");
                    return true;
                }
                service.openMyListings(player);
            }
            case "stats" -> {
                if (!sender.hasPermission("simpleauction.use")) {
                    messages.send(sender, "no-permission");
                    return true;
                }
                long now = System.currentTimeMillis();
                int active = storage.countAllActiveListings(now);
                int claimable = storage.countAllClaimBinItems();
                messages.send(sender, "stats-summary", Map.of(
                        "active", String.valueOf(active),
                        "claimable", String.valueOf(claimable)
                ));
            }
            case "reload" -> {
                if (!sender.hasPermission("simpleauction.admin")) {
                    messages.send(sender, "no-permission");
                    return true;
                }
                plugin.reloadAll();
                messages.send(sender, "reload-success");
            }
            default -> {
                if (sender instanceof Player player && player.hasPermission("simpleauction.use")) {
                    service.openMarket(player, 1, SortMode.NEWEST);
                } else {
                    messages.send(sender, "usage-sell");
                }
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("sell", "search", "expired", "listings", "stats"));
            if (sender.hasPermission("simpleauction.admin")) {
                subs.add("reload");
            }
            for (String s : subs) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
