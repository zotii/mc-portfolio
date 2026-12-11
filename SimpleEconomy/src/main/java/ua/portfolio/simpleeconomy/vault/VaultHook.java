package ua.portfolio.simpleeconomy.vault;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import ua.portfolio.simpleeconomy.service.EconomyManager;

/**
 * Isolated Vault API registration helper so SimpleEconomyPlugin does not require Vault on the classpath.
 */
public final class VaultHook {

    private VaultHook() {
    }

    public static void register(Plugin plugin, EconomyManager economyManager) {
        VaultEconomyProvider provider = new VaultEconomyProvider(plugin, economyManager);
        Bukkit.getServicesManager().register(Economy.class, provider, plugin, ServicePriority.Highest);
    }
}
