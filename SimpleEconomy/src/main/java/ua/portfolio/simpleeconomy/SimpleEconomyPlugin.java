package ua.portfolio.simpleeconomy;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.simpleeconomy.command.BalanceCommand;
import ua.portfolio.simpleeconomy.command.EcoCommand;
import ua.portfolio.simpleeconomy.command.PayCommand;
import ua.portfolio.simpleeconomy.listener.PlayerJoinListener;
import ua.portfolio.simpleeconomy.service.BukkitPlayerLookup;
import ua.portfolio.simpleeconomy.service.EconomyManager;
import ua.portfolio.simpleeconomy.storage.AccountSnapshot;
import ua.portfolio.simpleeconomy.storage.SqliteEconomyStorage;
import ua.portfolio.simpleeconomy.util.MessageUtil;
import ua.portfolio.simpleeconomy.vault.VaultHook;

import java.io.File;
import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;

/**
 * Main entry point for the SimpleEconomy Paper plugin.
 */
public class SimpleEconomyPlugin extends JavaPlugin {

    private SqliteEconomyStorage storage;
    private EconomyManager economyManager;
    private MessageUtil messageUtil;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.messageUtil = new MessageUtil(this);

        File dbFile = new File(getDataFolder(), "economy.db");
        this.storage = new SqliteEconomyStorage(dbFile, getLogger());

        List<AccountSnapshot> initialAccounts;
        try {
            initialAccounts = storage.initAndLoadAll();
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Failed to initialize SQLite economy storage; disabling SimpleEconomy.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.economyManager = new EconomyManager(
                storage,
                new BukkitPlayerLookup(),
                getConfig().getDouble("starting-balance", EconomyManager.DEFAULT_STARTING_BALANCE),
                getConfig().getDouble("max-balance", EconomyManager.DEFAULT_MAX_BALANCE),
                getConfig().getString("currency-symbol", "$"),
                getConfig().getString("currency-singular", "Dollar"),
                getConfig().getString("currency-plural", "Dollars"),
                getConfig().getBoolean("allow-offline-players", true)
        );
        this.economyManager.loadInitialAccounts(initialAccounts);

        getServer().getPluginManager().registerEvents(new PlayerJoinListener(economyManager), this);

        registerCommand("balance", new BalanceCommand(economyManager, messageUtil));
        registerCommand("baltop", new ua.portfolio.simpleeconomy.command.BaltopCommand(economyManager, messageUtil));
        registerCommand("pay", new PayCommand(economyManager, messageUtil));
        registerCommand("eco", new EcoCommand(economyManager, messageUtil));

        registerVaultIfAvailable();
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ua.portfolio.simpleeconomy.hook.EconomyPlaceholderExpansion(this).register();
            getLogger().info("Registered PlaceholderAPI expansion (%simpleeconomy_*%).");
        }

        getLogger().info("SimpleEconomy enabled with " + initialAccounts.size() + " loaded account(s).");
    }

    @Override
    public void onDisable() {
        Bukkit.getServicesManager().unregisterAll(this);
        if (economyManager != null) {
            economyManager.stopAcceptingOperations();
        }
        if (storage != null) {
            storage.shutdown();
        }
    }

    public EconomyManager getEconomyManager() {
        return economyManager;
    }

    public SqliteEconomyStorage getStorage() {
        return storage;
    }

    public MessageUtil getMessageUtil() {
        return messageUtil;
    }

    private void registerCommand(String name, TabExecutor executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().warning("Command '" + name + "' is missing from plugin.yml");
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    private void registerVaultIfAvailable() {
        try {
            Class.forName("net.milkbowl.vault.economy.Economy");
            VaultHook.register(this, economyManager);
            getLogger().info("Registered SimpleEconomy as Vault Economy provider (ServicePriority.Highest).");
        } catch (ClassNotFoundException | NoClassDefFoundError ignored) {
            getLogger().info("Vault API not present; running without Vault integration.");
        }
    }
}
