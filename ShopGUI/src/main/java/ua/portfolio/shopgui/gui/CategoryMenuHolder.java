package ua.portfolio.shopgui.gui;

import org.bukkit.inventory.Inventory;

import java.util.Map;
import java.util.Objects;

public final class CategoryMenuHolder implements ShopHolder {

    private final long generation;
    private final Map<Integer, String> slotToCategory;
    private Inventory inventory;

    public CategoryMenuHolder(long generation, Map<Integer, String> slotToCategory) {
        this.generation = generation;
        this.slotToCategory = Map.copyOf(Objects.requireNonNull(slotToCategory, "slotToCategory"));
    }

    @Override
    public long generation() {
        return generation;
    }

    public String getCategoryId(int slot) {
        return slotToCategory.get(slot);
    }

    public void setInventory(Inventory inventory) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
