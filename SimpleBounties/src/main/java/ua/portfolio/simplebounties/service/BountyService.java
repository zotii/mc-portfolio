package ua.portfolio.simplebounties.service;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import ua.portfolio.simplebounties.SimpleBountiesPlugin;
import ua.portfolio.simplebounties.model.BountyModels.BountyEntry;
import ua.portfolio.simplebounties.model.BountyModels.HunterStats;
import ua.portfolio.simplebounties.model.BountyModels.SortMode;
import ua.portfolio.simplebounties.storage.SqliteBountyStorage;
import ua.portfolio.simplebounties.util.MessageUtil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Core bounty placement, PvP kill claim, anti-farm validation, expiry sweep, and GUI board logic.
 */
public final class BountyService {

    private static final int GUI_SIZE = 54;
    private static final int ITEMS_PER_PAGE = 45;
    public static final int SLOT_PREV = 45;
    public static final int SLOT_INFO = 49;
    public static final int SLOT_SORT = 50;
    public static final int SLOT_NEXT = 53;

    private final SimpleBountiesPlugin plugin;
    private final SqliteBountyStorage storage;
    private final VaultBridge vault;
    private final MessageUtil messages;
    private final ConcurrentHashMap<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    private volatile String currencySymbol = "$";
    private volatile long minBountyCents = 5000L;
    private volatile long maxBountyCents = 100_000_000L;
    private volatile double creationTaxPercent = 5.0d;
    private volatile double claimTaxPercent = 0.0d;
    private volatile long expiryMillis = TimeUnit.HOURS.toMillis(168);
    private volatile long cooldownMillis = TimeUnit.SECONDS.toMillis(30);
    private volatile boolean antiFarmSameIp = true;
    private volatile boolean dropVictimHead = true;
    private volatile boolean broadcastSet = true;
    private volatile boolean broadcastClaim = true;
    private volatile String guiTitleTemplate = "<dark_gray><bold>Bounty Board</bold> <gray>(Page {page})</gray>";
    private volatile String soundSet = "entity.player.levelup";
    private volatile String soundClaim = "entity.player.levelup";
    private volatile String soundClick = "ui.button.click";

    public BountyService(
            SimpleBountiesPlugin plugin,
            SqliteBountyStorage storage,
            VaultBridge vault,
            MessageUtil messages
    ) {
        this.plugin = plugin;
        this.storage = storage;
        this.vault = vault;
        this.messages = messages;
        reloadConfig();
    }

    public void reloadConfig() {
        FileConfiguration cfg = plugin.getConfig();
        this.currencySymbol = cfg.getString("currency-symbol", "$");
        this.minBountyCents = Math.max(1L, toCentsOrDefault(cfg.getDouble("min-bounty", 50.0d), 5000L));
        this.maxBountyCents = Math.max(minBountyCents, toCentsOrDefault(cfg.getDouble("max-bounty", 1000000.0d), 100_000_000L));
        this.creationTaxPercent = Math.max(0.0d, Math.min(100.0d, cfg.getDouble("creation-tax-percent", 5.0d)));
        this.claimTaxPercent = Math.max(0.0d, Math.min(100.0d, cfg.getDouble("claim-tax-percent", 0.0d)));
        long hours = Math.max(1L, cfg.getLong("expiry-hours", 168L));
        this.expiryMillis = TimeUnit.HOURS.toMillis(hours);
        long cdSec = Math.max(0L, cfg.getLong("set-cooldown-seconds", 30L));
        this.cooldownMillis = TimeUnit.SECONDS.toMillis(cdSec);
        this.antiFarmSameIp = cfg.getBoolean("anti-farm-same-ip", true);
        this.dropVictimHead = cfg.getBoolean("drop-victim-head", true);
        this.broadcastSet = cfg.getBoolean("broadcast-set", true);
        this.broadcastClaim = cfg.getBoolean("broadcast-claim", true);
        this.guiTitleTemplate = cfg.getString("gui-title", "<dark_gray><bold>Bounty Board</bold> <gray>(Page {page})</gray>");
        this.soundSet = cfg.getString("sounds.bounty-set", "entity.player.levelup");
        this.soundClaim = cfg.getString("sounds.bounty-claim", "entity.player.levelup");
        this.soundClick = cfg.getString("sounds.gui-click", "ui.button.click");
    }

    public boolean setBounty(Player setter, OfflinePlayer target, String rawAmount) {
        if (!vault.isReady()) {
            messages.send(setter, "economy-unavailable");
            return false;
        }
        if (target == null || target.getUniqueId() == null) {
            messages.send(setter, "invalid-player", Map.of("target", "Unknown"));
            return false;
        }
        if (target.getUniqueId().equals(setter.getUniqueId())) {
            messages.send(setter, "cannot-bounty-self");
            return false;
        }

        long amountCents = parsePositiveCents(rawAmount);
        if (amountCents <= 0L) {
            messages.send(setter, "invalid-amount");
            return false;
        }
        if (amountCents < minBountyCents) {
            messages.send(setter, "amount-below-min", Map.of("amount", formatMoney(minBountyCents)));
            return false;
        }

        long now = System.currentTimeMillis();
        if (cooldownMillis > 0L) {
            Long lastUsed = cooldowns.get(setter.getUniqueId());
            if (lastUsed != null && (now - lastUsed) < cooldownMillis) {
                long remainSec = Math.max(1L, TimeUnit.MILLISECONDS.toSeconds(cooldownMillis - (now - lastUsed)) + 1L);
                messages.send(setter, "cooldown-active", Map.of("seconds", String.valueOf(remainSec)));
                return false;
            }
        }

        BountyEntry existing = storage.getBounty(target.getUniqueId(), now);
        long currentTotal = existing == null ? 0L : existing.totalCents();
        if (amountCents > maxBountyCents - currentTotal) {
            messages.send(setter, "amount-above-max", Map.of("amount", formatMoney(maxBountyCents)));
            return false;
        }

        long taxCents = Math.round(amountCents * (creationTaxPercent / 100.0d));
        long totalChargeCents = amountCents > Long.MAX_VALUE - taxCents ? -1L : amountCents + taxCents;
        if (totalChargeCents <= 0L) {
            messages.send(setter, "invalid-amount");
            return false;
        }

        if (!vault.has(setter, totalChargeCents) || !vault.withdraw(setter, totalChargeCents)) {
            messages.send(setter, "not-enough-money", Map.of(
                    "total", formatMoney(totalChargeCents),
                    "tax", formatMoney(taxCents)
            ));
            return false;
        }

        String targetName = target.getName() != null ? target.getName() : target.getUniqueId().toString().substring(0, 8);
        BountyEntry updated = storage.addBounty(
                target.getUniqueId(),
                targetName,
                amountCents,
                now,
                now + expiryMillis,
                maxBountyCents
        );
        if (updated == null) {
            // Rollback Vault withdrawal if race exceeded maxBountyCents
            vault.deposit(setter, totalChargeCents);
            messages.send(setter, "amount-above-max", Map.of("amount", formatMoney(maxBountyCents)));
            return false;
        }

        cooldowns.put(setter.getUniqueId(), now);
        playSound(setter, soundSet);

        Map<String, String> placeholders = Map.of(
                "player", setter.getName(),
                "target", targetName,
                "amount", formatMoney(amountCents),
                "tax", formatMoney(taxCents),
                "total", formatMoney(updated.totalCents())
        );
        messages.send(setter, "bounty-placed-self", placeholders);
        if (broadcastSet) {
            messages.broadcast("bounty-placed-broadcast", placeholders);
        }
        return true;
    }

    public boolean handlePvpKill(Player victim, Player killer) {
        if (victim == null || killer == null || victim.getUniqueId().equals(killer.getUniqueId())) {
            return false;
        }
        long now = System.currentTimeMillis();
        BountyEntry active = storage.getBounty(victim.getUniqueId(), now);
        if (active == null) {
            return false;
        }

        if (antiFarmSameIp && isSameIp(victim, killer)) {
            messages.send(killer, "bounty-same-ip-blocked", Map.of("target", victim.getName()));
            return false;
        }

        BountyEntry claimed = storage.claimBountyAtomically(victim.getUniqueId(), now);
        if (claimed == null) {
            return false;
        }

        long claimTax = Math.round(claimed.totalCents() * (claimTaxPercent / 100.0d));
        long netPayout = Math.max(0L, claimed.totalCents() - claimTax);
        if (netPayout > 0L && (!vault.isReady() || !vault.deposit(killer, netPayout))) {
            storage.restoreBounty(claimed);
            plugin.getLogger().warning("Failed to deposit bounty payout to " + killer.getName() + "; bounty restored.");
            return false;
        }

        storage.recordHunterClaim(killer.getUniqueId(), killer.getName(), netPayout);
        playSound(killer, soundClaim);

        if (dropVictimHead) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta skullMeta) {
                skullMeta.setOwningPlayer(victim);
                skullMeta.displayName(messages.parseGui("<gold>" + victim.getName() + "'s Bounty Head</gold>"));
                skullMeta.lore(List.of(
                        messages.parseGui("<gray>Claimed by: <white>" + killer.getName() + "</white></gray>"),
                        messages.parseGui("<gray>Bounty Value: <green>" + formatMoney(netPayout) + "</green></gray>")
                ));
                head.setItemMeta(skullMeta);
            }
            victim.getWorld().dropItemNaturally(victim.getLocation(), head);
        }

        if (broadcastClaim) {
            messages.broadcast("bounty-claimed-broadcast", Map.of(
                    "killer", killer.getName(),
                    "target", victim.getName(),
                    "amount", formatMoney(netPayout)
            ));
        }
        return true;
    }

    public boolean removeBounty(CommandSender admin, OfflinePlayer target) {
        if (target == null || target.getUniqueId() == null) {
            messages.send(admin, "invalid-player", Map.of("target", "Unknown"));
            return false;
        }
        String name = target.getName() != null ? target.getName() : target.getUniqueId().toString().substring(0, 8);
        BountyEntry removed = storage.removeBounty(target.getUniqueId());
        if (removed == null) {
            messages.send(admin, "bounty-not-found", Map.of("target", name));
            return false;
        }
        messages.send(admin, "bounty-removed", Map.of(
                "target", removed.targetName(),
                "amount", formatMoney(removed.totalCents())
        ));
        return true;
    }

    public void checkBounty(CommandSender sender, OfflinePlayer target) {
        if (target == null || target.getUniqueId() == null) {
            messages.send(sender, "invalid-player", Map.of("target", "Unknown"));
            return;
        }
        String name = target.getName() != null ? target.getName() : target.getUniqueId().toString().substring(0, 8);
        BountyEntry entry = storage.getBounty(target.getUniqueId(), System.currentTimeMillis());
        if (entry == null) {
            messages.send(sender, "bounty-check-none", Map.of("target", name));
            return;
        }
        messages.send(sender, "bounty-check-active", Map.of(
                "target", entry.targetName(),
                "amount", formatMoney(entry.totalCents()),
                "count", String.valueOf(entry.contributors())
        ));
    }

    public void sendTopHunters(CommandSender sender) {
        List<HunterStats> top = storage.getTopHunters(10);
        if (top.isEmpty()) {
            messages.send(sender, "top-empty");
            return;
        }
        messages.send(sender, "top-header");
        for (int i = 0; i < top.size(); i++) {
            HunterStats stats = top.get(i);
            messages.sendUnprefixed(sender, "top-entry", Map.of(
                    "rank", String.valueOf(i + 1),
                    "player", stats.playerName(),
                    "amount", formatMoney(stats.totalEarnedCents()),
                    "count", String.valueOf(stats.claimedCount())
            ));
        }
    }

    public void sweepExpired() {
        storage.purgeExpired(System.currentTimeMillis());
    }

    public void openBountyGui(Player player, int requestedPage, SortMode sortMode) {
        long now = System.currentTimeMillis();
        List<BountyEntry> active = storage.getActiveBounties(sortMode, now);
        int totalPages = Math.max(1, (int) Math.ceil(active.size() / (double) ITEMS_PER_PAGE));
        int page = Math.max(1, Math.min(requestedPage, totalPages));

        BountyGuiHolder holder = new BountyGuiHolder(page, totalPages, sortMode);
        Component title = messages.parseGui(guiTitleTemplate, Map.of("page", String.valueOf(page)));
        Inventory inv = Bukkit.createInventory(holder, GUI_SIZE, title);
        holder.setInventory(inv);

        int start = (page - 1) * ITEMS_PER_PAGE;
        int end = Math.min(start + ITEMS_PER_PAGE, active.size());
        for (int i = start; i < end; i++) {
            BountyEntry entry = active.get(i);
            int slot = i - start;
            inv.setItem(slot, createBountyHeadItem(entry, now));
        }

        ItemStack filler = createFillerGlass();
        for (int slot = ITEMS_PER_PAGE; slot < GUI_SIZE; slot++) {
            inv.setItem(slot, filler);
        }

        if (page > 1) {
            inv.setItem(SLOT_PREV, createControlItem(
                    Material.ARROW,
                    "<yellow>Previous Page</yellow>",
                    List.of("<gray>Click to view page " + (page - 1) + "</gray>")
            ));
        }
        if (page < totalPages) {
            inv.setItem(SLOT_NEXT, createControlItem(
                    Material.ARROW,
                    "<yellow>Next Page</yellow>",
                    List.of("<gray>Click to view page " + (page + 1) + "</gray>")
            ));
        }

        String sortLabel = sortMode == SortMode.HIGHEST ? "Highest Bounty" : "Newest Updated";
        inv.setItem(SLOT_SORT, createControlItem(
                Material.HOPPER,
                "<aqua>Sort: " + sortLabel + "</aqua>",
                List.of("<gray>Click to toggle sorting</gray>")
        ));

        inv.setItem(SLOT_INFO, createControlItem(
                Material.BOOK,
                "<gold>Bounty Guide</gold>",
                List.of(
                        "<gray>Active Bounties: <white>" + active.size() + "</white></gray>",
                        "<gray>Place a bounty: <yellow>/bounty set <player> <amount></yellow></gray>",
                        "<gray>Kill a hunted player in PvP to claim!</gray>"
                )
        ));

        player.openInventory(inv);
    }

    public void playClickSound(Player player) {
        playSound(player, soundClick);
    }

    public String formatMoney(long cents) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.US);
        DecimalFormat df = new DecimalFormat("#,##0.00", symbols);
        return currencySymbol + df.format(cents / 100.0d);
    }

    public String formatPlainAmount(long cents) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.US);
        DecimalFormat df = new DecimalFormat("0.00", symbols);
        return df.format(cents / 100.0d);
    }

    public static long parsePositiveCents(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1L;
        }
        String cleaned = raw.trim();
        if (cleaned.indexOf('e') >= 0 || cleaned.indexOf('E') >= 0) {
            return -1L;
        }
        try {
            BigDecimal bd = new BigDecimal(cleaned);
            if (bd.signum() <= 0 || bd.scale() > 2) {
                return -1L;
            }
            BigDecimal scaled = bd.movePointRight(2);
            if (scaled.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) {
                return -1L;
            }
            return scaled.longValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            return -1L;
        }
    }

    private long toCentsOrDefault(double amount, long fallback) {
        if (!Double.isFinite(amount) || amount <= 0.0d) {
            return fallback;
        }
        try {
            BigDecimal bd = BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
            BigDecimal scaled = bd.movePointRight(2);
            if (scaled.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) {
                return fallback;
            }
            return scaled.longValueExact();
        } catch (ArithmeticException ex) {
            return fallback;
        }
    }

    private ItemStack createBountyHeadItem(BountyEntry entry, long nowMs) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            if (meta instanceof SkullMeta skullMeta) {
                skullMeta.setOwningPlayer(Bukkit.getOfflinePlayer(entry.targetUuid()));
            }
            long remainHours = Math.max(1L, TimeUnit.MILLISECONDS.toHours(entry.expiresMs() - nowMs));
            meta.displayName(messages.parseGui("<gold><bold>" + entry.targetName() + "</bold></gold>"));
            meta.lore(List.of(
                    messages.parseGui("<gray>Reward: <green>" + formatMoney(entry.totalCents()) + "</green></gray>"),
                    messages.parseGui("<gray>Contributors: <white>" + entry.contributors() + "</white></gray>"),
                    messages.parseGui("<gray>Expires in: <yellow>~" + remainHours + "h</yellow></gray>")
            ));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createControlItem(Material material, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(messages.parseGui(name));
            List<Component> lore = new ArrayList<>(loreLines.size());
            for (String line : loreLines) {
                lore.add(messages.parseGui(line));
            }
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createFillerGlass() {
        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            meta.setHideTooltip(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            pane.setItemMeta(meta);
        }
        return pane;
    }

    private boolean isSameIp(Player victim, Player killer) {
        InetSocketAddress vAddr = victim.getAddress();
        InetSocketAddress kAddr = killer.getAddress();
        if (vAddr == null || kAddr == null) {
            return false;
        }
        InetAddress vIp = vAddr.getAddress();
        InetAddress kIp = kAddr.getAddress();
        return vIp != null && vIp.equals(kIp);
    }

    private void playSound(Player player, String soundKey) {
        if (soundKey == null || soundKey.isBlank()) {
            return;
        }
        String normalized = soundKey.contains(":") ? soundKey : "minecraft:" + soundKey;
        NamespacedKey key = NamespacedKey.fromString(normalized.toLowerCase(Locale.ROOT));
        if (key == null) {
            return;
        }
        Sound sound = Registry.SOUND_EVENT.get(key);
        if (sound != null) {
            player.playSound(player.getLocation(), sound, 0.8f, 1.0f);
        }
    }

    public static final class BountyGuiHolder implements InventoryHolder {
        private final int page;
        private final int totalPages;
        private final SortMode sortMode;
        private Inventory inventory;

        public BountyGuiHolder(int page, int totalPages, SortMode sortMode) {
            this.page = page;
            this.totalPages = totalPages;
            this.sortMode = sortMode;
        }

        public int getPage() {
            return page;
        }

        public int getTotalPages() {
            return totalPages;
        }

        public SortMode getSortMode() {
            return sortMode;
        }

        public void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
