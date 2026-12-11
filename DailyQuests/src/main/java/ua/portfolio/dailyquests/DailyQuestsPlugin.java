package ua.portfolio.dailyquests;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.dailyquests.command.QuestsCommand;
import ua.portfolio.dailyquests.config.QuestConfig;
import ua.portfolio.dailyquests.economy.EconomyHook;
import ua.portfolio.dailyquests.listener.QuestListener;
import ua.portfolio.dailyquests.service.QuestService;
import ua.portfolio.dailyquests.storage.SqliteQuestStorage;
import ua.portfolio.dailyquests.util.MessageUtil;

import java.io.File;
import java.sql.SQLException;

/**
 * Main entry point for DailyQuests.
 */
public class DailyQuestsPlugin extends JavaPlugin {

    private MessageUtil messageUtil;
    private QuestConfig questConfig;
    private SqliteQuestStorage storage;
    private EconomyHook economyHook;
    private QuestService questService;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.messageUtil = new MessageUtil(this);
        this.questConfig = new QuestConfig(this);
        this.questConfig.reload();

        this.storage = new SqliteQuestStorage(new File(getDataFolder(), "quests.db"), getLogger());
        try {
            this.storage.init();
        } catch (SQLException ex) {
            getLogger().severe("Failed to initialize quests.db: " + ex.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        this.economyHook = new EconomyHook(this);
        this.questService = new QuestService(questConfig, storage, economyHook, messageUtil);

        QuestsCommand cmd = new QuestsCommand(this, questConfig, storage, questService, messageUtil);
        PluginCommand questsCmd = getCommand("quests");
        if (questsCmd != null) {
            questsCmd.setExecutor(cmd);
            questsCmd.setTabCompleter(cmd);
        }
        Bukkit.getPluginManager().registerEvents(new QuestListener(this, questService, economyHook), this);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ua.portfolio.dailyquests.hook.QuestPlaceholderExpansion(this).register();
            getLogger().info("Registered PlaceholderAPI expansion (%dailyquests_*%).");
        }
    }

    @Override
    public void onDisable() {
        if (storage != null) {
            storage.shutdown();
        }
    }

    public void reloadAll() {
        messageUtil.reload();
        questConfig.reload();
        economyHook.refresh();
    }

    public QuestConfig getQuestConfig() { return questConfig; }
    public SqliteQuestStorage getStorage() { return storage; }
    public QuestService getQuestService() { return questService; }
}
