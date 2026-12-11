package ua.portfolio.shopgui.config;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public final class ShopConfig {

    private static final int DEFAULT_INVENTORY_SIZE = 27;
    private static final Pattern LEGACY_STRIP_PATTERN = Pattern.compile("&#[0-9a-fA-F]{6}|&[0-9a-fA-Fk-oK-OrR]");

    private final Logger logger;
    private final AtomicLong generation = new AtomicLong(0L);

    private GuiSettings gui = new GuiSettings(
            "&6&lServer Shop",
            DEFAULT_INVENTORY_SIZE,
            new FillerSettings(true, Material.GRAY_STAINED_GLASS_PANE, " "),
            new BackButtonSettings(Material.ARROW, "&c&lBack", List.of("&7Return to categories"))
    );
    private Map<String, ShopCategory> categoriesById = Map.of();
    private Map<Integer, ShopCategory> categoriesBySlot = Map.of();

    public ShopConfig(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public void load(FileConfiguration config) {
        Objects.requireNonNull(config, "config");

        GuiSettings parsedGui = parseGuiSettings(config.getConfigurationSection("gui"));
        Map<String, ShopCategory> parsedById = new LinkedHashMap<>();
        Map<Integer, ShopCategory> parsedBySlot = new LinkedHashMap<>();

        ConfigurationSection categoriesSection = config.getConfigurationSection("categories");
        if (categoriesSection == null) {
            logger.warning("No 'categories' section found in config.yml; shop will open empty.");
        } else {
            for (String categoryId : categoriesSection.getKeys(false)) {
                ConfigurationSection catSec = categoriesSection.getConfigurationSection(categoryId);
                if (catSec == null) {
                    logger.warning("Category '" + categoryId + "' is not a configuration section; skipping.");
                    continue;
                }
                ShopCategory category = parseCategory(categoryId, catSec, parsedGui.mainSize(), parsedBySlot.keySet());
                if (category != null) {
                    parsedById.put(categoryId, category);
                    parsedBySlot.put(category.slot(), category);
                }
            }
        }

        this.gui = parsedGui;
        this.categoriesById = Collections.unmodifiableMap(parsedById);
        this.categoriesBySlot = Collections.unmodifiableMap(parsedBySlot);
        this.generation.incrementAndGet();
    }

    private GuiSettings parseGuiSettings(ConfigurationSection guiSec) {
        if (guiSec == null) {
            logger.warning("Missing 'gui' section in config.yml; using default GUI settings.");
            return this.gui;
        }
        String mainTitle = guiSec.getString("main-title", "&6&lServer Shop");
        int mainSize = validateInventorySize(guiSec.getInt("main-size", DEFAULT_INVENTORY_SIZE), "gui.main-size");

        ConfigurationSection fillerSec = guiSec.getConfigurationSection("filler");
        boolean fillerEnabled = fillerSec == null || fillerSec.getBoolean("enabled", true);
        Material fillerMaterial = parseItemMaterial(
                fillerSec != null ? fillerSec.getString("material") : null,
                Material.GRAY_STAINED_GLASS_PANE,
                "gui.filler.material");
        String fillerName = fillerSec != null ? fillerSec.getString("name", " ") : " ";
        FillerSettings filler = new FillerSettings(fillerEnabled, fillerMaterial, fillerName);

        ConfigurationSection backSec = guiSec.getConfigurationSection("back-button");
        Material backMaterial = parseItemMaterial(
                backSec != null ? backSec.getString("material") : null,
                Material.ARROW,
                "gui.back-button.material");
        String backName = backSec != null ? backSec.getString("name", "&c&lBack") : "&c&lBack";
        List<String> backLore = backSec != null ? List.copyOf(backSec.getStringList("lore")) : List.of("&7Return to categories");
        BackButtonSettings backButton = new BackButtonSettings(backMaterial, backName, backLore);

        return new GuiSettings(mainTitle, mainSize, filler, backButton);
    }

    private ShopCategory parseCategory(
            String categoryId,
            ConfigurationSection catSec,
            int mainSize,
            Set<Integer> usedCategorySlots
    ) {
        String iconName = catSec.getString("icon");
        Material icon = parseItemMaterial(iconName, null, "categories." + categoryId + ".icon");
        if (icon == null) {
            logger.warning("Skipping category '" + categoryId + "': invalid or non-item icon '" + iconName + "'.");
            return null;
        }

        if (!catSec.isInt("slot")) {
            logger.warning("Skipping category '" + categoryId + "': missing or non-integer slot.");
            return null;
        }
        int slot = catSec.getInt("slot");
        if (slot < 0 || slot >= mainSize) {
            logger.warning("Skipping category '" + categoryId + "': slot " + slot + " is out of bounds [0, " + (mainSize - 1) + "].");
            return null;
        }
        if (usedCategorySlots.contains(slot)) {
            logger.warning("Skipping category '" + categoryId + "': slot " + slot + " is already used by another category.");
            return null;
        }

        String name = catSec.getString("name", categoryId);
        String permission = catSec.getString("permission", "");
        String title = catSec.getString("title", name);
        int size = validateInventorySize(catSec.getInt("size", DEFAULT_INVENTORY_SIZE), "categories." + categoryId + ".size");

        int defaultBackSlot = size - 5;
        int backSlot = catSec.isInt("back-slot") ? catSec.getInt("back-slot") : defaultBackSlot;
        if (backSlot < 0 || backSlot >= size) {
            logger.warning("Category '" + categoryId + "' has out-of-bounds back-slot " + backSlot + "; falling back to " + defaultBackSlot + ".");
            backSlot = defaultBackSlot;
        }

        Map<Integer, ShopItem> itemsBySlot = new LinkedHashMap<>();
        Set<Integer> usedItemSlots = new HashSet<>();
        ConfigurationSection itemsSec = catSec.getConfigurationSection("items");
        if (itemsSec != null) {
            for (String itemId : itemsSec.getKeys(false)) {
                ConfigurationSection itemSec = itemsSec.getConfigurationSection(itemId);
                if (itemSec == null) {
                    logger.warning("Item '" + categoryId + "." + itemId + "' is not a configuration section; skipping.");
                    continue;
                }
                ShopItem item = parseItem(categoryId, itemId, itemSec, size, backSlot, usedItemSlots);
                if (item != null) {
                    itemsBySlot.put(item.slot(), item);
                    usedItemSlots.add(item.slot());
                }
            }
        }

        return new ShopCategory(
                categoryId,
                name,
                icon,
                slot,
                permission != null ? permission.trim() : "",
                title,
                size,
                backSlot,
                Collections.unmodifiableMap(itemsBySlot)
        );
    }

    private ShopItem parseItem(
            String categoryId,
            String itemId,
            ConfigurationSection itemSec,
            int categorySize,
            int backSlot,
            Set<Integer> usedSlots
    ) {
        String path = "categories." + categoryId + ".items." + itemId;
        String materialName = itemSec.getString("material");
        Material material = parseItemMaterial(materialName, null, path + ".material");
        if (material == null) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': invalid or non-item material '" + materialName + "'.");
            return null;
        }

        if (!itemSec.isInt("slot")) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': missing or non-integer slot.");
            return null;
        }
        int slot = itemSec.getInt("slot");
        if (slot < 0 || slot >= categorySize) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': slot " + slot + " is out of bounds [0, " + (categorySize - 1) + "].");
            return null;
        }
        if (slot == backSlot) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': slot " + slot + " collides with back-slot.");
            return null;
        }
        if (usedSlots.contains(slot)) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': slot " + slot + " is already occupied.");
            return null;
        }

        int amount = itemSec.isInt("amount") ? itemSec.getInt("amount") : 1;
        int maxStack = material.getMaxStackSize();
        if (amount < 1 || amount > maxStack) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': amount " + amount + " must be in [1, " + maxStack + "].");
            return null;
        }

        double buyPrice = parsePrice(itemSec, "buy-price", path + ".buy-price");
        if (Double.isNaN(buyPrice)) {
            return null;
        }
        double sellPrice = parsePrice(itemSec, "sell-price", path + ".sell-price");
        if (Double.isNaN(sellPrice)) {
            return null;
        }

        if (buyPrice <= 0.0 && sellPrice <= 0.0) {
            logger.warning("Skipping item '" + categoryId + "." + itemId + "': neither buy-price nor sell-price is positive.");
            return null;
        }

        if (buyPrice > 0.0 && sellPrice > buyPrice) {
            logger.warning("Item '" + categoryId + "." + itemId + "' has sell-price (" + sellPrice + ") > buy-price (" + buyPrice + "); disabling selling to prevent arbitrage.");
            sellPrice = -1.0;
        }

        String name = itemSec.getString("name");
        List<String> lore = List.copyOf(itemSec.getStringList("lore"));

        return new ShopItem(itemId, material, amount, slot, buyPrice, sellPrice, name, lore);
    }

    /**
     * Parses a price field:
     * - Absent -> -1.0 (disabled)
     * - -1.0 -> -1.0 (explicitly disabled)
     * - Non-numeric, NaN, Infinite, or negative != -1.0 -> Double.NaN (invalid -> skip item)
     * - 0.0 -> 0.0 (disabled direction)
     * - > 0.0 -> valid positive price
     */
    private double parsePrice(ConfigurationSection sec, String key, String path) {
        if (!sec.contains(key)) {
            return -1.0;
        }
        if (!sec.isInt(key) && !sec.isDouble(key) && !sec.isLong(key)) {
            logger.warning("Skipping item at " + path + ": price is not a valid number.");
            return Double.NaN;
        }
        double value = sec.getDouble(key);
        if (!Double.isFinite(value)) {
            logger.warning("Skipping item at " + path + ": non-finite price " + value + ".");
            return Double.NaN;
        }
        if (value < 0.0 && Double.compare(value, -1.0) != 0) {
            logger.warning("Skipping item at " + path + ": negative price " + value + " (use -1 to disable).");
            return Double.NaN;
        }
        return value == 0.0 ? -1.0 : value;
    }

    private int validateInventorySize(int size, String path) {
        if (size < 9 || size > 54 || size % 9 != 0) {
            logger.warning("Invalid inventory size " + size + " at " + path + "; falling back to " + DEFAULT_INVENTORY_SIZE + ".");
            return DEFAULT_INVENTORY_SIZE;
        }
        return size;
    }

    private Material parseItemMaterial(String raw, Material fallback, String path) {
        if (raw == null || raw.isBlank()) {
            if (fallback != null) {
                logger.warning("Missing material at " + path + "; falling back to " + fallback.name() + ".");
            }
            return fallback;
        }
        Material matched = Material.matchMaterial(raw.trim());
        if (matched == null || !matched.isItem() || matched.isAir()) {
            if (fallback != null) {
                logger.warning("Invalid or non-item material '" + raw + "' at " + path + "; falling back to " + fallback.name() + ".");
            }
            return fallback;
        }
        return matched;
    }

    public long generation() {
        return generation.get();
    }

    public GuiSettings gui() {
        return gui;
    }

    public Collection<ShopCategory> categories() {
        return categoriesById.values();
    }

    public ShopCategory category(String id) {
        return categoriesById.get(id);
    }

    public ShopCategory categoryAtSlot(int slot) {
        return categoriesBySlot.get(slot);
    }

    private static String stripDisplayFormatting(String text) {
        String withoutLegacy = LEGACY_STRIP_PATTERN.matcher(text).replaceAll("");
        return PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize(withoutLegacy));
    }

    private static String formatMaterialName(Material material) {
        String[] words = material.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (words[i].isEmpty()) {
                continue;
            }
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
        }
        return sb.toString();
    }

    public record GuiSettings(String mainTitle, int mainSize, FillerSettings filler, BackButtonSettings backButton) {
    }

    public record FillerSettings(boolean enabled, Material material, String name) {
    }

    public record BackButtonSettings(Material material, String name, List<String> lore) {
    }

    public record ShopCategory(
            String id,
            String name,
            Material icon,
            int slot,
            String permission,
            String title,
            int size,
            int backSlot,
            Map<Integer, ShopItem> itemsBySlot
    ) {
        public Collection<ShopItem> items() {
            return itemsBySlot.values();
        }

        public String displayNamePlain() {
            if (name != null && !name.isBlank()) {
                return stripDisplayFormatting(name);
            }
            return id;
        }
    }

    public record ShopItem(
            String id,
            Material material,
            int amount,
            int slot,
            double buyPrice,
            double sellPrice,
            String name,
            List<String> lore
    ) {
        public boolean canBuy() {
            return buyPrice > 0.0;
        }

        public boolean canSell() {
            return sellPrice > 0.0;
        }

        public ItemStack createRewardStack() {
            return new ItemStack(material, amount);
        }

        public ItemStack createSingleTemplate() {
            return new ItemStack(material, 1);
        }

        public String displayNamePlain() {
            if (name != null && !name.isBlank()) {
                String plain = stripDisplayFormatting(name);
                if (!plain.isBlank()) {
                    return plain;
                }
            }
            return formatMaterialName(material);
        }
    }
}
