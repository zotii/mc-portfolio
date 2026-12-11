package ua.portfolio.simpleeconomy.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import ua.portfolio.simpleeconomy.service.EconomyManager;
import ua.portfolio.simpleeconomy.storage.AccountSnapshot;
import ua.portfolio.simpleeconomy.util.MessageUtil;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Handles /baltop [limit] (aliases: /balancetop, /moneytop).
 */
public final class BaltopCommand implements TabExecutor {

    private final EconomyManager economyManager;
    private final MessageUtil messages;

    public BaltopCommand(EconomyManager economyManager, MessageUtil messages) {
        this.economyManager = Objects.requireNonNull(economyManager, "economyManager");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("simpleeconomy.baltop")) {
            messages.send(sender, "no-permission");
            return true;
        }
        int limit = 10;
        if (args.length >= 1) {
            try {
                limit = Math.max(1, Math.min(25, Integer.parseInt(args[0])));
            } catch (NumberFormatException ignored) {
            }
        }

        List<AccountSnapshot> top = economyManager.getTopBalances(limit);
        if (top.isEmpty()) {
            messages.send(sender, "baltop-empty");
            return true;
        }

        messages.send(sender, "baltop-header");
        int rank = 1;
        for (AccountSnapshot snap : top) {
            messages.send(sender, "baltop-entry", Map.of(
                    "rank", String.valueOf(rank++),
                    "player", snap.username(),
                    "balance", economyManager.formatCents(snap.balanceCents())
            ));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission("simpleeconomy.baltop")) {
            return List.of("5", "10", "20");
        }
        return Collections.emptyList();
    }
}
