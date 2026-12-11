package ua.portfolio.dailyquests.service;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import ua.portfolio.dailyquests.config.QuestConfig;
import ua.portfolio.dailyquests.economy.EconomyHook;
import ua.portfolio.dailyquests.model.QuestModels.QuestDefinition;
import ua.portfolio.dailyquests.model.QuestModels.QuestPeriod;
import ua.portfolio.dailyquests.model.QuestModels.QuestProgress;
import ua.portfolio.dailyquests.model.QuestModels.QuestType;
import ua.portfolio.dailyquests.model.QuestModels.RewardItem;
import ua.portfolio.dailyquests.storage.SqliteQuestStorage;
import ua.portfolio.dailyquests.util.MessageUtil;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Handles quest progress tracking, anti-farm placed-block filtering, Quest Board GUI,
 * item collection turn-in, and atomic reward claims.
 */
public class QuestService {

    public static final class QuestBoardHolder implements InventoryHolder {
        private final Map<Integer, String> slotToQuestId = new HashMap<>();
        private Inventory inventory;

        void setInventory(Inventory inventory) { this.inventory = inventory; }
        void putSlot(int slot, String questId) { slotToQuestId.put(slot, questId); }
        public String getQuestId(int slot) { return slotToQuestId.get(slot); }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final int MAX_TRACKED_PLACED_BLOCKS = 50_000;

    private final QuestConfig config;
    private final SqliteQuestStorage storage;
    private final EconomyHook economy;
    private final MessageUtil messages;
    private Clock clock = Clock.systemUTC();

    // Bounded LRU set of player-placed block keys to block place-and-break quest farming
    private final Set<String> placedBlocks = Collections.newSetFromMap(
            Collections.synchronizedMap(new LinkedHashMap<>(4096, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_TRACKED_PLACED_BLOCKS;
                }
            }));

    public QuestService(QuestConfig config, SqliteQuestStorage storage, EconomyHook economy, MessageUtil messages) {
        this.config = config;
        this.storage = storage;
        this.economy = economy;
        this.messages = messages;
    }

    public void setClock(Clock clock) {
        this.clock = clock;
    }

    public Clock getClock() {
        return clock;
    }

    public void markBlockPlaced(String world, int x, int y, int z) {
        placedBlocks.add(blockKey(world, x, y, z));
    }

    public boolean consumePlacedBlock(String world, int x, int y, int z) {
        return placedBlocks.remove(blockKey(world, x, y, z));
    }

    public boolean isBlockPlaced(String world, int x, int y, int z) {
        return placedBlocks.contains(blockKey(world, x, y, z));
    }

    public void shiftPlacedBlocks(List<org.bukkit.block.Block> blocks, org.bukkit.block.BlockFace direction) {
        if (blocks == null || blocks.isEmpty() || direction == null) {
            return;
        }
        List<String> toAdd = new ArrayList<>();
        for (org.bukkit.block.Block b : blocks) {
            String key = blockKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
            if (placedBlocks.remove(key)) {
                org.bukkit.block.Block dest = b.getRelative(direction);
                toAdd.add(blockKey(dest.getWorld().getName(), dest.getX(), dest.getY(), dest.getZ()));
            }
        }
        placedBlocks.addAll(toAdd);
    }

    private static String blockKey(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    public void recordAction(Player player, QuestType type, String targetName, int amount) {
        if (player == null || amount <= 0) {
            return;
        }
        UUID uuid = player.getUniqueId();
        for (QuestDefinition quest : config.getQuests()) {
            if (quest.type() != type || !quest.matchesTarget(targetName)) {
                continue;
            }
            String periodKey = quest.period().currentPeriodKey(clock);
            QuestProgress before = storage.getProgress(uuid, quest.id(), periodKey);
            if (before.claimed() || before.progress() >= quest.goal()) {
                continue;
            }
            int after = storage.addProgress(uuid, quest.id(), periodKey, amount, quest.goal());
            if (before.progress() < quest.goal() && after >= quest.goal()) {
                messages.send(player, "quest-completed", Map.of("quest", quest.displayName()));
                playSound(player, config.getCompleteSound(), 1.0f, 1.0f);
            }
        }
    }

    public int addManualProgress(UUID uuid, QuestDefinition quest, int amount) {
        String periodKey = quest.period().currentPeriodKey(clock);
        return storage.addProgress(uuid, quest.id(), periodKey, amount, quest.goal());
    }

    public void openQuestBoard(Player player) {
        QuestBoardHolder holder = new QuestBoardHolder();
        Inventory inv = Bukkit.createInventory(holder, config.getGuiSize(), messages.parseGui(config.getGuiTitle()));
        holder.setInventory(inv);

        ItemStack filler = simpleIcon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        // Row 1 (slot 0 header, slots 1..8 daily quests)
        inv.setItem(0, simpleIcon(Material.SUNFLOWER, "&e&lDaily Quests",
                List.of("&7Resets every day (UTC)", "&7Period: &f" + QuestPeriod.DAILY.currentPeriodKey(clock))));
        int slot = 1;
        for (QuestDefinition q : config.getQuestsByPeriod(QuestPeriod.DAILY)) {
            if (slot >= 9) {
                break;
            }
            inv.setItem(slot, buildQuestIcon(player.getUniqueId(), q));
            holder.putSlot(slot, q.id());
            slot++;
        }

        // Row 3 (slot 18 header, slots 19..26 weekly quests)
        if (inv.getSize() >= 27) {
            inv.setItem(18, simpleIcon(Material.NETHER_STAR, "&d&lWeekly Quests",
                    List.of("&7Resets every ISO week", "&7Period: &f" + QuestPeriod.WEEKLY.currentPeriodKey(clock))));
            int wSlot = 19;
            for (QuestDefinition q : config.getQuestsByPeriod(QuestPeriod.WEEKLY)) {
                if (wSlot >= 27) {
                    break;
                }
                inv.setItem(wSlot, buildQuestIcon(player.getUniqueId(), q));
                holder.putSlot(wSlot, q.id());
                wSlot++;
            }
        }

        player.openInventory(inv);
    }

    public void handleQuestClick(Player player, String questId) {
        QuestDefinition quest = config.getQuest(questId);
        if (quest == null) {
            return;
        }
        String periodKey = quest.period().currentPeriodKey(clock);
        QuestProgress cur = storage.getProgress(player.getUniqueId(), quest.id(), periodKey);

        if (cur.claimed()) {
            messages.send(player, "quest-already-claimed");
            return;
        }

        // For COLLECT quests that aren't finished yet, turn in matching items from player's inventory
        if (quest.type() == QuestType.COLLECT && cur.progress() < quest.goal()) {
            Material needed = Material.matchMaterial(quest.target());
            if (needed != null && !needed.isAir()) {
                int remaining = quest.goal() - cur.progress();
                int removed = removeMatchingItems(player.getInventory(), needed, remaining);
                if (removed <= 0) {
                    messages.send(player, "collect-none", Map.of("item", needed.name()));
                    return;
                }
                int newProg = storage.addProgress(player.getUniqueId(), quest.id(), periodKey, removed, quest.goal());
                messages.send(player, "collect-delivered", Map.of(
                        "amount", String.valueOf(removed),
                        "item", needed.name(),
                        "quest", quest.displayName(),
                        "progress", String.valueOf(newProg),
                        "goal", String.valueOf(quest.goal())
                ));
                if (newProg < quest.goal()) {
                    openQuestBoard(player);
                    return;
                }
                cur = new QuestProgress(newProg, false);
            }
        }

        if (cur.progress() < quest.goal()) {
            messages.send(player, "quest-not-ready", Map.of(
                    "progress", String.valueOf(cur.progress()),
                    "goal", String.valueOf(quest.goal())
            ));
            return;
        }

        boolean claimed = storage.claimAtomically(
                player.getUniqueId(), player.getName(), quest.id(), periodKey, quest.goal());
        if (!claimed) {
            messages.send(player, "quest-already-claimed");
            return;
        }

        if (quest.rewardMoney() > 0.0) {
            economy.deposit(player, quest.rewardMoney());
        }
        for (RewardItem rewardItem : quest.rewardItems()) {
            Map<Integer, ItemStack> overflow = player.getInventory()
                    .addItem(new ItemStack(rewardItem.material(), rewardItem.amount()));
            for (ItemStack drop : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
        }
        for (String cmd : quest.rewardCommands()) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("{player}", player.getName()));
        }

        playSound(player, config.getClaimSound(), 1.0f, 1.2f);
        messages.send(player, "quest-claimed", Map.of(
                "quest", quest.displayName(),
                "money", String.format(Locale.US, "%.2f", quest.rewardMoney())
        ));
        openQuestBoard(player);
    }

    private int removeMatchingItems(PlayerInventory inv, Material target, int maxToRemove) {
        ItemStack vanillaTemplate = new ItemStack(target, 1);
        ItemStack[] contents = inv.getStorageContents();
        int removed = 0;
        for (int i = 0; i < contents.length && removed < maxToRemove; i++) {
            ItemStack item = contents[i];
            // Never consume custom, renamed, enchanted, or PDC-tagged items (e.g. crate keys)
            if (item == null || !item.isSimilar(vanillaTemplate)) {
                continue;
            }
            int take = Math.min(item.getAmount(), maxToRemove - removed);
            if (take == item.getAmount()) {
                contents[i] = null;
            } else {
                item.setAmount(item.getAmount() - take);
            }
            removed += take;
        }
        if (removed > 0) {
            inv.setStorageContents(contents);
        }
        return removed;
    }

    private ItemStack buildQuestIcon(UUID playerUuid, QuestDefinition q) {
        String periodKey = q.period().currentPeriodKey(clock);
        QuestProgress prog = storage.getProgress(playerUuid, q.id(), periodKey);
        Material mat = prog.claimed() ? Material.LIME_DYE : q.icon();
        ItemStack stack = new ItemStack(mat, 1);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.parseGui(q.displayName()));
            List<Component> lore = new ArrayList<>();
            if (!q.description().isBlank()) {
                lore.add(messages.parseGui("&7" + q.description()));
            }
            lore.add(messages.parseGui("&7Progress: " + renderBar(prog.progress(), q.goal())
                    + " &f" + prog.progress() + "/" + q.goal()));
            if (q.rewardMoney() > 0.0) {
                lore.add(messages.parseGui("&7Reward: &a$" + String.format(Locale.US, "%.2f", q.rewardMoney())));
            }
            if (prog.claimed()) {
                lore.add(messages.parseGui("&a✔ CLAIMED"));
            } else if (prog.progress() >= q.goal()) {
                lore.add(messages.parseGui("&e&l► CLICK TO CLAIM REWARD"));
                meta.setEnchantmentGlintOverride(true);
            } else if (q.type() == QuestType.COLLECT) {
                lore.add(messages.parseGui("&b► Click to deliver " + q.target()));
            } else {
                lore.add(messages.parseGui("&8In progress..."));
            }
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static String renderBar(int current, int goal) {
        int segments = 10;
        int filled = goal <= 0 ? segments : Math.min(segments, (int) Math.floor((current * 1.0 / goal) * segments));
        StringBuilder sb = new StringBuilder("&8[&a");
        for (int i = 0; i < filled; i++) {
            sb.append("|");
        }
        sb.append("&7");
        for (int i = filled; i < segments; i++) {
            sb.append("|");
        }
        sb.append("&8]");
        return sb.toString();
    }

    private ItemStack simpleIcon(Material material, String name, List<String> loreLines) {
        ItemStack stack = new ItemStack(material, 1);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (name == null || name.isBlank()) {
                meta.setHideTooltip(true);
            } else {
                meta.displayName(messages.parseGui(name));
            }
            if (!loreLines.isEmpty()) {
                List<Component> lore = new ArrayList<>();
                for (String l : loreLines) {
                    lore.add(messages.parseGui(l));
                }
                meta.lore(lore);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void playSound(Player player, String soundKey, float volume, float pitch) {
        if (soundKey == null || soundKey.isBlank()) {
            return;
        }
        NamespacedKey key = NamespacedKey.fromString(soundKey.trim().toLowerCase(Locale.ROOT));
        if (key == null) {
            return;
        }
        Sound sound = Registry.SOUND_EVENT.get(key);
        if (sound != null) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }
}
