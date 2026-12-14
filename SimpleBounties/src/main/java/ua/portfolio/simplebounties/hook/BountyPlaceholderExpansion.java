package ua.portfolio.simplebounties.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import ua.portfolio.simplebounties.SimpleBountiesPlugin;
import ua.portfolio.simplebounties.model.BountyModels.BountyEntry;
import ua.portfolio.simplebounties.model.BountyModels.HunterStats;

import java.util.Locale;

/**
 * Optional PlaceholderAPI integration for SimpleBounties.
 * Supported placeholders:
 * - %simplebounties_bounty%
 * - %simplebounties_bounty_formatted%
 * - %simplebounties_claimed%
 * - %simplebounties_earned%
 * - %simplebounties_active_count%
 */
public final class BountyPlaceholderExpansion extends PlaceholderExpansion {

    private final SimpleBountiesPlugin plugin;

    public BountyPlaceholderExpansion(SimpleBountiesPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "simplebounties";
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
        if (params == null) {
            return "";
        }
        long now = System.currentTimeMillis();
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "active_count" -> String.valueOf(plugin.getStorage().getActiveCount(now));
            case "bounty" -> {
                if (player == null) {
                    yield "0.00";
                }
                BountyEntry entry = plugin.getStorage().getBounty(player.getUniqueId(), now);
                long cents = entry == null ? 0L : entry.totalCents();
                yield plugin.getBountyService().formatPlainAmount(cents);
            }
            case "bounty_formatted" -> {
                if (player == null) {
                    yield plugin.getBountyService().formatMoney(0L);
                }
                BountyEntry entry = plugin.getStorage().getBounty(player.getUniqueId(), now);
                long cents = entry == null ? 0L : entry.totalCents();
                yield plugin.getBountyService().formatMoney(cents);
            }
            case "claimed" -> {
                if (player == null) {
                    yield "0";
                }
                HunterStats stats = plugin.getStorage().getHunterStats(player.getUniqueId());
                yield stats == null ? "0" : String.valueOf(stats.claimedCount());
            }
            case "earned" -> {
                if (player == null) {
                    yield plugin.getBountyService().formatMoney(0L);
                }
                HunterStats stats = plugin.getStorage().getHunterStats(player.getUniqueId());
                long cents = stats == null ? 0L : stats.totalEarnedCents();
                yield plugin.getBountyService().formatMoney(cents);
            }
            default -> null;
        };
    }
}
