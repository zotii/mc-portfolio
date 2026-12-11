package ua.portfolio.dailyquests.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import ua.portfolio.dailyquests.DailyQuestsPlugin;
import ua.portfolio.dailyquests.model.QuestModels.QuestDefinition;
import ua.portfolio.dailyquests.model.QuestModels.QuestProgress;

import java.util.Locale;

/**
 * Optional PlaceholderAPI integration for DailyQuests.
 * Supported placeholders:
 * - %dailyquests_completed%
 * - %dailyquests_progress_<questId>%
 * - %dailyquests_goal_<questId>%
 */
public class QuestPlaceholderExpansion extends PlaceholderExpansion {

    private final DailyQuestsPlugin plugin;

    public QuestPlaceholderExpansion(DailyQuestsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "dailyquests";
    }

    @Override
    public String getAuthor() {
        return "BeastsT";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (player == null || params == null) {
            return "";
        }
        String lower = params.toLowerCase(Locale.ROOT);
        if (lower.equals("completed")) {
            return String.valueOf(plugin.getStorage().getCompletedTotal(player.getUniqueId()));
        }
        if (lower.startsWith("progress_")) {
            String questId = lower.substring("progress_".length());
            QuestDefinition q = plugin.getQuestConfig().getQuest(questId);
            if (q == null) {
                return "0";
            }
            QuestProgress p = plugin.getStorage().getProgress(
                    player.getUniqueId(), q.id(), q.period().currentPeriodKey(plugin.getQuestService().getClock()));
            return String.valueOf(p.progress());
        }
        if (lower.startsWith("goal_")) {
            String questId = lower.substring("goal_".length());
            QuestDefinition q = plugin.getQuestConfig().getQuest(questId);
            return q != null ? String.valueOf(q.goal()) : "0";
        }
        return null;
    }
}
