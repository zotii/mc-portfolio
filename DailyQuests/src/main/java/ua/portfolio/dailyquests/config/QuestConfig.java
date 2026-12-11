package ua.portfolio.dailyquests.config;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.dailyquests.model.QuestModels.QuestDefinition;
import ua.portfolio.dailyquests.model.QuestModels.QuestPeriod;
import ua.portfolio.dailyquests.model.QuestModels.QuestType;
import ua.portfolio.dailyquests.model.QuestModels.RewardItem;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Loads quest definitions and GUI/sound settings from config.yml.
 */
public class QuestConfig {

    private final JavaPlugin plugin;
    private final Logger logger;

    private String guiTitle = "&6&lQuest Board &8(Daily & Weekly)";
    private int guiSize = 36;
    private String completeSound = "entity.player.levelup";
    private String claimSound = "entity.experience_orb.pickup";

    private final Map<String, QuestDefinition> quests = new LinkedHashMap<>();

    public QuestConfig(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    public void reload() {
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();

        this.guiTitle = cfg.getString("gui.title", "&6&lQuest Board");
        int rawSize = cfg.getInt("gui.size", 36);
        this.guiSize = (rawSize >= 18 && rawSize <= 54 && rawSize % 9 == 0) ? rawSize : 36;
        this.completeSound = cfg.getString("sounds.complete", "entity.player.levelup");
        this.claimSound = cfg.getString("sounds.claim", "entity.experience_orb.pickup");

        quests.clear();
        ConfigurationSection sec = cfg.getConfigurationSection("quests");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection q = sec.getConfigurationSection(id);
            if (q == null) {
                continue;
            }
            QuestPeriod period;
            QuestType type;
            try {
                period = QuestPeriod.valueOf(q.getString("period", "DAILY").trim().toUpperCase(Locale.ROOT));
                type = QuestType.valueOf(q.getString("type", "BLOCK_BREAK").trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                logger.warning("Skipping quest '" + id + "': invalid period or type.");
                continue;
            }
            String target = q.getString("target", "ANY").trim().toUpperCase(Locale.ROOT);
            int goal = Math.max(1, q.getInt("goal", 1));
            Material icon = Material.matchMaterial(q.getString("icon", "BOOK"));
            if (icon == null || icon.isAir()) {
                icon = Material.BOOK;
            }
            double rewardMoney = Math.max(0.0, q.getDouble("reward-money", 0.0));
            List<RewardItem> items = new ArrayList<>();
            for (Map<?, ?> map : q.getMapList("reward-items")) {
                Object matObj = map.get("material");
                if (matObj == null) {
                    continue;
                }
                Material m = Material.matchMaterial(String.valueOf(matObj));
                if (m == null || m.isAir()) {
                    continue;
                }
                int amt = map.get("amount") instanceof Number n ? n.intValue() : 1;
                items.add(new RewardItem(m, Math.max(1, Math.min(amt, m.getMaxStackSize()))));
            }
            List<String> cmds = q.getStringList("reward-commands");
            String key = id.toLowerCase(Locale.ROOT);
            quests.put(key, new QuestDefinition(
                    key,
                    period,
                    type,
                    target,
                    goal,
                    icon,
                    q.getString("display-name", "&e" + id),
                    q.getString("description", ""),
                    rewardMoney,
                    List.copyOf(items),
                    List.copyOf(cmds)
            ));
        }
    }

    public QuestDefinition getQuest(String id) {
        return id == null ? null : quests.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<QuestDefinition> getQuests() {
        return Collections.unmodifiableCollection(quests.values());
    }

    public List<QuestDefinition> getQuestsByPeriod(QuestPeriod period) {
        List<QuestDefinition> out = new ArrayList<>();
        for (QuestDefinition q : quests.values()) {
            if (q.period() == period) {
                out.add(q);
            }
        }
        return out;
    }

    public String getGuiTitle() { return guiTitle; }
    public int getGuiSize() { return guiSize; }
    public String getCompleteSound() { return completeSound; }
    public String getClaimSound() { return claimSound; }
}
