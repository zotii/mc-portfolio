package ua.portfolio.simpleauction;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import ua.portfolio.simpleauction.command.AuctionCommand;
import ua.portfolio.simpleauction.config.AuctionConfig;
import ua.portfolio.simpleauction.economy.EconomyHook;
import ua.portfolio.simpleauction.listener.AuctionListener;
import ua.portfolio.simpleauction.service.AuctionService;
import ua.portfolio.simpleauction.storage.SqliteAuctionStorage;
import ua.portfolio.simpleauction.util.MessageUtil;

import java.io.File;
import java.sql.SQLException;

/**
 * Main entry point for SimpleAuction.
 */
public class SimpleAuctionPlugin extends JavaPlugin {

    private MessageUtil messageUtil;
    private AuctionConfig auctionConfig;
    private SqliteAuctionStorage storage;
    private EconomyHook economyHook;
    private AuctionService auctionService;
    private BukkitTask expiryTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.messageUtil = new MessageUtil(this);
        this.auctionConfig = new AuctionConfig(this);
        this.auctionConfig.reload();

        this.storage = new SqliteAuctionStorage(new File(getDataFolder(), "auction.db"), getLogger());
        try {
            this.storage.init();
        } catch (SQLException ex) {
            getLogger().severe("Failed to initialize auction.db: " + ex.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        this.economyHook = new EconomyHook();
        this.auctionService = new AuctionService(auctionConfig, storage, economyHook, messageUtil);

        AuctionCommand cmd = new AuctionCommand(this, storage, auctionService, messageUtil);
        PluginCommand ahCmd = getCommand("ah");
        if (ahCmd != null) {
            ahCmd.setExecutor(cmd);
            ahCmd.setTabCompleter(cmd);
        }

        Bukkit.getPluginManager().registerEvents(new AuctionListener(this, auctionService, economyHook), this);
        startExpirySweeper();

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ua.portfolio.simpleauction.hook.AuctionPlaceholderExpansion(this).register();
            getLogger().info("Registered PlaceholderAPI expansion (%simpleauction_*%).");
        }
    }

    @Override
    public void onDisable() {
        if (expiryTask != null) {
            expiryTask.cancel();
            expiryTask = null;
        }
        if (storage != null) {
            storage.shutdown();
        }
    }

    public void reloadAll() {
        messageUtil.reload();
        auctionConfig.reload();
        economyHook.refresh();
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        startExpirySweeper();
    }

    private void startExpirySweeper() {
        long periodTicks = auctionConfig.getExpiryCheckSeconds() * 20L;
        // RAM-only sweep that enqueues FIFO async SQLite writes; running on the main thread preserves
        // strict ordering with player claim/cancel operations with zero SQLite I/O on the main thread.
        this.expiryTask = Bukkit.getScheduler().runTaskTimer(
                this,
                () -> storage.sweepExpiredListings(System.currentTimeMillis()),
                periodTicks,
                periodTicks
        );
    }

    public AuctionConfig getAuctionConfig() { return auctionConfig; }
    public SqliteAuctionStorage getStorage() { return storage; }
    public AuctionService getAuctionService() { return auctionService; }
    public EconomyHook getEconomyHook() { return economyHook; }
}
