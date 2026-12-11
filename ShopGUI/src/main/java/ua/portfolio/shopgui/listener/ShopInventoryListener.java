package ua.portfolio.shopgui.listener;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.shopgui.config.ShopConfig;
import ua.portfolio.shopgui.economy.EconomyHook;
import ua.portfolio.shopgui.gui.CategoryMenuHolder;
import ua.portfolio.shopgui.gui.ItemMenuHolder;
import ua.portfolio.shopgui.gui.ShopHolder;
import ua.portfolio.shopgui.gui.ShopMenuService;
import ua.portfolio.shopgui.util.MessageUtil;

import java.util.Map;
import java.util.Objects;

public final class ShopInventoryListener implements Listener {

    private final JavaPlugin plugin;
    private final ShopConfig shopConfig;
    private final ShopMenuService menuService;
    private final EconomyHook economyHook;
    private final MessageUtil messageUtil;

    public ShopInventoryListener(
            JavaPlugin plugin,
            ShopConfig shopConfig,
            ShopMenuService menuService,
            EconomyHook economyHook,
            MessageUtil messageUtil
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.shopConfig = Objects.requireNonNull(shopConfig, "shopConfig");
        this.menuService = Objects.requireNonNull(menuService, "menuService");
        this.economyHook = Objects.requireNonNull(economyHook, "economyHook");
        this.messageUtil = Objects.requireNonNull(messageUtil, "messageUtil");
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory topInventory = event.getView().getTopInventory();
        if (topInventory == null || !(topInventory.getHolder() instanceof ShopHolder holder)) {
            return;
        }

        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        if (holder.generation() != shopConfig.generation()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    player.closeInventory();
                    messageUtil.send(player, "shop-reloaded-closed");
                }
            });
            return;
        }

        Inventory clickedInventory = event.getClickedInventory();
        if (clickedInventory == null || !clickedInventory.equals(topInventory)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= topInventory.getSize()) {
            return;
        }

        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }

        if (holder instanceof CategoryMenuHolder categoryMenu) {
            if (click != ClickType.LEFT) {
                return;
            }
            String categoryId = categoryMenu.getCategoryId(rawSlot);
            if (categoryId == null) {
                return;
            }
            ShopConfig.ShopCategory category = shopConfig.category(categoryId);
            if (category == null) {
                return;
            }
            if (!category.permission().isBlank() && !player.hasPermission(category.permission())) {
                messageUtil.send(player, "category-no-permission", Map.of("{category}", category.displayNamePlain()));
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    menuService.openCategoryMenu(player, category);
                }
            });
        } else if (holder instanceof ItemMenuHolder itemMenu) {
            if (rawSlot == itemMenu.backSlot()) {
                if (click == ClickType.LEFT) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) {
                            menuService.openMainMenu(player);
                        }
                    });
                }
                return;
            }

            ShopConfig.ShopItem item = itemMenu.getItem(rawSlot);
            if (item == null) {
                return;
            }

            if (click == ClickType.LEFT) {
                menuService.handlePurchase(player, item);
            } else {
                menuService.handleSell(player, item);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory topInventory = event.getView().getTopInventory();
        if (topInventory != null && topInventory.getHolder() instanceof ShopHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        economyHook.onServiceRegister(event);
    }

    @EventHandler
    public void onServiceUnregister(ServiceUnregisterEvent event) {
        economyHook.onServiceUnregister(event);
    }
}
