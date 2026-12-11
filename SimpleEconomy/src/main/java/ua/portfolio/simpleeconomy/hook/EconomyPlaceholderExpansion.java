package ua.portfolio.simpleeconomy.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import ua.portfolio.simpleeconomy.SimpleEconomyPlugin;

import java.util.Locale;

/**
 * Optional PlaceholderAPI integration for SimpleEconomy.
 * Supported placeholders:
 * - %simpleeconomy_balance%
 * - %simpleeconomy_balance_formatted%
 * - %simpleeconomy_balance_raw%
 */
public final class EconomyPlaceholderExpansion extends PlaceholderExpansion {

    private final SimpleEconomyPlugin plugin;

    public EconomyPlaceholderExpansion(SimpleEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "simpleeconomy";
    }

    @Override
    public String getAuthor() {
        return "BeastsT";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (player == null || params == null) {
            return "";
        }
        long cents = plugin.getEconomyManager().getBalanceCents(player.getUniqueId());
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "balance", "balance_formatted" -> plugin.getEconomyManager().formatCents(cents);
            case "balance_raw" -> String.format(Locale.US, "%.2f", cents / 100.0d);
            default -> null;
        };
    }
}
