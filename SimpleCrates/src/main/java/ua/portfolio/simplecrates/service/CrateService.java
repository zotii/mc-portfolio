package ua.portfolio.simplecrates.service;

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
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import ua.portfolio.simplecrates.config.CrateConfig;
import ua.portfolio.simplecrates.economy.EconomyHook;
import ua.portfolio.simplecrates.model.CrateModels.CrateDefinition;
import ua.portfolio.simplecrates.model.CrateModels.CrateReward;
import ua.portfolio.simplecrates.model.CrateModels.DailyItem;
import ua.portfolio.simplecrates.model.CrateModels.DailyRewardDay;
import ua.portfolio.simplecrates.storage.SqliteCrateStorage;
import ua.portfolio.simplecrates.storage.SqliteCrateStorage.DailyClaimRecord;
import ua.portfolio.simplecrates.util.MessageUtil;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Core gameplay service for PDC keys, crate previews, animated spin roulette, reward payout, and /daily streaks.
 */
public class CrateService {

    public sealed interface CrateGuiHolder extends InventoryHolder permits PreviewHolder, SpinHolder {
    }

    public static final class PreviewHolder implements CrateGuiHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
        void setInventory(Inventory inventory) { this.inventory = inventory; }
    }

    public static final class SpinHolder implements CrateGuiHolder {
        private final UUID playerId;
        private final CrateDefinition crate;
        private final CrateReward winner;
        private final AtomicBoolean granted = new AtomicBoolean(false);
        private Inventory inventory;
        private BukkitTask task;

        SpinHolder(UUID playerId, CrateDefinition crate, CrateReward winner) {
            this.playerId = playerId;
            this.crate = crate;
            this.winner = winner;
        }

        public UUID getPlayerId() { return playerId; }
        public CrateDefinition getCrate() { return crate; }
        public CrateReward getWinner() { return winner; }
        public boolean markGranted() { return granted.compareAndSet(false, true); }
        @Override public Inventory getInventory() { return inventory; }
        void setInventory(Inventory inventory) { this.inventory = inventory; }
        void setTask(BukkitTask task) { this.task = task; }
        void cancelTask() {
            if (task != null) {
                task.cancel();
                task = null;
            }
        }
    }

    public record DailyClaimResult(boolean success, boolean disabled, long remainingMs, int streakDay, DailyRewardDay reward) {
    }

    private final JavaPlugin plugin;
    private final CrateConfig config;
    private final SqliteCrateStorage storage;
    private final EconomyHook economy;
    private final MessageUtil messages;
    private final NamespacedKey pdcKeyId;
    private final Random random = new SecureRandom();
    private final Map<UUID, SpinHolder> activeSpins = new ConcurrentHashMap<>();

    public CrateService(
            JavaPlugin plugin,
            CrateConfig config,
            SqliteCrateStorage storage,
            EconomyHook economy,
            MessageUtil messages
    ) {
        this.plugin = plugin;
        this.config = config;
        this.storage = storage;
        this.economy = economy;
        this.messages = messages;
        this.pdcKeyId = new NamespacedKey(plugin, "crate_key_id");
    }

    public ItemStack createPhysicalKey(CrateDefinition crate, int amount) {
        int clamped = Math.max(1, Math.min(amount, crate.keyMaterial().getMaxStackSize()));
        ItemStack stack = new ItemStack(crate.keyMaterial(), clamped);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.parseGui(crate.keyName()));
            List<Component> lore = new ArrayList<>();
            for (String line : crate.keyLore()) {
                lore.add(messages.parseGui(line));
            }
            meta.lore(lore);
            meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            meta.getPersistentDataContainer().set(pdcKeyId, PersistentDataType.STRING, crate.id());
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /**
     * Reads the unforgeable PDC crate key ID from an ItemStack, or null if not a genuine key.
     */
    public String readPhysicalKeyCrateId(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(pdcKeyId, PersistentDataType.STRING);
    }

    public void givePhysicalKeys(Player target, CrateDefinition crate, int amount) {
        int remaining = amount;
        int maxStack = crate.keyMaterial().getMaxStackSize();
        while (remaining > 0) {
            int batch = Math.min(remaining, maxStack);
            ItemStack keyStack = createPhysicalKey(crate, batch);
            Map<Integer, ItemStack> overflow = target.getInventory().addItem(keyStack);
            for (ItemStack drop : overflow.values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), drop);
            }
            remaining -= batch;
        }
    }

    public void openPreviewGui(Player player, CrateDefinition crate) {
        int rows = Math.max(3, Math.min(6, ((crate.rewards().size() - 1) / 9) + 2));
        PreviewHolder holder = new PreviewHolder();
        Inventory inv = Bukkit.createInventory(holder, rows * 9,
                messages.parseGui("&8Preview: " + crate.displayName()));
        holder.setInventory(inv);

        ItemStack filler = makeIcon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        int slot = 0;
        for (CrateReward reward : crate.rewards()) {
            if (slot >= inv.getSize()) {
                break;
            }
            inv.setItem(slot++, buildRewardIcon(crate, reward, true));
        }
        player.openInventory(inv);
    }

    /**
     * Attempts to consume 1 key (physical key in main hand first, else virtual key from SQLite)
     * and opens the crate (animated GUI or instant).
     */
    public boolean tryOpenCrate(Player player, CrateDefinition crate) {
        if (activeSpins.containsKey(player.getUniqueId())) {
            messages.send(player, "already-spinning");
            return false;
        }

        // 1. Try physical key in main hand
        boolean consumed = false;
        ItemStack inHand = player.getInventory().getItemInMainHand();
        String handCrateId = readPhysicalKeyCrateId(inHand);
        if (crate.id().equalsIgnoreCase(handCrateId) && inHand.getAmount() >= 1) {
            if (inHand.getAmount() == 1) {
                player.getInventory().setItemInMainHand(null);
            } else {
                inHand.setAmount(inHand.getAmount() - 1);
            }
            consumed = true;
        }

        // 2. Fallback to virtual key in SQLite
        if (!consumed) {
            consumed = storage.consumeVirtualKey(player.getUniqueId(), crate.id());
        }

        if (!consumed) {
            messages.send(player, "no-key", Map.of("crate", crate.displayName()));
            return false;
        }

        CrateReward winner = crate.roll(random);
        if (!config.isAnimationEnabled()) {
            deliverReward(player, crate, winner);
            return true;
        }

        startSpinAnimation(player, crate, winner);
        return true;
    }

    private void startSpinAnimation(Player player, CrateDefinition crate, CrateReward winner) {
        SpinHolder holder = new SpinHolder(player.getUniqueId(), crate, winner);
        Inventory inv = Bukkit.createInventory(holder, 27, messages.parseGui("&8Opening " + crate.displayName()));
        holder.setInventory(inv);

        ItemStack border = makeIcon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        ItemStack pointer = makeIcon(Material.LIME_STAINED_GLASS_PANE, "&a&l▼ WINNING SLOT ▼", List.of());
        for (int i = 0; i < 9; i++) {
            inv.setItem(i, i == 4 ? pointer : border);
        }
        ItemStack bottomPointer = makeIcon(Material.LIME_STAINED_GLASS_PANE, "&a&l▲ WINNING SLOT ▲", List.of());
        for (int i = 18; i < 27; i++) {
            inv.setItem(i, i == 22 ? bottomPointer : border);
        }

        int totalSteps = config.getSpinSteps();
        List<CrateReward> reel = new ArrayList<>(totalSteps + 12);
        for (int i = 0; i < totalSteps + 12; i++) {
            reel.add(crate.roll(random));
        }
        // Center slot is index 4 within the 9-slot window (slots 9..17), so at step == totalSteps, reel[totalSteps + 4] == winner
        reel.set(totalSteps + 4, winner);

        renderReel(inv, crate, reel, 0);
        activeSpins.put(player.getUniqueId(), holder);
        player.openInventory(inv);

        final int[] step = {0};
        final int[] ticksUntilNext = {2};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline()) {
                finishSpin(holder, player, false);
                return;
            }
            if (--ticksUntilNext[0] > 0) {
                return;
            }
            step[0]++;
            renderReel(inv, crate, reel, step[0]);
            playSound(player, config.getSpinSound(), 0.7f, 1.0f + (step[0] / (float) totalSteps) * 0.5f);

            if (step[0] >= totalSteps) {
                finishSpin(holder, player, true);
                return;
            }
            // Decelerate smoothly near the end of the spin
            int remaining = totalSteps - step[0];
            if (remaining <= 3) {
                ticksUntilNext[0] = 6;
            } else if (remaining <= 7) {
                ticksUntilNext[0] = 4;
            } else {
                ticksUntilNext[0] = 2;
            }
        }, 2L, 1L);
        holder.setTask(task);
    }

    private void renderReel(Inventory inv, CrateDefinition crate, List<CrateReward> reel, int offset) {
        for (int i = 0; i < 9; i++) {
            CrateReward r = reel.get(offset + i);
            inv.setItem(9 + i, buildRewardIcon(crate, r, false));
        }
    }

    public void finishSpin(SpinHolder holder, Player player, boolean delayClose) {
        holder.cancelTask();
        activeSpins.remove(holder.getPlayerId(), holder);
        if (!holder.markGranted()) {
            return;
        }
        deliverReward(player, holder.getCrate(), holder.getWinner());
        if (delayClose && player.isOnline()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == holder) {
                    player.closeInventory();
                }
            }, 30L);
        }
    }

    public void finishAllActiveSpinsOnDisable() {
        for (SpinHolder holder : new ArrayList<>(activeSpins.values())) {
            Player player = Bukkit.getPlayer(holder.getPlayerId());
            holder.cancelTask();
            activeSpins.remove(holder.getPlayerId(), holder);
            if (player != null && player.isOnline() && holder.markGranted()) {
                deliverReward(player, holder.getCrate(), holder.getWinner());
                player.closeInventory();
            }
        }
    }

    public void deliverReward(Player player, CrateDefinition crate, CrateReward reward) {
        boolean dropped = false;
        if (reward.giveItem()) {
            ItemStack item = createRewardItemStack(reward);
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
            if (!overflow.isEmpty()) {
                dropped = true;
                for (ItemStack left : overflow.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), left);
                }
            }
        }
        if (reward.money() > 0.0) {
            economy.deposit(player, reward.money());
        }
        for (String cmd : reward.commands()) {
            String resolved = cmd.replace("{player}", player.getName());
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved);
        }

        playSound(player, config.getWinSound(), 1.0f, 1.0f);
        messages.send(player, "reward-won", Map.of(
                "reward", reward.displayName(),
                "crate", crate.displayName()
        ));
        if (dropped) {
            messages.send(player, "inventory-full-drop");
        }
        if (reward.broadcast()) {
            Bukkit.broadcast(messages.parse(messages.raw("reward-broadcast"), Map.of(
                    "player", player.getName(),
                    "reward", reward.displayName(),
                    "crate", crate.displayName()
            )));
        }
    }

    public DailyClaimResult claimDaily(Player player, long nowMs) {
        if (!config.isDailyEnabled()) {
            return new DailyClaimResult(false, true, 0L, 0, null);
        }
        DailyClaimRecord prev = storage.getDailyClaim(player.getUniqueId());
        int nextDay = 1;
        if (prev != null) {
            long elapsed = nowMs - prev.lastClaimMs();
            if (elapsed < config.getDailyCooldownMs()) {
                return new DailyClaimResult(false, false, config.getDailyCooldownMs() - elapsed, prev.streakDay(), null);
            }
            if (elapsed <= config.getDailyStreakResetMs()) {
                nextDay = (prev.streakDay() % config.getMaxDailyDay()) + 1;
            }
        }

        DailyRewardDay dayReward = config.getDailyDay(nextDay);
        if (dayReward == null) {
            return new DailyClaimResult(false, true, 0L, 0, null);
        }

        storage.saveDailyClaim(player.getUniqueId(), nowMs, nextDay);

        if (dayReward.money() > 0.0) {
            economy.deposit(player, dayReward.money());
        }
        if (dayReward.keyAmount() > 0 && dayReward.crateKeyId() != null && !dayReward.crateKeyId().isBlank()) {
            CrateDefinition crate = config.getCrate(dayReward.crateKeyId());
            if (crate != null) {
                storage.addVirtualKeys(player.getUniqueId(), crate.id(), dayReward.keyAmount());
            }
        }
        for (DailyItem item : dayReward.items()) {
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(new ItemStack(item.material(), item.amount()));
            for (ItemStack left : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), left);
            }
        }

        playSound(player, config.getWinSound(), 1.0f, 1.1f);
        return new DailyClaimResult(true, false, 0L, nextDay, dayReward);
    }

    public ItemStack createRewardItemStack(CrateReward reward) {
        ItemStack stack = new ItemStack(reward.material(), reward.amount());
        boolean hasCustomMeta = !reward.enchantments().isEmpty() || !reward.lore().isEmpty();
        if (hasCustomMeta) {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                meta.displayName(messages.parseGui(reward.displayName()));
                if (!reward.lore().isEmpty()) {
                    List<Component> lore = new ArrayList<>();
                    for (String line : reward.lore()) {
                        lore.add(messages.parseGui(line));
                    }
                    meta.lore(lore);
                }
                applyEnchantments(meta, reward.enchantments());
                stack.setItemMeta(meta);
            }
        }
        return stack;
    }

    private void applyEnchantments(ItemMeta meta, Map<String, Integer> enchantments) {
        for (Map.Entry<String, Integer> e : enchantments.entrySet()) {
            NamespacedKey key = NamespacedKey.fromString(e.getKey());
            if (key == null) {
                continue;
            }
            org.bukkit.enchantments.Enchantment ench = io.papermc.paper.registry.RegistryAccess.registryAccess()
                    .getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT)
                    .get(key);
            if (ench != null) {
                meta.addEnchant(ench, e.getValue(), true);
            }
        }
    }

    private ItemStack buildRewardIcon(CrateDefinition crate, CrateReward reward, boolean showChance) {
        ItemStack stack = new ItemStack(reward.material(), reward.amount());
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.parseGui(reward.displayName()));
            List<Component> lore = new ArrayList<>();
            for (String line : reward.lore()) {
                lore.add(messages.parseGui(line));
            }
            if (reward.money() > 0.0) {
                lore.add(messages.parseGui("&7Cash: &a$" + String.format(Locale.US, "%.2f", reward.money())));
            }
            if (showChance) {
                lore.add(messages.parseGui("&7Chance: &e" + String.format(Locale.US, "%.1f%%", crate.chancePercent(reward))));
            }
            if (!lore.isEmpty()) {
                meta.lore(lore);
            }
            applyEnchantments(meta, reward.enchantments());
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ItemStack makeIcon(Material material, String name, List<String> loreLines) {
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

    public static String formatDuration(long ms) {
        long totalSec = Math.max(1L, (ms + 999L) / 1000L);
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0) {
            return hours + "h " + mins + "m";
        }
        if (mins > 0) {
            return mins + "m " + secs + "s";
        }
        return secs + "s";
    }
}
