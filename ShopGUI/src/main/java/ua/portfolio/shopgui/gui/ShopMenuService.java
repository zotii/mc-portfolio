package ua.portfolio.shopgui.gui;

import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.shopgui.config.ShopConfig;
import ua.portfolio.shopgui.economy.EconomyHook;
import ua.portfolio.shopgui.util.MessageUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ShopMenuService {

    private final JavaPlugin plugin;
    private final ShopConfig shopConfig;
    private final EconomyHook economyHook;
    private final MessageUtil messageUtil;

    public ShopMenuService(
            JavaPlugin plugin,
            ShopConfig shopConfig,
            EconomyHook economyHook,
            MessageUtil messageUtil
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.shopConfig = Objects.requireNonNull(shopConfig, "shopConfig");
        this.economyHook = Objects.requireNonNull(economyHook, "economyHook");
        this.messageUtil = Objects.requireNonNull(messageUtil, "messageUtil");
    }

    public void openMainMenu(Player player) {
        if (shopConfig.categories().isEmpty()) {
            messageUtil.send(player, "no-categories");
            return;
        }

        ShopConfig.GuiSettings gui = shopConfig.gui();
        Map<Integer, String> slotToCategory = new LinkedHashMap<>();
        for (ShopConfig.ShopCategory category : shopConfig.categories()) {
            slotToCategory.put(category.slot(), category.id());
        }

        CategoryMenuHolder holder = new CategoryMenuHolder(shopConfig.generation(), slotToCategory);
        Inventory inventory = Bukkit.createInventory(holder, gui.mainSize(), messageUtil.parseGui(gui.mainTitle()));
        holder.setInventory(inventory);

        applyFiller(inventory, gui.filler());

        for (ShopConfig.ShopCategory category : shopConfig.categories()) {
            ItemStack icon = new ItemStack(category.icon(), 1);
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.displayName(messageUtil.parseGui(category.name()));
                meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
                icon.setItemMeta(meta);
            }
            inventory.setItem(category.slot(), icon);
        }

        player.openInventory(inventory);
    }

    public void openCategoryMenu(Player player, ShopConfig.ShopCategory category) {
        if (!category.permission().isBlank() && !player.hasPermission(category.permission())) {
            messageUtil.send(player, "category-no-permission", Map.of("{category}", category.displayNamePlain()));
            return;
        }

        ItemMenuHolder holder = new ItemMenuHolder(
                shopConfig.generation(),
                category.id(),
                category.backSlot(),
                category.itemsBySlot()
        );
        Inventory inventory = Bukkit.createInventory(holder, category.size(), messageUtil.parseGui(category.title()));
        holder.setInventory(inventory);

        applyFiller(inventory, shopConfig.gui().filler());

        for (ShopConfig.ShopItem item : category.items()) {
            inventory.setItem(item.slot(), createDisplayItem(item));
        }

        inventory.setItem(category.backSlot(), createBackButton(shopConfig.gui().backButton()));
        player.openInventory(inventory);
    }

    @SuppressWarnings("deprecation") // Vault 1.7 EconomyResponse contract
    public void handlePurchase(Player player, ShopConfig.ShopItem item) {
        if (!item.canBuy()) {
            return;
        }
        if (!economyHook.ensureHooked()) {
            messageUtil.send(player, "economy-unavailable");
            return;
        }

        double price = item.buyPrice();
        if (!economyHook.has(player, price)) {
            messageUtil.send(player, "insufficient-funds", Map.of(
                    "{price}", economyHook.format(price),
                    "{balance}", economyHook.format(economyHook.getBalance(player))
            ));
            return;
        }

        ItemStack reward = item.createRewardStack();
        if (!canFit(player.getInventory(), reward)) {
            messageUtil.send(player, "inventory-full", Map.of(
                    "{amount}", String.valueOf(item.amount()),
                    "{item}", item.displayNamePlain()
            ));
            return;
        }

        EconomyResponse withdrawResp = economyHook.withdraw(player, price);
        if (withdrawResp == null || !withdrawResp.transactionSuccess()) {
            String error = (withdrawResp != null && withdrawResp.errorMessage != null && !withdrawResp.errorMessage.isBlank())
                    ? withdrawResp.errorMessage
                    : "Transaction failed";
            messageUtil.send(player, "purchase-failed", Map.of("{error}", error));
            return;
        }

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(reward);
        if (!leftovers.isEmpty()) {
            int leftoverCount = leftovers.values().stream().mapToInt(ItemStack::getAmount).sum();
            int totalCount = item.amount();
            double refund = leftoverCount >= totalCount
                    ? price
                    : Math.round((price * ((double) leftoverCount / totalCount)) * 100.0) / 100.0;
            if (refund > 0.0) {
                EconomyResponse refundResp = economyHook.deposit(player, refund);
                if (refundResp == null || !refundResp.transactionSuccess()) {
                    plugin.getLogger().severe("Failed to refund " + refund + " to player " + player.getUniqueId()
                            + " for leftover " + item.id() + ": "
                            + (refundResp != null ? refundResp.errorMessage : "null response"));
                }
            }
            messageUtil.send(player, "inventory-full", Map.of(
                    "{amount}", String.valueOf(item.amount()),
                    "{item}", item.displayNamePlain()
            ));
            return;
        }

        messageUtil.send(player, "purchase-success", Map.of(
                "{amount}", String.valueOf(item.amount()),
                "{item}", item.displayNamePlain(),
                "{price}", economyHook.format(price),
                "{balance}", economyHook.format(economyHook.getBalance(player))
        ));
    }

    @SuppressWarnings("deprecation") // Vault 1.7 EconomyResponse contract
    public void handleSell(Player player, ShopConfig.ShopItem item) {
        if (!item.canSell()) {
            messageUtil.send(player, "sell-disabled");
            return;
        }
        if (!economyHook.ensureHooked()) {
            messageUtil.send(player, "economy-unavailable");
            return;
        }

        PlayerInventory inventory = player.getInventory();
        ItemStack template = item.createSingleTemplate();
        int available = countMatchingStorageItems(inventory, template);
        if (available < item.amount()) {
            messageUtil.send(player, "sell-missing-items", Map.of(
                    "{amount}", String.valueOf(item.amount()),
                    "{item}", item.displayNamePlain()
            ));
            return;
        }

        Map<Integer, ItemStack> rollbackSnapshot = removeMatchingStorageItems(inventory, template, item.amount());
        EconomyResponse depositResp = economyHook.deposit(player, item.sellPrice());
        if (depositResp == null || !depositResp.transactionSuccess()) {
            for (Map.Entry<Integer, ItemStack> entry : rollbackSnapshot.entrySet()) {
                inventory.setItem(entry.getKey(), entry.getValue());
            }
            String error = (depositResp != null && depositResp.errorMessage != null && !depositResp.errorMessage.isBlank())
                    ? depositResp.errorMessage
                    : "Transaction failed";
            messageUtil.send(player, "sell-failed", Map.of("{error}", error));
            return;
        }

        messageUtil.send(player, "sell-success", Map.of(
                "{amount}", String.valueOf(item.amount()),
                "{item}", item.displayNamePlain(),
                "{price}", economyHook.format(item.sellPrice()),
                "{balance}", economyHook.format(economyHook.getBalance(player))
        ));
    }

    public boolean canFit(PlayerInventory inventory, ItemStack itemToAdd) {
        int remaining = itemToAdd.getAmount();
        int maxStack = itemToAdd.getMaxStackSize();
        for (ItemStack slot : inventory.getStorageContents()) {
            if (slot == null || slot.getType().isAir()) {
                remaining -= maxStack;
            } else if (slot.isSimilar(itemToAdd) && slot.getAmount() < maxStack) {
                remaining -= (maxStack - slot.getAmount());
            }
            if (remaining <= 0) {
                return true;
            }
        }
        return false;
    }

    public void closeAllShopInventories(String messageKey) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            InventoryView view = player.getOpenInventory();
            Inventory topInventory = view != null ? view.getTopInventory() : null;
            if (topInventory != null && topInventory.getHolder() instanceof ShopHolder) {
                player.closeInventory();
                if (messageKey != null) {
                    messageUtil.send(player, messageKey);
                }
            }
        }
    }

    private int countMatchingStorageItems(PlayerInventory inventory, ItemStack template) {
        int count = 0;
        for (ItemStack slot : inventory.getStorageContents()) {
            if (slot != null && !slot.getType().isAir() && slot.isSimilar(template)) {
                count += slot.getAmount();
            }
        }
        return count;
    }

    private Map<Integer, ItemStack> removeMatchingStorageItems(
            PlayerInventory inventory,
            ItemStack template,
            int amountToRemove
    ) {
        ItemStack[] storage = inventory.getStorageContents();
        Map<Integer, ItemStack> snapshot = new LinkedHashMap<>();
        int remaining = amountToRemove;

        for (int i = 0; i < storage.length && remaining > 0; i++) {
            ItemStack slot = storage[i];
            if (slot == null || slot.getType().isAir() || !slot.isSimilar(template)) {
                continue;
            }
            snapshot.put(i, slot.clone());
            int slotAmount = slot.getAmount();
            if (slotAmount <= remaining) {
                remaining -= slotAmount;
                inventory.setItem(i, null);
            } else {
                ItemStack updated = slot.clone();
                updated.setAmount(slotAmount - remaining);
                inventory.setItem(i, updated);
                remaining = 0;
            }
        }
        return snapshot;
    }

    private void applyFiller(Inventory inventory, ShopConfig.FillerSettings filler) {
        if (!filler.enabled()) {
            return;
        }
        ItemStack fillerStack = new ItemStack(filler.material(), 1);
        ItemMeta meta = fillerStack.getItemMeta();
        if (meta != null) {
            String fillerName = filler.name() != null ? filler.name() : " ";
            if (fillerName.isBlank()) {
                meta.setHideTooltip(true);
            } else {
                meta.displayName(messageUtil.parseGui(fillerName));
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            fillerStack.setItemMeta(meta);
        }
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, fillerStack.clone());
        }
    }

    private ItemStack createDisplayItem(ShopConfig.ShopItem item) {
        ItemStack display = new ItemStack(item.material(), item.amount());
        ItemMeta meta = display.getItemMeta();
        if (meta != null) {
            if (item.name() != null && !item.name().isBlank()) {
                meta.displayName(messageUtil.parseGui(item.name()));
            }
            List<Component> lore = new ArrayList<>();
            for (String line : item.lore()) {
                lore.add(messageUtil.parseGui(line));
            }
            if (item.canBuy()) {
                String buyTemplate = messageUtil.getRaw("gui-buy-lore", "&7Left-click to buy &e{amount}x &7for &a{price}");
                lore.add(messageUtil.parseGui(buyTemplate, Map.of(
                        "{amount}", String.valueOf(item.amount()),
                        "{price}", economyHook.format(item.buyPrice())
                )));
            }
            if (item.canSell()) {
                String sellTemplate = messageUtil.getRaw("gui-sell-lore", "&7Right-click to sell &e{amount}x &7for &6{price}");
                lore.add(messageUtil.parseGui(sellTemplate, Map.of(
                        "{amount}", String.valueOf(item.amount()),
                        "{price}", economyHook.format(item.sellPrice())
                )));
            }
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            display.setItemMeta(meta);
        }
        return display;
    }

    private ItemStack createBackButton(ShopConfig.BackButtonSettings backButton) {
        ItemStack stack = new ItemStack(backButton.material(), 1);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(messageUtil.parseGui(backButton.name()));
            List<Component> lore = new ArrayList<>();
            for (String line : backButton.lore()) {
                lore.add(messageUtil.parseGui(line));
            }
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
