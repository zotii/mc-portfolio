package ua.portfolio.simplecrates.config;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.simplecrates.model.CrateModels.BlockKey;
import ua.portfolio.simplecrates.model.CrateModels.CrateDefinition;
import ua.portfolio.simplecrates.model.CrateModels.CrateReward;
import ua.portfolio.simplecrates.model.CrateModels.DailyItem;
import ua.portfolio.simplecrates.model.CrateModels.DailyRewardDay;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * Parses crate definitions and daily streak config from config.yml and persists crate block bindings.
 */
public class CrateConfig {

    private final JavaPlugin plugin;
    private final Logger logger;
    private final File locationsFile;

    private boolean animationEnabled = true;
    private int spinSteps = 18;
    private String spinSound = "block.note_block.hat";
    private String winSound = "entity.player.levelup";

    private boolean dailyEnabled = true;
    private long dailyCooldownMs = 24L * 3600_000L;
    private long dailyStreakResetMs = 48L * 3600_000L;
    private final TreeMap<Integer, DailyRewardDay> dailyDays = new TreeMap<>();

    private final Map<String, CrateDefinition> crates = new LinkedHashMap<>();
    private final Map<BlockKey, String> crateBlocks = new LinkedHashMap<>();

    public CrateConfig(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.locationsFile = new File(plugin.getDataFolder(), "crates_locations.yml");
    }

    public void reload() {
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();

        this.animationEnabled = cfg.getBoolean("animation.enabled", true);
        this.spinSteps = Math.max(5, Math.min(40, cfg.getInt("animation.spin-steps", 18)));
        this.spinSound = cfg.getString("animation.spin-sound", "block.note_block.hat");
        this.winSound = cfg.getString("animation.win-sound", "entity.player.levelup");

        this.dailyEnabled = cfg.getBoolean("daily-rewards.enabled", true);
        int cooldownHours = Math.max(1, cfg.getInt("daily-rewards.cooldown-hours", 24));
        int resetHours = Math.max(cooldownHours + 1, cfg.getInt("daily-rewards.streak-reset-hours", 48));
        this.dailyCooldownMs = cooldownHours * 3600_000L;
        this.dailyStreakResetMs = resetHours * 3600_000L;

        dailyDays.clear();
        ConfigurationSection daysSec = cfg.getConfigurationSection("daily-rewards.days");
        if (daysSec != null) {
            for (String dayKey : daysSec.getKeys(false)) {
                int dayNum;
                try {
                    dayNum = Integer.parseInt(dayKey);
                } catch (NumberFormatException ex) {
                    logger.warning("Skipping invalid daily reward day key: " + dayKey);
                    continue;
                }
                ConfigurationSection d = daysSec.getConfigurationSection(dayKey);
                if (d == null) {
                    continue;
                }
                List<DailyItem> items = new ArrayList<>();
                for (Map<?, ?> map : d.getMapList("items")) {
                    Object matObj = map.get("material");
                    Object amtObj = map.get("amount");
                    if (matObj == null) {
                        continue;
                    }
                    Material mat = Material.matchMaterial(String.valueOf(matObj));
                    if (mat == null || mat.isAir()) {
                        logger.warning("Invalid daily item material: " + matObj);
                        continue;
                    }
                    int amt = amtObj instanceof Number n ? n.intValue() : 1;
                    items.add(new DailyItem(mat, Math.max(1, Math.min(amt, mat.getMaxStackSize()))));
                }
                dailyDays.put(dayNum, new DailyRewardDay(
                        dayNum,
                        d.getString("display-name", "&aDay " + dayNum + " Reward"),
                        Math.max(0.0, d.getDouble("money", 0.0)),
                        d.getString("crate-key", "").trim().toLowerCase(Locale.ROOT),
                        Math.max(0, d.getInt("key-amount", 0)),
                        List.copyOf(items)
                ));
            }
        }

        crates.clear();
        ConfigurationSection cratesSec = cfg.getConfigurationSection("crates");
        if (cratesSec != null) {
            for (String crateId : cratesSec.getKeys(false)) {
                ConfigurationSection cSec = cratesSec.getConfigurationSection(crateId);
                if (cSec == null) {
                    continue;
                }
                String displayName = cSec.getString("display-name", "&e" + crateId);
                Material keyMat = Material.matchMaterial(cSec.getString("key.material", "TRIPWIRE_HOOK"));
                if (keyMat == null || keyMat.isAir()) {
                    keyMat = Material.TRIPWIRE_HOOK;
                }
                String keyName = cSec.getString("key.name", "&e" + crateId + " Key");
                List<String> keyLore = cSec.getStringList("key.lore");

                List<CrateReward> rewards = new ArrayList<>();
                double totalWeight = 0.0;
                ConfigurationSection rewardsSec = cSec.getConfigurationSection("rewards");
                if (rewardsSec != null) {
                    for (String rewardId : rewardsSec.getKeys(false)) {
                        ConfigurationSection rSec = rewardsSec.getConfigurationSection(rewardId);
                        if (rSec == null) {
                            continue;
                        }
                        Material mat = Material.matchMaterial(rSec.getString("material", "STONE"));
                        if (mat == null || mat.isAir()) {
                            logger.warning("Skipping reward '" + rewardId + "' in crate '" + crateId + "': invalid material.");
                            continue;
                        }
                        double weight = rSec.getDouble("weight", 1.0);
                        if (weight <= 0.0 || !Double.isFinite(weight)) {
                            logger.warning("Skipping reward '" + rewardId + "' in crate '" + crateId + "': non-positive weight.");
                            continue;
                        }
                        double money = rSec.getDouble("money", 0.0);
                        boolean giveItem = rSec.getBoolean("give-item", money <= 0.0);
                        List<String> rewardLore = rSec.getStringList("lore");
                        Map<String, Integer> enchants = new LinkedHashMap<>();
                        ConfigurationSection enchSec = rSec.getConfigurationSection("enchantments");
                        if (enchSec != null) {
                            for (String enchKey : enchSec.getKeys(false)) {
                                int lvl = enchSec.getInt(enchKey, 1);
                                if (lvl > 0) {
                                    enchants.put(enchKey.trim().toLowerCase(Locale.ROOT), lvl);
                                }
                            }
                        }
                        CrateReward reward = new CrateReward(
                                rewardId,
                                rSec.getString("display-name", mat.name()),
                                mat,
                                rSec.getInt("amount", 1),
                                money,
                                giveItem,
                                rSec.getStringList("commands"),
                                weight,
                                rSec.getBoolean("broadcast", false),
                                rewardLore,
                                enchants
                        );
                        rewards.add(reward);
                        totalWeight += reward.weight();
                    }
                }
                if (rewards.isEmpty()) {
                    logger.warning("Skipping crate '" + crateId + "': no valid rewards configured.");
                    continue;
                }
                crates.put(crateId.toLowerCase(Locale.ROOT), new CrateDefinition(
                        crateId.toLowerCase(Locale.ROOT),
                        displayName,
                        keyMat,
                        keyName,
                        keyLore,
                        rewards,
                        totalWeight
                ));
            }
        }

        loadLocations();
    }

    public void loadLocations() {
        crateBlocks.clear();
        if (!locationsFile.exists()) {
            saveLocations();
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(locationsFile);
        ConfigurationSection sec = yaml.getConfigurationSection("locations");
        if (sec == null) {
            return;
        }
        for (String serialized : sec.getKeys(false)) {
            BlockKey key = BlockKey.deserialize(serialized);
            String crateId = sec.getString(serialized);
            if (key != null && crateId != null && crates.containsKey(crateId.toLowerCase(Locale.ROOT))) {
                crateBlocks.put(key, crateId.toLowerCase(Locale.ROOT));
            }
        }
    }

    public void saveLocations() {
        File dir = plugin.getDataFolder();
        if (!dir.exists()) {
            dir.mkdirs();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.createSection("locations");
        for (Map.Entry<BlockKey, String> e : crateBlocks.entrySet()) {
            yaml.set("locations." + e.getKey().serialize(), e.getValue());
        }
        try {
            yaml.save(locationsFile);
        } catch (IOException ex) {
            logger.severe("Failed to save crates_locations.yml: " + ex.getMessage());
        }
    }

    public CrateDefinition getCrate(String id) {
        return id == null ? null : crates.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<CrateDefinition> getCrates() {
        return Collections.unmodifiableCollection(crates.values());
    }

    public void bindBlock(BlockKey key, String crateId) {
        crateBlocks.put(key, crateId.toLowerCase(Locale.ROOT));
        saveLocations();
    }

    public boolean unbindBlock(BlockKey key) {
        if (crateBlocks.remove(key) != null) {
            saveLocations();
            return true;
        }
        return false;
    }

    public String getCrateAt(BlockKey key) {
        return crateBlocks.get(key);
    }

    public boolean isAnimationEnabled() {
        return animationEnabled;
    }

    public int getSpinSteps() {
        return spinSteps;
    }

    public String getSpinSound() {
        return spinSound;
    }

    public String getWinSound() {
        return winSound;
    }

    public boolean isDailyEnabled() {
        return dailyEnabled;
    }

    public long getDailyCooldownMs() {
        return dailyCooldownMs;
    }

    public long getDailyStreakResetMs() {
        return dailyStreakResetMs;
    }

    public DailyRewardDay getDailyDay(int streakDay) {
        if (dailyDays.isEmpty()) {
            return null;
        }
        int maxDay = dailyDays.lastKey();
        int normalized = ((streakDay - 1) % maxDay) + 1;
        DailyRewardDay exact = dailyDays.get(normalized);
        return exact != null ? exact : dailyDays.firstEntry().getValue();
    }

    public int getMaxDailyDay() {
        return dailyDays.isEmpty() ? 1 : dailyDays.lastKey();
    }
}
