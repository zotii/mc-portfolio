package ua.portfolio.simplecrates;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.simplecrates.command.CrateCommand;
import ua.portfolio.simplecrates.command.DailyCommand;
import ua.portfolio.simplecrates.config.CrateConfig;
import ua.portfolio.simplecrates.economy.EconomyHook;
import ua.portfolio.simplecrates.listener.CrateListener;
import ua.portfolio.simplecrates.service.CrateService;
import ua.portfolio.simplecrates.storage.SqliteCrateStorage;
import ua.portfolio.simplecrates.util.MessageUtil;

import java.io.File;
import java.sql.SQLException;

/**
 * Main entry point for SimpleCrates.
 */
public class SimpleCratesPlugin extends JavaPlugin {

    private MessageUtil messageUtil;
    private CrateConfig crateConfig;
    private SqliteCrateStorage storage;
    private EconomyHook economyHook;
    private CrateService crateService;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.messageUtil = new MessageUtil(this);
        this.crateConfig = new CrateConfig(this);
        this.crateConfig.reload();

        this.storage = new SqliteCrateStorage(new File(getDataFolder(), "crates.db"), getLogger());
        try {
            this.storage.init();
        } catch (SQLException ex) {
            getLogger().severe("Failed to initialize crates.db: " + ex.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        this.economyHook = new EconomyHook(this);
        this.crateService = new CrateService(this, crateConfig, storage, economyHook, messageUtil);

        CrateCommand crateCmd = new CrateCommand(this, crateConfig, storage, crateService, messageUtil);
        PluginCommand cmd = getCommand("crate");
        if (cmd != null) {
            cmd.setExecutor(crateCmd);
            cmd.setTabCompleter(crateCmd);
        }
        PluginCommand dailyCmd = getCommand("daily");
        if (dailyCmd != null) {
            dailyCmd.setExecutor(new DailyCommand(crateService, messageUtil));
        }

        Bukkit.getPluginManager().registerEvents(
                new CrateListener(crateConfig, crateService, economyHook, messageUtil), this);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ua.portfolio.simplecrates.hook.CratePlaceholderExpansion(this).register();
            getLogger().info("Registered PlaceholderAPI expansion (%simplecrates_*%).");
        }
    }

    @Override
    public void onDisable() {
        if (crateService != null) {
            crateService.finishAllActiveSpinsOnDisable();
        }
        if (crateConfig != null) {
            crateConfig.saveLocations();
        }
        if (storage != null) {
            storage.shutdown();
        }
    }

    public void reloadAll() {
        messageUtil.reload();
        crateConfig.reload();
        economyHook.refresh();
    }

    public CrateConfig getCrateConfig() { return crateConfig; }
    public SqliteCrateStorage getStorage() { return storage; }
    public CrateService getCrateService() { return crateService; }
}
