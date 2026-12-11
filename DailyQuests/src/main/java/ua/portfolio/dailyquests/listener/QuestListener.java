package ua.portfolio.dailyquests.listener;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.dailyquests.economy.EconomyHook;
import ua.portfolio.dailyquests.model.QuestModels.QuestType;
import ua.portfolio.dailyquests.service.QuestService;
import ua.portfolio.dailyquests.service.QuestService.QuestBoardHolder;

/**
 * Listens to gameplay events for quest tracking (with placed-block + piston anti-farm protection
 * and exploit-safe craft counting) and protects the Quest Board GUI.
 */
@SuppressWarnings("deprecation")
public class QuestListener implements Listener {

    private final JavaPlugin plugin;
    private final QuestService service;
    private final EconomyHook economy;

    public QuestListener(JavaPlugin plugin, QuestService service, EconomyHook economy) {
        this.plugin = plugin;
        this.service = service;
        this.economy = economy;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        var b = event.getBlockPlaced();
        service.markBlockPlaced(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        service.shiftPlacedBlocks(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        service.shiftPlacedBlocks(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        var b = event.getBlock();
        if (service.consumePlacedBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) {
            return; // Placed by a player this session -> anti-farm ignore
        }
        service.recordAction(event.getPlayer(), QuestType.BLOCK_BREAK, b.getType().name(), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            service.recordAction(killer, QuestType.MOB_KILL, event.getEntityType().name(), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack result = event.getCurrentItem();
        if (result == null || result.getType().isAir()) {
            return;
        }
        int crafted = computeActualCraftedAmount(event, player, result);
        if (crafted > 0) {
            service.recordAction(player, QuestType.CRAFT, result.getType().name(), crafted);
        }
    }

    static int computeActualCraftedAmount(CraftItemEvent event, Player player, ItemStack result) {
        int perCraft = Math.max(1, result.getAmount());
        ClickType click = event.getClick();

        if (click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT) {
            int maxByIngredients = maxCraftsInMatrix(event.getInventory());
            if (maxByIngredients <= 0) {
                return 0;
            }
            int freeSpace = freeSpaceFor(player.getInventory().getStorageContents(), result);
            int maxBySpace = freeSpace / perCraft;
            return Math.min(maxByIngredients, maxBySpace) * perCraft;
        }

        if (click == ClickType.NUMBER_KEY) {
            int hotbarSlot = event.getHotbarButton();
            if (hotbarSlot < 0 || hotbarSlot > 8) {
                return 0;
            }
            ItemStack target = player.getInventory().getItem(hotbarSlot);
            return (target == null || target.getType().isAir()) ? perCraft : 0;
        }

        if (click == ClickType.SWAP_OFFHAND) {
            ItemStack offhand = player.getInventory().getItemInOffHand();
            return (offhand.getType().isAir()) ? perCraft : 0;
        }

        if (click == ClickType.DROP || click == ClickType.CONTROL_DROP) {
            ItemStack cursor = event.getCursor();
            return (cursor == null || cursor.getType().isAir()) ? perCraft : 0;
        }

        // Normal click onto cursor: cursor must be empty or stackable with enough room
        ItemStack cursor = event.getCursor();
        if (cursor == null || cursor.getType().isAir()) {
            return perCraft;
        }
        if (cursor.isSimilar(result) && cursor.getAmount() + perCraft <= cursor.getMaxStackSize()) {
            return perCraft;
        }
        return 0;
    }

    private static int maxCraftsInMatrix(CraftingInventory inv) {
        int min = Integer.MAX_VALUE;
        for (ItemStack ingredient : inv.getMatrix()) {
            if (ingredient != null && !ingredient.getType().isAir()) {
                min = Math.min(min, ingredient.getAmount());
            }
        }
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    private static int freeSpaceFor(ItemStack[] storage, ItemStack sample) {
        int maxStack = Math.max(1, sample.getMaxStackSize());
        int space = 0;
        for (ItemStack slot : storage) {
            if (slot == null || slot.getType().isAir()) {
                space += maxStack;
            } else if (slot.isSimilar(sample) && slot.getAmount() < maxStack) {
                space += (maxStack - slot.getAmount());
            }
        }
        return space;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            service.recordAction(event.getPlayer(), QuestType.FISH, "ANY", 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof QuestBoardHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        String questId = holder.getQuestId(event.getSlot());
        if (questId != null) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    service.handleQuestClick(player, questId);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof QuestBoardHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == Economy.class) {
            economy.refresh();
        }
    }

    @EventHandler
    public void onServiceUnregister(ServiceUnregisterEvent event) {
        if (event.getProvider().getService() == Economy.class) {
            economy.refresh();
        }
    }
}
