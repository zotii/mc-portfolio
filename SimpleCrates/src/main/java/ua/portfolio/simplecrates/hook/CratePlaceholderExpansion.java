package ua.portfolio.simplecrates.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import ua.portfolio.simplecrates.SimpleCratesPlugin;
import ua.portfolio.simplecrates.storage.SqliteCrateStorage.DailyClaimRecord;

import java.util.Locale;

/**
 * Optional PlaceholderAPI integration for SimpleCrates.
 * Supported placeholders:
 * - %simplecrates_keys_<crateId>%
 * - %simplecrates_daily_streak%
 * - %simplecrates_daily_ready%
 */
public class CratePlaceholderExpansion extends PlaceholderExpansion {

    private final SimpleCratesPlugin plugin;

    public CratePlaceholderExpansion(SimpleCratesPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "simplecrates";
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
        String lower = params.toLowerCase(Locale.ROOT);
        if (lower.startsWith("keys_")) {
            String crateId = lower.substring("keys_".length());
            return String.valueOf(plugin.getStorage().getVirtualKeys(player.getUniqueId(), crateId));
        }
        if (lower.equals("daily_streak")) {
            DailyClaimRecord rec = plugin.getStorage().getDailyClaim(player.getUniqueId());
            return rec != null ? String.valueOf(rec.streakDay()) : "0";
        }
        if (lower.equals("daily_ready")) {
            DailyClaimRecord rec = plugin.getStorage().getDailyClaim(player.getUniqueId());
            if (rec == null) {
                return "true";
            }
            long elapsed = System.currentTimeMillis() - rec.lastClaimMs();
            return elapsed >= plugin.getCrateConfig().getDailyCooldownMs() ? "true" : "false";
        }
        return null;
    }
}
