package ua.portfolio.simplebounties.listener;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import ua.portfolio.simplebounties.service.BountyService;
import ua.portfolio.simplebounties.service.BountyService.BountyGuiHolder;

/**
 * Handles PvP bounty claims on player death and protects the Bounty Board GUI from item exploits.
 */
public final class BountyListener implements Listener {

    private final BountyService bountyService;

    public BountyListener(BountyService bountyService) {
        this.bountyService = bountyService;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null) {
            return;
        }
        bountyService.handlePvpKill(victim, killer);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof BountyGuiHolder holder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= event.getView().getTopInventory().getSize()) {
            return;
        }

        if (rawSlot == BountyService.SLOT_PREV && holder.getPage() > 1) {
            bountyService.playClickSound(player);
            bountyService.openBountyGui(player, holder.getPage() - 1, holder.getSortMode());
        } else if (rawSlot == BountyService.SLOT_NEXT && holder.getPage() < holder.getTotalPages()) {
            bountyService.playClickSound(player);
            bountyService.openBountyGui(player, holder.getPage() + 1, holder.getSortMode());
        } else if (rawSlot == BountyService.SLOT_SORT) {
            bountyService.playClickSound(player);
            bountyService.openBountyGui(player, 1, holder.getSortMode().next());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BountyGuiHolder) {
            event.setCancelled(true);
        }
    }
}
