package ua.portfolio.simpleauction.service;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import ua.portfolio.simpleauction.config.AuctionConfig;
import ua.portfolio.simpleauction.economy.EconomyHook;
import ua.portfolio.simpleauction.model.AuctionModels.AuctionListing;
import ua.portfolio.simpleauction.model.AuctionModels.ClaimBinEntry;
import ua.portfolio.simpleauction.model.AuctionModels.SortMode;
import ua.portfolio.simpleauction.storage.SqliteAuctionStorage;
import ua.portfolio.simpleauction.util.MessageUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Core Auction House logic: price parsing, listing creation, paginated/sortable/searchable market GUI,
 * confirmation screen, atomic anti-dupe purchasing with refund safety, cancellations, and paginated Claim Bin.
 */
public class AuctionService {

    public static final int PAGE_SIZE = 45;

    public sealed interface AuctionGuiHolder extends InventoryHolder
            permits MarketHolder, ConfirmHolder, MyListingsHolder, ClaimBinHolder {
    }

    public static final class MarketHolder implements AuctionGuiHolder {
        private final int page;
        private final SortMode sortMode;
        private final String searchQuery;
        private final Map<Integer, Long> slotToListingId = new HashMap<>();
        private Inventory inventory;

        MarketHolder(int page, SortMode sortMode, String searchQuery) {
            this.page = page;
            this.sortMode = sortMode;
            this.searchQuery = searchQuery;
        }

        public int getPage() { return page; }
        public SortMode getSortMode() { return sortMode; }
        public String getSearchQuery() { return searchQuery; }
        public Long getListingId(int slot) { return slotToListingId.get(slot); }
        void putSlot(int slot, long id) { slotToListingId.put(slot, id); }
        void setInventory(Inventory inv) { this.inventory = inv; }
        @Override public Inventory getInventory() { return inventory; }
    }

    public static final class ConfirmHolder implements AuctionGuiHolder {
        private final long listingId;
        private final int returnPage;
        private final SortMode returnSort;
        private final String returnSearch;
        private Inventory inventory;

        ConfirmHolder(long listingId, int returnPage, SortMode returnSort, String returnSearch) {
            this.listingId = listingId;
            this.returnPage = returnPage;
            this.returnSort = returnSort;
            this.returnSearch = returnSearch;
        }

        public long getListingId() { return listingId; }
        public int getReturnPage() { return returnPage; }
        public SortMode getReturnSort() { return returnSort; }
        public String getReturnSearch() { return returnSearch; }
        void setInventory(Inventory inv) { this.inventory = inv; }
        @Override public Inventory getInventory() { return inventory; }
    }

    public static final class MyListingsHolder implements AuctionGuiHolder {
        private final Map<Integer, Long> slotToListingId = new HashMap<>();
        private Inventory inventory;

        public Long getListingId(int slot) { return slotToListingId.get(slot); }
        void putSlot(int slot, long id) { slotToListingId.put(slot, id); }
        void setInventory(Inventory inv) { this.inventory = inv; }
        @Override public Inventory getInventory() { return inventory; }
    }

    public static final class ClaimBinHolder implements AuctionGuiHolder {
        private final int page;
        private final Map<Integer, Long> slotToEntryId = new HashMap<>();
        private Inventory inventory;

        ClaimBinHolder(int page) {
            this.page = page;
        }

        public int getPage() { return page; }
        public Long getEntryId(int slot) { return slotToEntryId.get(slot); }
        void putSlot(int slot, long id) { slotToEntryId.put(slot, id); }
        void setInventory(Inventory inv) { this.inventory = inv; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private final AuctionConfig config;
    private final SqliteAuctionStorage storage;
    private final EconomyHook economy;
    private final MessageUtil messages;

    public AuctionService(AuctionConfig config, SqliteAuctionStorage storage, EconomyHook economy, MessageUtil messages) {
        this.config = config;
        this.storage = storage;
        this.economy = economy;
        this.messages = messages;
    }

    public long parsePriceCents(String raw) {
        if (raw == null || raw.isBlank()) {
            return -1L;
        }
        BigDecimal bd;
        try {
            bd = new BigDecimal(raw.trim());
        } catch (NumberFormatException ex) {
            return -1L;
        }
        if (bd.signum() <= 0) {
            return -1L;
        }
        if ((long) bd.precision() - (long) bd.scale() > 15L || bd.scale() > 100) {
            return -1L;
        }
        try {
            BigDecimal norm = bd.stripTrailingZeros();
            if (norm.scale() > 2) {
                return -1L;
            }
            long cents = bd.movePointRight(2).longValueExact();
            if (cents < config.getMinPriceCents() || cents > config.getMaxPriceCents()) {
                return -1L;
            }
            return cents;
        } catch (ArithmeticException ex) {
            return -1L;
        }
    }

    public boolean createListingFromHand(Player player, String rawPrice) {
        if (!economy.isReady()) {
            messages.send(player, "economy-unavailable");
            return false;
        }
        ItemStack inHand = player.getInventory().getItemInMainHand();
        if (inHand == null || inHand.getType().isAir() || inHand.getAmount() <= 0) {
            messages.send(player, "hold-item");
            return false;
        }
        if (config.isBlacklisted(inHand.getType())) {
            messages.send(player, "item-blacklisted", Map.of("item", inHand.getType().name()));
            return false;
        }
        long priceCents = parsePriceCents(rawPrice);
        if (priceCents < 0L) {
            messages.send(player, "invalid-price", Map.of(
                    "min", config.formatCents(config.getMinPriceCents()),
                    "max", config.formatCents(config.getMaxPriceCents())
            ));
            return false;
        }

        long now = System.currentTimeMillis();
        int current = storage.countActiveListingsForSeller(player.getUniqueId(), now);
        int maxAllowed = config.resolveMaxListings(player);
        if (current >= maxAllowed) {
            messages.send(player, "limit-reached", Map.of(
                    "current", String.valueOf(current),
                    "max", String.valueOf(maxAllowed)
            ));
            return false;
        }

        long listingTaxCents = Math.round(priceCents * (config.getListingTaxPercent() / 100.0));
        if (listingTaxCents > 0L) {
            if (!economy.has(player, listingTaxCents / 100.0)) {
                messages.send(player, "cannot-afford-tax", Map.of("tax", config.formatCents(listingTaxCents)));
                return false;
            }
            if (!economy.withdraw(player, listingTaxCents / 100.0)) {
                messages.send(player, "cannot-afford-tax", Map.of("tax", config.formatCents(listingTaxCents)));
                return false;
            }
        }

        ItemStack copy = inHand.clone();
        byte[] bytes = copy.serializeAsBytes();
        long expires = now + config.getListingDurationMs();
        long id = storage.createListing(player.getUniqueId(), player.getName(), priceCents, bytes, now, expires);
        if (id < 0L) {
            if (listingTaxCents > 0L) {
                economy.deposit(player, listingTaxCents / 100.0);
            }
            return false;
        }

        player.getInventory().setItemInMainHand(null);
        messages.send(player, "listed-success", Map.of(
                "amount", String.valueOf(copy.getAmount()),
                "item", copy.getType().name(),
                "price", config.formatCents(priceCents),
                "tax", config.formatCents(listingTaxCents)
        ));
        return true;
    }

    public void openMarket(Player player, int page, SortMode sortMode) {
        openMarket(player, page, sortMode, null);
    }

    public void openMarket(Player player, int page, SortMode sortMode, String searchQuery) {
        long now = System.currentTimeMillis();
        String normQuery = (searchQuery != null && !searchQuery.isBlank()) ? searchQuery.trim() : null;

        List<AuctionListing> rows;
        int total;
        int safePage;
        int pages;

        if (normQuery == null) {
            total = storage.countAllActiveListings(now);
            pages = Math.max(1, (int) Math.ceil(total / (double) PAGE_SIZE));
            safePage = Math.max(1, Math.min(page, pages));
            rows = storage.getActiveListings(sortMode, now, PAGE_SIZE, (safePage - 1) * PAGE_SIZE);
        } else {
            List<AuctionListing> filtered = filterListings(storage.getAllActiveListings(sortMode, now), normQuery);
            total = filtered.size();
            pages = Math.max(1, (int) Math.ceil(total / (double) PAGE_SIZE));
            safePage = Math.max(1, Math.min(page, pages));
            int from = (safePage - 1) * PAGE_SIZE;
            int to = Math.min(total, from + PAGE_SIZE);
            rows = from < to ? filtered.subList(from, to) : List.of();
        }

        MarketHolder holder = new MarketHolder(safePage, sortMode, normQuery);
        String baseTitle = config.getMarketTitle()
                .replace("{page}", String.valueOf(safePage))
                .replace("{pages}", String.valueOf(pages));
        String title = normQuery != null ? baseTitle + " &8[" + normQuery + "]" : baseTitle;
        Inventory inv = Bukkit.createInventory(holder, 54, messages.parseGui(title));
        holder.setInventory(inv);

        int slot = 0;
        for (AuctionListing listing : rows) {
            if (slot >= PAGE_SIZE) {
                break;
            }
            ItemStack icon = decorateListingIcon(listing, now, false);
            if (icon == null) {
                continue; // Skip corrupt BLOB gracefully without crashing the market
            }
            inv.setItem(slot, icon);
            holder.putSlot(slot, listing.id());
            slot++;
        }

        ItemStack bar = makeIcon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, bar);
        }
        if (safePage > 1) {
            inv.setItem(45, makeIcon(Material.ARROW, "&e◄ Previous Page", List.of("&7Go to page " + (safePage - 1))));
        }
        inv.setItem(47, makeIcon(Material.CHEST, "&eYour Listings", List.of("&7View or cancel your active items")));
        inv.setItem(49, makeIcon(Material.HOPPER, "&6Sort: &f" + sortMode.getLabel(), List.of("&7Click to cycle sort order")));
        if (normQuery != null) {
            inv.setItem(50, makeIcon(Material.BARRIER, "&cClear Search", List.of("&7Filter: &f" + normQuery, "&7Click to show all listings")));
        }
        inv.setItem(51, makeIcon(Material.ENDER_CHEST, "&bClaim Bin", List.of("&7Recover expired or unclaimed items")));
        if (safePage < pages) {
            inv.setItem(53, makeIcon(Material.ARROW, "&eNext Page ►", List.of("&7Go to page " + (safePage + 1))));
        }

        player.openInventory(inv);
    }

    public static List<AuctionListing> filterListings(List<AuctionListing> source, String query) {
        String needle = query.toLowerCase(Locale.ROOT);
        List<AuctionListing> matches = new ArrayList<>();
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        for (AuctionListing listing : source) {
            if (listing.sellerName().toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(listing);
                continue;
            }
            ItemStack item = listing.deserializeItem();
            if (item == null) {
                continue;
            }
            String matName = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
            if (matName.contains(needle) || item.getType().name().toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(listing);
                continue;
            }
            ItemMeta meta = item.getItemMeta();
            if (meta != null && meta.hasDisplayName() && meta.displayName() != null) {
                String customName = plain.serialize(meta.displayName()).toLowerCase(Locale.ROOT);
                if (customName.contains(needle)) {
                    matches.add(listing);
                }
            }
        }
        return matches;
    }

    public void openConfirmMenu(Player player, long listingId, int returnPage, SortMode returnSort) {
        openConfirmMenu(player, listingId, returnPage, returnSort, null);
    }

    public void openConfirmMenu(Player player, long listingId, int returnPage, SortMode returnSort, String returnSearch) {
        long now = System.currentTimeMillis();
        AuctionListing listing = storage.getActiveListingById(listingId, now);
        if (listing == null) {
            messages.send(player, "already-sold");
            openMarket(player, returnPage, returnSort, returnSearch);
            return;
        }
        if (listing.sellerUuid().equals(player.getUniqueId())) {
            messages.send(player, "cannot-buy-own");
            return;
        }
        ItemStack decorated = decorateListingIcon(listing, now, false);
        if (decorated == null) {
            messages.send(player, "already-sold");
            openMarket(player, returnPage, returnSort, returnSearch);
            return;
        }

        ConfirmHolder holder = new ConfirmHolder(listingId, returnPage, returnSort, returnSearch);
        Inventory inv = Bukkit.createInventory(holder, 27, messages.parseGui(config.getConfirmTitle()));
        holder.setInventory(inv);

        ItemStack filler = makeIcon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) {
            inv.setItem(i, filler);
        }
        inv.setItem(11, makeIcon(Material.LIME_WOOL, "&a&lCONFIRM PURCHASE",
                List.of("&7Pay &e" + config.formatCents(listing.priceCents()), "&7Seller: &f" + listing.sellerName())));
        inv.setItem(13, decorated);
        inv.setItem(15, makeIcon(Material.RED_WOOL, "&c&lCANCEL", List.of("&7Return to Auction House")));

        player.openInventory(inv);
    }

    public boolean executePurchase(Player buyer, long listingId) {
        if (!economy.isReady()) {
            messages.send(buyer, "economy-unavailable");
            return false;
        }
        long now = System.currentTimeMillis();
        AuctionListing pre = storage.getActiveListingById(listingId, now);
        if (pre == null) {
            messages.send(buyer, "already-sold");
            return false;
        }
        if (pre.sellerUuid().equals(buyer.getUniqueId())) {
            messages.send(buyer, "cannot-buy-own");
            return false;
        }
        if (!economy.has(buyer, pre.priceDouble())) {
            messages.send(buyer, "not-enough-money", Map.of("price", config.formatCents(pre.priceCents())));
            return false;
        }

        // Atomic DB claim: ONLY ONE buyer can ever transition ACTIVE -> SOLD
        AuctionListing claimed = storage.claimListingForPurchase(listingId, now);
        if (claimed == null) {
            messages.send(buyer, "already-sold");
            return false;
        }

        ItemStack item = claimed.deserializeItem();
        if (item == null) {
            storage.rollbackListingToActive(claimed);
            messages.send(buyer, "already-sold");
            return false;
        }

        if (!economy.withdraw(buyer, claimed.priceDouble())) {
            storage.rollbackListingToActive(claimed);
            messages.send(buyer, "not-enough-money", Map.of("price", config.formatCents(claimed.priceCents())));
            return false;
        }

        long salesTaxCents = Math.round(claimed.priceCents() * (config.getSalesTaxPercent() / 100.0));
        long sellerPayoutCents = Math.max(0L, claimed.priceCents() - salesTaxCents);
        OfflinePlayer seller = Bukkit.getOfflinePlayer(claimed.sellerUuid());
        if (sellerPayoutCents > 0L) {
            boolean paidSeller = economy.deposit(seller, sellerPayoutCents / 100.0);
            if (!paidSeller) {
                // Refund buyer and restore listing so neither player loses money or items
                economy.deposit(buyer, claimed.priceDouble());
                storage.rollbackListingToActive(claimed);
                messages.send(buyer, "deposit-failed");
                return false;
            }
        }

        Map<Integer, ItemStack> overflow = buyer.getInventory().addItem(item.clone());
        if (!overflow.isEmpty()) {
            for (ItemStack left : overflow.values()) {
                storage.addToClaimBin(buyer.getUniqueId(), left.serializeAsBytes(), "INVENTORY_FULL", now);
            }
            messages.send(buyer, "bought-to-claimbin");
        }

        messages.send(buyer, "bought-success", Map.of(
                "amount", String.valueOf(item.getAmount()),
                "item", item.getType().name(),
                "price", config.formatCents(claimed.priceCents())
        ));
        Player onlineSeller = Bukkit.getPlayer(claimed.sellerUuid());
        if (onlineSeller != null && onlineSeller.isOnline()) {
            messages.send(onlineSeller, "seller-sold-notify", Map.of(
                    "buyer", buyer.getName(),
                    "amount", String.valueOf(item.getAmount()),
                    "item", item.getType().name(),
                    "payout", config.formatCents(sellerPayoutCents)
            ));
        }
        return true;
    }

    public void openMyListings(Player player) {
        long now = System.currentTimeMillis();
        MyListingsHolder holder = new MyListingsHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, messages.parseGui(config.getMyListingsTitle()));
        holder.setInventory(inv);

        List<AuctionListing> mine = storage.getSellerActiveListings(player.getUniqueId(), now);
        int slot = 0;
        for (AuctionListing l : mine) {
            if (slot >= PAGE_SIZE) {
                break;
            }
            ItemStack icon = decorateListingIcon(l, now, true);
            if (icon == null) {
                continue;
            }
            inv.setItem(slot, icon);
            holder.putSlot(slot, l.id());
            slot++;
        }
        ItemStack bar = makeIcon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, bar);
        }
        inv.setItem(49, makeIcon(Material.ARROW, "&c◄ Back to Auction House", List.of()));
        player.openInventory(inv);
    }

    public boolean cancelListing(Player player, long listingId) {
        AuctionListing cancelled = storage.cancelListingAtomically(
                listingId, player.getUniqueId(), player.hasPermission("simpleauction.admin"));
        if (cancelled == null) {
            messages.send(player, "already-sold");
            return false;
        }
        long now = System.currentTimeMillis();
        // If an admin cancels another player's listing, ALWAYS route to the original seller's Claim Bin!
        if (!cancelled.sellerUuid().equals(player.getUniqueId())) {
            storage.addToClaimBin(cancelled.sellerUuid(), cancelled.itemBytes(), "ADMIN_CANCELLED", now);
            messages.send(player, "admin-cancelled-to-bin", Map.of("seller", cancelled.sellerName()));
            return true;
        }

        ItemStack item = cancelled.deserializeItem();
        if (item == null) {
            messages.send(player, "listing-cancelled");
            return true;
        }
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
        if (!overflow.isEmpty()) {
            for (ItemStack left : overflow.values()) {
                storage.addToClaimBin(cancelled.sellerUuid(), left.serializeAsBytes(), "CANCELLED", now);
            }
        }
        messages.send(player, "listing-cancelled");
        return true;
    }

    public void openClaimBin(Player player) {
        openClaimBin(player, 1);
    }

    public void openClaimBin(Player player, int page) {
        int total = storage.countClaimBinForOwner(player.getUniqueId());
        int pages = Math.max(1, (int) Math.ceil(total / (double) PAGE_SIZE));
        int safePage = Math.max(1, Math.min(page, pages));

        ClaimBinHolder holder = new ClaimBinHolder(safePage);
        String title = pages > 1
                ? config.getClaimBinTitle() + " &8(" + safePage + "/" + pages + ")"
                : config.getClaimBinTitle();
        Inventory inv = Bukkit.createInventory(holder, 54, messages.parseGui(title));
        holder.setInventory(inv);

        List<ClaimBinEntry> entries = storage.getClaimBin(player.getUniqueId(), PAGE_SIZE, (safePage - 1) * PAGE_SIZE);
        int slot = 0;
        for (ClaimBinEntry e : entries) {
            if (slot >= PAGE_SIZE) {
                break;
            }
            ItemStack display = e.deserializeItem();
            if (display == null) {
                continue;
            }
            ItemMeta meta = display.getItemMeta();
            if (meta != null) {
                List<Component> lore = meta.hasLore() && meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
                lore.add(Component.empty());
                lore.add(messages.parseGui("&7Reason: &f" + e.reason()));
                lore.add(messages.parseGui("&a► Click to claim into inventory"));
                meta.lore(lore);
                display.setItemMeta(meta);
            }
            inv.setItem(slot, display);
            holder.putSlot(slot, e.id());
            slot++;
        }
        ItemStack bar = makeIcon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, bar);
        }
        if (safePage > 1) {
            inv.setItem(45, makeIcon(Material.ARROW, "&e◄ Previous Page", List.of("&7Go to page " + (safePage - 1))));
        }
        inv.setItem(49, makeIcon(Material.ARROW, "&c◄ Back to Auction House", List.of()));
        if (safePage < pages) {
            inv.setItem(53, makeIcon(Material.ARROW, "&eNext Page ►", List.of("&7Go to page " + (safePage + 1))));
        }
        player.openInventory(inv);
    }

    public boolean claimFromBin(Player player, long entryId) {
        if (player.getInventory().firstEmpty() == -1) {
            messages.send(player, "inventory-full");
            return false;
        }
        ClaimBinEntry entry = storage.takeClaimBinItemAtomically(entryId, player.getUniqueId());
        if (entry == null) {
            return false;
        }
        ItemStack item = entry.deserializeItem();
        if (item == null) {
            return false;
        }
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
        if (!overflow.isEmpty()) {
            for (ItemStack left : overflow.values()) {
                storage.addToClaimBin(player.getUniqueId(), left.serializeAsBytes(), entry.reason(), System.currentTimeMillis());
            }
            messages.send(player, "inventory-full");
            return false;
        }
        messages.send(player, "item-claimed", Map.of(
                "amount", String.valueOf(item.getAmount()),
                "item", item.getType().name()
        ));
        return true;
    }

    private ItemStack decorateListingIcon(AuctionListing listing, long nowMs, boolean isOwnCancelView) {
        ItemStack display = listing.deserializeItem();
        if (display == null) {
            return null;
        }
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            List<Component> lore = meta.hasLore() && meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.add(Component.empty());
            lore.add(messages.parseGui("&7Seller: &f" + listing.sellerName()));
            lore.add(messages.parseGui("&7Price: &e" + config.formatCents(listing.priceCents())));
            lore.add(messages.parseGui("&7Expires in: &b" + formatRemaining(listing.expiresMs() - nowMs)));
            lore.add(messages.parseGui(isOwnCancelView ? "&c► Click to cancel & reclaim" : "&a► Click to purchase"));
            meta.lore(lore);
            display.setItemMeta(meta);
        }
        return display;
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

    private static String formatRemaining(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long hours = sec / 3600L;
        long mins = (sec % 3600L) / 60L;
        return hours + "h " + mins + "m";
    }
}
