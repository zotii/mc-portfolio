package ua.portfolio.simplebounties.service;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Safe Vault / VaultUnlocked wrapper using exact integer cents converted cleanly to doubles.
 */
public final class VaultBridge {

    public boolean isReady() {
        return getEconomy() != null;
    }

    public boolean has(OfflinePlayer player, long cents) {
        if (cents <= 0) {
            return true;
        }
        Economy econ = getEconomy();
        if (econ == null) {
            return false;
        }
        return econ.has(player, cents / 100.0d);
    }

    public boolean withdraw(OfflinePlayer player, long cents) {
        if (cents <= 0) {
            return true;
        }
        Economy econ = getEconomy();
        if (econ == null) {
            return false;
        }
        EconomyResponse resp = econ.withdrawPlayer(player, cents / 100.0d);
        return resp != null && resp.transactionSuccess();
    }

    public boolean deposit(OfflinePlayer player, long cents) {
        if (cents <= 0) {
            return true;
        }
        Economy econ = getEconomy();
        if (econ == null) {
            return false;
        }
        EconomyResponse resp = econ.depositPlayer(player, cents / 100.0d);
        return resp != null && resp.transactionSuccess();
    }

    private Economy getEconomy() {
        RegisteredServiceProvider<Economy> provider = Bukkit.getServicesManager().getRegistration(Economy.class);
        return provider == null ? null : provider.getProvider();
    }
}
