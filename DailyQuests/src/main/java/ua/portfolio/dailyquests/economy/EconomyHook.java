package ua.portfolio.dailyquests.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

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

    public boolean deposit(OfflinePlayer player, double amount) {
        if (amount <= 0.0 || !Double.isFinite(amount)) {
            return false;
        }
        if (economy == null && !refresh()) {
            plugin.getLogger().warning("Vault economy provider unavailable; skipped quest cash reward of " + amount);
            return false;
        }
        EconomyResponse resp = economy.depositPlayer(player, amount);
        return resp != null && resp.transactionSuccess();
    }
}
