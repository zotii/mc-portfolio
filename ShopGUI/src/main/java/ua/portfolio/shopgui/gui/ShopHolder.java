package ua.portfolio.shopgui.gui;

import org.bukkit.inventory.InventoryHolder;

public sealed interface ShopHolder extends InventoryHolder permits CategoryMenuHolder, ItemMenuHolder {

    long generation();
}
