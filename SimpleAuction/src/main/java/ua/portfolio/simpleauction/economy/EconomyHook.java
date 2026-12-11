package ua.portfolio.simpleauction.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

@SuppressWarnings("deprecation")
public class EconomyHook {

    private volatile Economy economy;

    public EconomyHook() {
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

    public boolean has(OfflinePlayer player, double amount) {
        if (amount <= 0.0) {
            return true;
        }
        return isReady() && economy.has(player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        if (amount <= 0.0) {
            return true;
        }
        if (!isReady()) {
            return false;
        }
        EconomyResponse resp = economy.withdrawPlayer(player, amount);
        return resp != null && resp.transactionSuccess();
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        if (amount <= 0.0) {
            return true;
        }
        if (!isReady()) {
            return false;
        }
        EconomyResponse resp = economy.depositPlayer(player, amount);
        return resp != null && resp.transactionSuccess();
    }
}
