package ua.portfolio.simplecrates.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Optional Vault economy bridge used to pay out MONEY crate rewards and daily streak cash.
 */
@SuppressWarnings("deprecation")
public class EconomyHook {

    private final JavaPlugin plugin;
    private volatile Economy economy;

    public EconomyHook(JavaPlugin plugin) {
        this.plugin = plugin;
        refresh();
    }

    public boolean refresh() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            this.economy = null;
            return false;
        }
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        this.economy = rsp != null ? rsp.getProvider() : null;
        return this.economy != null;
    }

    public boolean isReady() {
        return economy != null || refresh();
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        if (amount <= 0.0 || !Double.isFinite(amount)) {
            return false;
        }
        if (!isReady()) {
            plugin.getLogger().warning("Vault economy provider is not available; skipped cash reward of " + amount);
            return false;
        }
        EconomyResponse resp = economy.depositPlayer(player, amount);
        return resp != null && resp.transactionSuccess();
    }
}
