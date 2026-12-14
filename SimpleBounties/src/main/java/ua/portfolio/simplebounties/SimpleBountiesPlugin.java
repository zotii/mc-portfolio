package ua.portfolio.simplebounties;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import ua.portfolio.simplebounties.command.BountyCommand;
import ua.portfolio.simplebounties.hook.BountyPlaceholderExpansion;
import ua.portfolio.simplebounties.listener.BountyListener;
import ua.portfolio.simplebounties.service.BountyService;
import ua.portfolio.simplebounties.service.VaultBridge;
import ua.portfolio.simplebounties.storage.SqliteBountyStorage;
import ua.portfolio.simplebounties.util.MessageUtil;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

/**
 * SimpleBounties main plugin entrypoint.
 */
public class SimpleBountiesPlugin extends JavaPlugin {

    private SqliteBountyStorage storage;
    private MessageUtil messages;
    private VaultBridge vault;
    private BountyService bountyService;
    private BukkitTask sweeperTask;
    private BountyPlaceholderExpansion placeholderExpansion;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.messages = new MessageUtil(this);
        this.vault = new VaultBridge();
        this.storage = new SqliteBountyStorage(new File(getDataFolder(), "bounties.db"), getLogger());

        try {
            storage.init();
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Failed to initialize SimpleBounties SQLite storage; disabling plugin.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.bountyService = new BountyService(this, storage, vault, messages);

        PluginCommand cmd = getCommand("bounty");
        if (cmd != null) {
            BountyCommand executor = new BountyCommand(this, bountyService, messages);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(new BountyListener(bountyService), this);
        this.sweeperTask = getServer().getScheduler().runTaskTimer(this, bountyService::sweepExpired, 1200L, 1200L);

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            try {
                this.placeholderExpansion = new BountyPlaceholderExpansion(this);
                this.placeholderExpansion.register();
            } catch (Throwable ex) {
                getLogger().log(Level.WARNING, "Failed to register PlaceholderAPI expansion", ex);
            }
        }

        getLogger().info("SimpleBounties enabled (active bounties=" + storage.getActiveCount(System.currentTimeMillis()) + ")");
    }

    @Override
    public void onDisable() {
        if (sweeperTask != null) {
            sweeperTask.cancel();
            sweeperTask = null;
        }
        if (placeholderExpansion != null) {
            try {
                placeholderExpansion.unregister();
            } catch (Throwable ignored) {
            }
            placeholderExpansion = null;
        }
        if (storage != null) {
            storage.shutdown();
        }
    }

    public void reloadPluginConfig() {
        reloadConfig();
        if (messages != null) {
            messages.reload();
        }
        if (bountyService != null) {
            bountyService.reloadConfig();
        }
    }

    public SqliteBountyStorage getStorage() {
        return storage;
    }

    public BountyService getBountyService() {
        return bountyService;
    }
}
