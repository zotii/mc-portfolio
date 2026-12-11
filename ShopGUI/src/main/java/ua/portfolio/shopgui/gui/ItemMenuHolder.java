package ua.portfolio.shopgui.gui;

import org.bukkit.inventory.Inventory;
import ua.portfolio.shopgui.config.ShopConfig;

import java.util.Map;
import java.util.Objects;

public final class ItemMenuHolder implements ShopHolder {

    private final long generation;
    private final String categoryId;
    private final int backSlot;
    private final Map<Integer, ShopConfig.ShopItem> slotToItem;
    private Inventory inventory;

    public ItemMenuHolder(
            long generation,
            String categoryId,
            int backSlot,
            Map<Integer, ShopConfig.ShopItem> slotToItem
    ) {
        this.generation = generation;
        this.categoryId = Objects.requireNonNull(categoryId, "categoryId");
        this.backSlot = backSlot;
        this.slotToItem = Map.copyOf(Objects.requireNonNull(slotToItem, "slotToItem"));
    }

    @Override
    public long generation() {
        return generation;
    }

    public String categoryId() {
        return categoryId;
    }

    public int backSlot() {
        return backSlot;
    }

    public ShopConfig.ShopItem getItem(int slot) {
        return slotToItem.get(slot);
    }

    public void setInventory(Inventory inventory) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
