package ua.portfolio.simpleeconomy.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.simpleeconomy.service.EconomyManager;
import ua.portfolio.simpleeconomy.service.EconomyManager.OperationStatus;
import ua.portfolio.simpleeconomy.service.EconomyManager.ParsedAmount;
import ua.portfolio.simpleeconomy.service.EconomyManager.TransferResult;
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
 * Handles /pay <player> <amount>.
 */
public final class PayCommand implements TabExecutor {

    private static final List<String> AMOUNT_SUGGESTIONS = List.of("10", "50", "100", "1000");

    private final EconomyManager economyManager;
    private final MessageUtil messages;

    public PayCommand(EconomyManager economyManager, MessageUtil messages) {
        this.economyManager = Objects.requireNonNull(economyManager, "economyManager");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("simpleeconomy.pay")) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (args.length != 2) {
            messages.send(sender, "usage-pay");
            return true;
        }

        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(args[0]);
        if (resolved.isEmpty()) {
            messages.send(sender, "player-not-found", Map.of("player", args[0]));
            return true;
        }
        ResolvedPlayer target = resolved.get();
        if (target.uuid().equals(player.getUniqueId())) {
            messages.send(sender, "cannot-pay-self");
            return true;
        }

        ParsedAmount parsed = economyManager.parseCommandAmount(args[1], false);
        if (!parsed.isSuccess()) {
            if (parsed.status() == OperationStatus.MAX_BALANCE_EXCEEDED) {
                messages.send(sender, "max-balance-exceeded", Map.of(
                        "balance", economyManager.formatCents(economyManager.getMaxBalanceCents())
                ));
            } else {
                messages.send(sender, "invalid-amount", Map.of("amount", args[1]));
            }
            return true;
        }

        TransferResult result = economyManager.transfer(
                player.getUniqueId(),
                player.getName(),
                target.uuid(),
                target.name(),
                parsed.cents()
        );

        switch (result.status()) {
            case SUCCESS -> {
                String formattedAmount = economyManager.formatCents(result.amountCents());
                messages.send(player, "pay-sent", Map.of(
                        "amount", formattedAmount,
                        "target", result.targetName(),
                        "balance", economyManager.formatCents(result.senderBalanceCents())
                ));
                Player targetOnline = Bukkit.getPlayer(target.uuid());
                if (targetOnline != null) {
                    messages.send(targetOnline, "pay-received", Map.of(
                            "amount", formattedAmount,
                            "sender", result.senderName(),
                            "balance", economyManager.formatCents(result.targetBalanceCents())
                    ));
                }
            }
            case INSUFFICIENT_FUNDS -> messages.send(player, "insufficient-funds", Map.of(
                    "balance", economyManager.formatCents(result.senderBalanceCents())
            ));
            case MAX_BALANCE_EXCEEDED -> messages.send(player, "max-balance-exceeded", Map.of(
                    "balance", economyManager.formatCents(economyManager.getMaxBalanceCents())
            ));
            case CANNOT_PAY_SELF -> messages.send(player, "cannot-pay-self");
            default -> messages.send(player, "invalid-amount", Map.of("amount", args[1]));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("simpleeconomy.pay")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            String selfName = sender instanceof Player p ? p.getName() : null;
            Set<String> names = new LinkedHashSet<>();
            for (Player online : Bukkit.getOnlinePlayers()) {
                names.add(online.getName());
            }
            names.addAll(economyManager.getKnownPlayerNames());
            return names.stream()
                    .filter(name -> selfName == null || !name.equalsIgnoreCase(selfName))
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        }
        if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return AMOUNT_SUGGESTIONS.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }
        return Collections.emptyList();
    }
}
