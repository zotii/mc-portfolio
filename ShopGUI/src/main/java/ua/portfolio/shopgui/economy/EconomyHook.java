package ua.portfolio.shopgui.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Locale;
import java.util.Objects;
import java.util.logging.Logger;

@SuppressWarnings("deprecation") // VaultUnlocked 2.20 marks legacy Vault 1.7 Economy API deprecated; required by PROJECT.md contract
public final class EconomyHook {

    private final Logger logger;
    private volatile Economy economy;

    public EconomyHook(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public boolean refresh() {
        RegisteredServiceProvider<Economy> registration = Bukkit.getServicesManager().getRegistration(Economy.class);
        this.economy = registration != null ? registration.getProvider() : null;
        return isAvailable();
    }

    public boolean ensureHooked() {
        if (isAvailable()) {
            return true;
        }
        return refresh();
    }

    public void onServiceRegister(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == Economy.class) {
            if (refresh()) {
                logger.info("Hooked Vault Economy provider: " + economy.getName());
            }
        }
    }

    public void onServiceUnregister(ServiceUnregisterEvent event) {
        if (event.getProvider().getService() == Economy.class) {
            refresh();
            if (!isAvailable()) {
                logger.warning("Vault Economy provider unregistered; waiting for a replacement provider.");
            }
        }
    }

    public boolean isAvailable() {
        Economy current = this.economy;
        return current != null && current.isEnabled();
    }

    public double getBalance(OfflinePlayer player) {
        Economy current = this.economy;
        if (current == null || !current.isEnabled()) {
            return 0.0;
        }
        return current.getBalance(player);
    }

    public boolean has(OfflinePlayer player, double amount) {
        Economy current = this.economy;
        if (current == null || !current.isEnabled() || !Double.isFinite(amount) || amount <= 0.0) {
            return false;
        }
        return current.has(player, amount);
    }

    public EconomyResponse withdraw(OfflinePlayer player, double amount) {
        Economy current = this.economy;
        if (current == null || !current.isEnabled()) {
            return new EconomyResponse(0.0, 0.0, EconomyResponse.ResponseType.FAILURE, "Economy provider unavailable");
        }
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return new EconomyResponse(0.0, current.getBalance(player), EconomyResponse.ResponseType.FAILURE, "Invalid withdrawal amount");
        }
        return current.withdrawPlayer(player, amount);
    }

    public EconomyResponse deposit(OfflinePlayer player, double amount) {
        Economy current = this.economy;
        if (current == null || !current.isEnabled()) {
            return new EconomyResponse(0.0, 0.0, EconomyResponse.ResponseType.FAILURE, "Economy provider unavailable");
        }
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return new EconomyResponse(0.0, current.getBalance(player), EconomyResponse.ResponseType.FAILURE, "Invalid deposit amount");
        }
        return current.depositPlayer(player, amount);
    }

    public String format(double amount) {
        Economy current = this.economy;
        if (current != null && current.isEnabled()) {
            String formatted = current.format(amount);
            if (formatted != null && !formatted.isBlank()) {
                return formatted;
            }
        }
        return String.format(Locale.US, "$%.2f", amount);
    }
}
