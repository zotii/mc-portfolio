package ua.portfolio.simpleeconomy.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.simpleeconomy.service.EconomyManager;
import ua.portfolio.simpleeconomy.service.EconomyManager.BalanceMutationResult;
import ua.portfolio.simpleeconomy.service.EconomyManager.OperationStatus;
import ua.portfolio.simpleeconomy.service.EconomyManager.ParsedAmount;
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
 * Handles /eco <give|take|set> <player> <amount>.
 */
public final class EcoCommand implements TabExecutor {

    private static final List<String> SUBCOMMANDS = List.of("give", "take", "set");
    private static final List<String> AMOUNT_SUGGESTIONS = List.of("10", "100", "1000");

    private final EconomyManager economyManager;
    private final MessageUtil messages;

    public EcoCommand(EconomyManager economyManager, MessageUtil messages) {
        this.economyManager = Objects.requireNonNull(economyManager, "economyManager");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("simpleeconomy.eco")) {
            messages.send(sender, "no-permission");
            return true;
        }
        if (args.length != 3) {
            messages.send(sender, "usage-eco");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!sub.equals("give") && !sub.equals("take") && !sub.equals("set")) {
            messages.send(sender, "usage-eco");
            return true;
        }

        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(args[1]);
        if (resolved.isEmpty()) {
            messages.send(sender, "player-not-found", Map.of("player", args[1]));
            return true;
        }
        ResolvedPlayer target = resolved.get();

        boolean allowZero = sub.equals("set");
        ParsedAmount parsed = economyManager.parseCommandAmount(args[2], allowZero);
        if (!parsed.isSuccess()) {
            if (parsed.status() == OperationStatus.MAX_BALANCE_EXCEEDED) {
                messages.send(sender, "max-balance-exceeded", Map.of(
                        "balance", economyManager.formatCents(economyManager.getMaxBalanceCents())
                ));
            } else {
                messages.send(sender, allowZero ? "invalid-set-amount" : "invalid-amount", Map.of("amount", args[2]));
            }
            return true;
        }

        long amountCents = parsed.cents();
        switch (sub) {
            case "give" -> {
                BalanceMutationResult result = economyManager.deposit(target.uuid(), target.name(), amountCents);
                if (result.isSuccess()) {
                    messages.send(sender, "eco-give", Map.of(
                            "amount", economyManager.formatCents(result.amountCents()),
                            "player", result.playerName(),
                            "balance", economyManager.formatCents(result.balanceCents())
                    ));
                } else if (result.status() == OperationStatus.MAX_BALANCE_EXCEEDED) {
                    messages.send(sender, "max-balance-exceeded", Map.of(
                            "balance", economyManager.formatCents(economyManager.getMaxBalanceCents())
                    ));
                } else {
                    messages.send(sender, "invalid-amount", Map.of("amount", args[2]));
                }
            }
            case "take" -> {
                BalanceMutationResult result = economyManager.withdraw(target.uuid(), target.name(), amountCents);
                if (result.isSuccess()) {
                    messages.send(sender, "eco-take", Map.of(
                            "amount", economyManager.formatCents(result.amountCents()),
                            "player", result.playerName(),
                            "balance", economyManager.formatCents(result.balanceCents())
                    ));
                } else if (result.status() == OperationStatus.INSUFFICIENT_FUNDS) {
                    messages.send(sender, "target-insufficient-funds", Map.of(
                            "player", result.playerName(),
                            "balance", economyManager.formatCents(result.balanceCents())
                    ));
                } else {
                    messages.send(sender, "invalid-amount", Map.of("amount", args[2]));
                }
            }
            case "set" -> {
                BalanceMutationResult result = economyManager.setBalance(target.uuid(), target.name(), amountCents);
                if (result.isSuccess()) {
                    messages.send(sender, "eco-set", Map.of(
                            "player", result.playerName(),
                            "balance", economyManager.formatCents(result.balanceCents())
                    ));
                } else if (result.status() == OperationStatus.MAX_BALANCE_EXCEEDED) {
                    messages.send(sender, "max-balance-exceeded", Map.of(
                            "balance", economyManager.formatCents(economyManager.getMaxBalanceCents())
                    ));
                } else {
                    messages.send(sender, "invalid-set-amount", Map.of("amount", args[2]));
                }
            }
            default -> messages.send(sender, "usage-eco");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("simpleeconomy.eco")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }
        if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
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
        if (args.length == 3) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return AMOUNT_SUGGESTIONS.stream()
                    .filter(s -> s.startsWith(prefix))
                    .toList();
        }
        return Collections.emptyList();
    }
}
