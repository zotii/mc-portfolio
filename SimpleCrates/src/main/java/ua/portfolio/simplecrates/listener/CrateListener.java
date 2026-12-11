package ua.portfolio.simplecrates.listener;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import ua.portfolio.simplecrates.config.CrateConfig;
import ua.portfolio.simplecrates.economy.EconomyHook;
import ua.portfolio.simplecrates.model.CrateModels.BlockKey;
import ua.portfolio.simplecrates.model.CrateModels.CrateDefinition;
import ua.portfolio.simplecrates.service.CrateService;
import ua.portfolio.simplecrates.service.CrateService.CrateGuiHolder;
import ua.portfolio.simplecrates.service.CrateService.SpinHolder;
import ua.portfolio.simplecrates.util.MessageUtil;

/**
 * Handles crate GUI exploit protection, PDC key place/craft prevention, spin completion on early close/quit,
 * and crate block interaction + explosion/piston protection.
 */
@SuppressWarnings("deprecation")
public class CrateListener implements Listener {

    private final CrateConfig config;
    private final CrateService service;
    private final EconomyHook economy;
    private final MessageUtil messages;

    public CrateListener(CrateConfig config, CrateService service, EconomyHook economy, MessageUtil messages) {
        this.config = config;
        this.service = service;
        this.economy = economy;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CrateGuiHolder) {
            event.setCancelled(true);
            return;
        }
        // Prevent accidentally trading PDC crate keys (e.g. TRIPWIRE_HOOK) to Villagers / Wandering Traders
        if (event.getView().getTopInventory() instanceof org.bukkit.inventory.MerchantInventory) {
            if (service.readPhysicalKeyCrateId(event.getCurrentItem()) != null
                    || service.readPhysicalKeyCrateId(event.getCursor()) != null) {
                event.setCancelled(true);
                return;
            }
            if (event.getWhoClicked() instanceof Player player) {
                if (event.getClick() == org.bukkit.event.inventory.ClickType.NUMBER_KEY) {
                    int btn = event.getHotbarButton();
                    if (btn >= 0 && btn <= 8
                            && service.readPhysicalKeyCrateId(player.getInventory().getItem(btn)) != null) {
                        event.setCancelled(true);
                    }
                } else if (event.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                        && service.readPhysicalKeyCrateId(player.getInventory().getItemInOffHand()) != null) {
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof CrateGuiHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof SpinHolder spin && event.getPlayer() instanceof Player player) {
            service.finishSpin(spin, player, false);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof SpinHolder spin) {
            service.finishSpin(spin, player, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        // Prevent players from accidentally placing physical PDC keys (e.g. TRIPWIRE_HOOK) as blocks
        if (service.readPhysicalKeyCrateId(event.getItemInHand()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        // Prevent using physical PDC crate keys (e.g. TRIPWIRE_HOOK / NETHER_STAR) in crafting recipes
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (service.readPhysicalKeyCrateId(item) != null) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAutocrafterCraft(org.bukkit.event.block.CrafterCraftEvent event) {
        // Prevent 1.21+ Crafter blocks from consuming physical PDC crate keys
        if (event.getBlock().getState() instanceof org.bukkit.block.Crafter crafter) {
            for (ItemStack item : crafter.getInventory().getContents()) {
                if (service.readPhysicalKeyCrateId(item) != null) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }
        BlockKey key = new BlockKey(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        String crateId = config.getCrateAt(key);
        if (crateId == null) {
            return;
        }
        CrateDefinition crate = config.getCrate(crateId);
        if (crate == null) {
            return;
        }

        Player player = event.getPlayer();
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            if (player.isSneaking() && player.hasPermission("simplecrates.admin")) {
                return;
            }
            event.setCancelled(true);
            service.openPreviewGui(player, crate);
        } else if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            service.tryOpenCrate(player, crate);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        BlockKey key = new BlockKey(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (config.getCrateAt(key) == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player.isSneaking() && player.hasPermission("simplecrates.admin")) {
            config.unbindBlock(key);
            messages.send(player, "block-removed");
            return;
        }
        event.setCancelled(true);
        messages.send(player, "block-protected");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isCrateBlock);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isCrateBlock);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            if (isCrateBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            if (isCrateBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private boolean isCrateBlock(Block b) {
        return config.getCrateAt(new BlockKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) != null;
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
