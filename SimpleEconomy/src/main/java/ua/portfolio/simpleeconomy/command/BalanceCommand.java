package ua.portfolio.simpleeconomy.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.simpleeconomy.service.EconomyManager;
import ua.portfolio.simpleeconomy.service.ResolvedPlayer;
import ua.portfolio.simpleeconomy.util.MessageUtil;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Handles /balance [player] (aliases: /bal, /money).
 */
public final class BalanceCommand implements TabExecutor {

    private final EconomyManager economyManager;
    private final MessageUtil messages;

    public BalanceCommand(EconomyManager economyManager, MessageUtil messages) {
        this.economyManager = Objects.requireNonNull(economyManager, "economyManager");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("simpleeconomy.balance")) {
            messages.send(sender, "no-permission");
            return true;
        }

        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                messages.send(sender, "usage-balance");
                return true;
            }
            long cents = economyManager.getBalanceCents(player.getUniqueId());
            messages.send(sender, "balance-self", Map.of(
                    "balance", economyManager.formatCents(cents)
            ));
            return true;
        }

        if (args.length == 1) {
            if (!sender.hasPermission("simpleeconomy.balance.others")) {
                messages.send(sender, "no-permission");
                return true;
            }
            Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(args[0]);
            if (resolved.isEmpty()) {
                messages.send(sender, "player-not-found", Map.of("player", args[0]));
                return true;
            }
            ResolvedPlayer target = resolved.get();
            long cents = economyManager.getBalanceCents(target.uuid());
            messages.send(sender, "balance-other", Map.of(
                    "player", target.name(),
                    "balance", economyManager.formatCents(cents)
            ));
            return true;
        }

        messages.send(sender, "usage-balance");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1 || !sender.hasPermission("simpleeconomy.balance")
                || !sender.hasPermission("simpleeconomy.balance.others")) {
            return Collections.emptyList();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        Set<String> names = new LinkedHashSet<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            names.add(online.getName());
        }
        names.addAll(economyManager.getKnownPlayerNames());
        return names.stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }
}
