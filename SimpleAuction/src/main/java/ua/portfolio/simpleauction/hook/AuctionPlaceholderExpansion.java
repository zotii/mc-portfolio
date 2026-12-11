package ua.portfolio.simpleauction.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import ua.portfolio.simpleauction.SimpleAuctionPlugin;

import java.util.Locale;

/**
 * Optional PlaceholderAPI integration for SimpleAuction.
 * Supported placeholders:
 * - %simpleauction_active%
 * - %simpleauction_my_listings%
 * - %simpleauction_claim_bin%
 */
public class AuctionPlaceholderExpansion extends PlaceholderExpansion {

    private final SimpleAuctionPlugin plugin;

    public AuctionPlaceholderExpansion(SimpleAuctionPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "simpleauction";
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
            case "active" -> String.valueOf(plugin.getStorage().countAllActiveListings(now));
            case "my_listings" -> player != null
                    ? String.valueOf(plugin.getStorage().countActiveListingsForSeller(player.getUniqueId(), now))
                    : "0";
            case "claim_bin" -> player != null
                    ? String.valueOf(plugin.getStorage().countClaimBinForOwner(player.getUniqueId()))
                    : "0";
            default -> null;
        };
    }
}
