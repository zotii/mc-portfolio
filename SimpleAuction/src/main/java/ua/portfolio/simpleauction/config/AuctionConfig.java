package ua.portfolio.simpleauction.config;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Loads auction limits, taxes, material blacklist, and GUI titles from config.yml.
 */
public class AuctionConfig {

    private final JavaPlugin plugin;

    private long minPriceCents = 100L;
    private long maxPriceCents = 1_000_000_000L;
    private long listingDurationMs = 48L * 3600_000L;
    private double listingTaxPercent = 2.0;
    private double salesTaxPercent = 5.0;
    private int defaultMaxListings = 5;
    private int expiryCheckSeconds = 60;
    private String currencySymbol = "$";
    private final Set<Material> blacklistedMaterials = new HashSet<>();

    private String marketTitle = "&6&lAuction House &8(Page {page}/{pages})";
    private String confirmTitle = "&8Confirm Purchase";
    private String myListingsTitle = "&e&lYour Active Listings";
    private String claimBinTitle = "&b&lExpired & Unclaimed Items";

    public AuctionConfig(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();

        double minP = Math.max(0.01, cfg.getDouble("auction.min-price", 1.0));
        double maxP = Math.max(minP, cfg.getDouble("auction.max-price", 10_000_000.0));
        this.minPriceCents = Math.round(minP * 100.0);
        this.maxPriceCents = Math.round(maxP * 100.0);

        int hours = Math.max(1, cfg.getInt("auction.listing-duration-hours", 48));
        this.listingDurationMs = hours * 3600_000L;
        this.listingTaxPercent = Math.max(0.0, Math.min(50.0, cfg.getDouble("auction.listing-tax-percent", 2.0)));
        this.salesTaxPercent = Math.max(0.0, Math.min(50.0, cfg.getDouble("auction.sales-tax-percent", 5.0)));
        this.defaultMaxListings = Math.max(1, cfg.getInt("auction.default-max-listings", 5));
        this.expiryCheckSeconds = Math.max(10, cfg.getInt("auction.expiry-check-seconds", 60));
        this.currencySymbol = cfg.getString("auction.currency-symbol", "$");

        blacklistedMaterials.clear();
        for (String name : cfg.getStringList("auction.blacklisted-materials")) {
            Material m = Material.matchMaterial(name.trim());
            if (m != null) {
                blacklistedMaterials.add(m);
            }
        }

        this.marketTitle = cfg.getString("gui.market-title", "&6&lAuction House &8(Page {page}/{pages})");
        this.confirmTitle = cfg.getString("gui.confirm-title", "&8Confirm Purchase");
        this.myListingsTitle = cfg.getString("gui.my-listings-title", "&e&lYour Active Listings");
        this.claimBinTitle = cfg.getString("gui.claim-bin-title", "&b&lExpired & Unclaimed Items");
    }

    /**
     * Resolves per-rank listing limit from permissions of form 'simpleauction.limit.<N>'.
     */
    public int resolveMaxListings(Player player) {
        int best = defaultMaxListings;
        for (PermissionAttachmentInfo perm : player.getEffectivePermissions()) {
            if (!perm.getValue()) {
                continue;
            }
            String name = perm.getPermission().toLowerCase(Locale.ROOT);
            if (name.startsWith("simpleauction.limit.")) {
                try {
                    int val = Integer.parseInt(name.substring("simpleauction.limit.".length()));
                    if (val > best) {
                        best = val;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return best;
    }

    public String formatCents(long cents) {
        return currencySymbol + String.format(Locale.US, "%.2f", cents / 100.0);
    }

    public boolean isBlacklisted(Material mat) { return blacklistedMaterials.contains(mat); }
    public long getMinPriceCents() { return minPriceCents; }
    public long getMaxPriceCents() { return maxPriceCents; }
    public long getListingDurationMs() { return listingDurationMs; }
    public double getListingTaxPercent() { return listingTaxPercent; }
    public double getSalesTaxPercent() { return salesTaxPercent; }
    public int getDefaultMaxListings() { return defaultMaxListings; }
    public int getExpiryCheckSeconds() { return expiryCheckSeconds; }
    public String getMarketTitle() { return marketTitle; }
    public String getConfirmTitle() { return confirmTitle; }
    public String getMyListingsTitle() { return myListingsTitle; }
    public String getClaimBinTitle() { return claimBinTitle; }
}
