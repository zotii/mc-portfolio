package ua.portfolio.capturepoints;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import ua.portfolio.capturepoints.command.CaptureCommand;
import ua.portfolio.capturepoints.manager.CaptureManager;
import ua.portfolio.capturepoints.storage.DataStore;
import ua.portfolio.capturepoints.util.MessageUtil;

/**
 * Main plugin entry point for CapturePoints.
 */
public class CapturePointsPlugin extends JavaPlugin implements Listener {

    private MessageUtil messageUtil;
    private DataStore dataStore;
    private CaptureManager captureManager;

    private BukkitTask captureTask;
    private BukkitTask scoreTask;
    private BukkitTask autoSaveTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.messageUtil = new MessageUtil(this);
        this.dataStore = new DataStore(this);
        loadStoredData();

        this.captureManager = new CaptureManager(this, dataStore, messageUtil);

        CaptureCommand captureCommand = new CaptureCommand(this, dataStore, captureManager, messageUtil);
        PluginCommand cpCommand = getCommand("cp");
        if (cpCommand != null) {
            cpCommand.setExecutor(captureCommand);
            cpCommand.setTabCompleter(captureCommand);
        } else {
            getLogger().severe("Command 'cp' is missing from plugin.yml!");
        }

        Bukkit.getPluginManager().registerEvents(this, this);
        startTasks();
    }

    @Override
    public void onDisable() {
        cancelTasks();
        if (captureManager != null) {
            captureManager.cleanupAllBossBars();
        }
        if (dataStore != null) {
            dataStore.saveAll();
        }
    }

    public void reloadPlugin() {
        reloadConfig();
        messageUtil.reload();
        captureManager.reloadSettings();
        cancelTasks();
        startTasks();
    }

    private void loadStoredData() {
        double defaultRadius = getConfig().getDouble("default-radius", 8.0);
        if (defaultRadius <= 0.0 || !Double.isFinite(defaultRadius)) {
            defaultRadius = 8.0;
        }
        int defaultCaptureTime = Math.max(1, getConfig().getInt("default-capture-time-seconds", 15));
        dataStore.loadAll(defaultRadius, defaultCaptureTime);
    }

    private void startTasks() {
        this.captureTask = Bukkit.getScheduler().runTaskTimer(
                this,
                () -> captureManager.tickCapture(),
                20L,
                20L
        );

        long scorePeriodTicks = Math.max(1, getConfig().getInt("score-interval-seconds", 10)) * 20L;
        this.scoreTask = Bukkit.getScheduler().runTaskTimer(
                this,
                () -> captureManager.tickScore(),
                scorePeriodTicks,
                scorePeriodTicks
        );

        long autoSavePeriodTicks = Math.max(5, getConfig().getInt("auto-save-interval-seconds", 60)) * 20L;
        this.autoSaveTask = Bukkit.getScheduler().runTaskTimer(
                this,
                () -> dataStore.saveIfDirty(),
                autoSavePeriodTicks,
                autoSavePeriodTicks
        );
    }

    private void cancelTasks() {
        if (captureTask != null) {
            captureTask.cancel();
            captureTask = null;
        }
        if (scoreTask != null) {
            scoreTask.cancel();
            scoreTask = null;
        }
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
            autoSaveTask = null;
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (captureManager != null) {
            captureManager.handlePlayerQuit(event.getPlayer());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (dataStore != null) {
            dataStore.updateMemberName(event.getPlayer().getUniqueId(), event.getPlayer().getName());
        }
    }

    public MessageUtil getMessageUtil() {
        return messageUtil;
    }

    public DataStore getDataStore() {
        return dataStore;
    }

    public CaptureManager getCaptureManager() {
        return captureManager;
    }
}
