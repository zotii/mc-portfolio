package ua.portfolio.simpleeconomy.vault;

import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import ua.portfolio.simpleeconomy.service.EconomyManager;
import ua.portfolio.simpleeconomy.service.EconomyManager.BalanceMutationResult;
import ua.portfolio.simpleeconomy.service.EconomyManager.OperationStatus;
import ua.portfolio.simpleeconomy.service.EconomyManager.ParsedAmount;
import ua.portfolio.simpleeconomy.service.ResolvedPlayer;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Vault Economy implementation backed by SimpleEconomy's EconomyManager.
 * Overrides both OfflinePlayer and String methods directly so UUID-based calls never rely on getName().
 */
public final class VaultEconomyProvider extends AbstractEconomy {

    private static final String BANK_NOT_SUPPORTED = "SimpleEconomy does not support bank accounts.";

    private final Plugin plugin;
    private final EconomyManager economyManager;

    public VaultEconomyProvider(Plugin plugin, EconomyManager economyManager) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.economyManager = Objects.requireNonNull(economyManager, "economyManager");
    }

    @Override
    public boolean isEnabled() {
        return plugin.isEnabled();
    }

    @Override
    public String getName() {
        return "SimpleEconomy";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return 2;
    }

    @Override
    public String format(double amount) {
        return economyManager.formatAmount(amount);
    }

    @Override
    public String currencyNamePlural() {
        return economyManager.getCurrencyPlural();
    }

    @Override
    public String currencyNameSingular() {
        return economyManager.getCurrencySingular();
    }

    @Override
    public boolean hasAccount(String playerName) {
        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(playerName);
        return resolved.isPresent() && economyManager.hasAccount(resolved.get().uuid());
    }

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        return player != null && economyManager.hasAccount(player.getUniqueId());
    }

    @Override
    public boolean hasAccount(String playerName, String worldName) {
        return hasAccount(playerName);
    }

    @Override
    public boolean hasAccount(OfflinePlayer player, String worldName) {
        return hasAccount(player);
    }

    @Override
    public double getBalance(String playerName) {
        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(playerName);
        return resolved.map(player -> EconomyManager.centsToDouble(economyManager.getBalanceCents(player.uuid())))
                .orElse(0.0d);
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        if (player == null) {
            return 0.0d;
        }
        return EconomyManager.centsToDouble(economyManager.getBalanceCents(player.getUniqueId()));
    }

    @Override
    public double getBalance(String playerName, String worldName) {
        return getBalance(playerName);
    }

    @Override
    public double getBalance(OfflinePlayer player, String worldName) {
        return getBalance(player);
    }

    @Override
    public boolean has(String playerName, double amount) {
        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(playerName);
        if (resolved.isEmpty()) {
            return false;
        }
        ParsedAmount parsed = economyManager.parseVaultNonNegativeAmount(amount);
        return parsed.isSuccess() && economyManager.has(resolved.get().uuid(), parsed.cents());
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        if (player == null) {
            return false;
        }
        ParsedAmount parsed = economyManager.parseVaultNonNegativeAmount(amount);
        return parsed.isSuccess() && economyManager.has(player.getUniqueId(), parsed.cents());
    }

    @Override
    public boolean has(String playerName, String worldName, double amount) {
        return has(playerName, amount);
    }

    @Override
    public boolean has(OfflinePlayer player, String worldName, double amount) {
        return has(player, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String playerName, double amount) {
        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(playerName);
        if (resolved.isEmpty()) {
            return new EconomyResponse(0.0d, 0.0d, ResponseType.FAILURE, "Player not found");
        }
        return withdrawByUuid(resolved.get().uuid(), resolved.get().name(), amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        if (player == null) {
            return new EconomyResponse(0.0d, 0.0d, ResponseType.FAILURE, "Player cannot be null");
        }
        return withdrawByUuid(player.getUniqueId(), player.getName(), amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, double amount) {
        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(playerName);
        if (resolved.isEmpty()) {
            return new EconomyResponse(0.0d, 0.0d, ResponseType.FAILURE, "Player not found");
        }
        return depositByUuid(resolved.get().uuid(), resolved.get().name(), amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        if (player == null) {
            return new EconomyResponse(0.0d, 0.0d, ResponseType.FAILURE, "Player cannot be null");
        }
        return depositByUuid(player.getUniqueId(), player.getName(), amount);
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    @Override
    public boolean createPlayerAccount(String playerName) {
        Optional<ResolvedPlayer> resolved = economyManager.resolvePlayer(playerName);
        return resolved.isPresent() && economyManager.createPlayerAccount(resolved.get().uuid(), resolved.get().name());
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player) {
        if (player == null) {
            return false;
        }
        return economyManager.createPlayerAccount(player.getUniqueId(), player.getName());
    }

    @Override
    public boolean createPlayerAccount(String playerName, String worldName) {
        return createPlayerAccount(playerName);
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player, String worldName) {
        return createPlayerAccount(player);
    }

    @Override
    public EconomyResponse createBank(String name, String player) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse createBank(String name, OfflinePlayer player) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse isBankOwner(String name, String playerName) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse isBankMember(String name, String playerName) {
        return bankNotImplemented();
    }

    @Override
    public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        return bankNotImplemented();
    }

    @Override
    public List<String> getBanks() {
        return Collections.emptyList();
    }

    private EconomyResponse withdrawByUuid(UUID uuid, String nameHint, double amount) {
        double currentBalance = EconomyManager.centsToDouble(economyManager.getBalanceCents(uuid));
        ParsedAmount parsed = economyManager.parseVaultPositiveAmount(amount);
        if (!parsed.isSuccess()) {
            String message = parsed.status() == OperationStatus.MAX_BALANCE_EXCEEDED
                    ? "Amount exceeds maximum allowed balance"
                    : "Amount must be positive";
            return new EconomyResponse(0.0d, currentBalance, ResponseType.FAILURE, message);
        }
        BalanceMutationResult result = economyManager.withdraw(uuid, nameHint, parsed.cents());
        if (!result.isSuccess()) {
            String error = switch (result.status()) {
                case INSUFFICIENT_FUNDS -> "Insufficient funds";
                case SHUTTING_DOWN -> "Economy service is shutting down";
                default -> "Withdraw failed";
            };
            return new EconomyResponse(0.0d, EconomyManager.centsToDouble(result.balanceCents()), ResponseType.FAILURE, error);
        }
        return new EconomyResponse(
                EconomyManager.centsToDouble(result.amountCents()),
                EconomyManager.centsToDouble(result.balanceCents()),
                ResponseType.SUCCESS,
                null
        );
    }

    private EconomyResponse depositByUuid(UUID uuid, String nameHint, double amount) {
        double currentBalance = EconomyManager.centsToDouble(economyManager.getBalanceCents(uuid));
        ParsedAmount parsed = economyManager.parseVaultPositiveAmount(amount);
        if (!parsed.isSuccess()) {
            String message = parsed.status() == OperationStatus.MAX_BALANCE_EXCEEDED
                    ? "Amount exceeds maximum allowed balance"
                    : "Amount must be positive";
            return new EconomyResponse(0.0d, currentBalance, ResponseType.FAILURE, message);
        }
        BalanceMutationResult result = economyManager.deposit(uuid, nameHint, parsed.cents());
        if (!result.isSuccess()) {
            String error = switch (result.status()) {
                case MAX_BALANCE_EXCEEDED -> "Exceeds maximum balance";
                case SHUTTING_DOWN -> "Economy service is shutting down";
                default -> "Deposit failed";
            };
            return new EconomyResponse(0.0d, EconomyManager.centsToDouble(result.balanceCents()), ResponseType.FAILURE, error);
        }
        return new EconomyResponse(
                EconomyManager.centsToDouble(result.amountCents()),
                EconomyManager.centsToDouble(result.balanceCents()),
                ResponseType.SUCCESS,
                null
        );
    }

    private static EconomyResponse bankNotImplemented() {
        return new EconomyResponse(0.0d, 0.0d, ResponseType.NOT_IMPLEMENTED, BANK_NOT_SUPPORTED);
    }
}
