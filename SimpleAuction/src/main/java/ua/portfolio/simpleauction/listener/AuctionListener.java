package ua.portfolio.simpleauction.listener;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.simpleauction.economy.EconomyHook;
import ua.portfolio.simpleauction.model.AuctionModels.SortMode;
import ua.portfolio.simpleauction.service.AuctionService;
import ua.portfolio.simpleauction.service.AuctionService.AuctionGuiHolder;
import ua.portfolio.simpleauction.service.AuctionService.ClaimBinHolder;
import ua.portfolio.simpleauction.service.AuctionService.ConfirmHolder;
import ua.portfolio.simpleauction.service.AuctionService.MarketHolder;
import ua.portfolio.simpleauction.service.AuctionService.MyListingsHolder;

@SuppressWarnings("deprecation")
public class AuctionListener implements Listener {

    private final JavaPlugin plugin;
    private final AuctionService service;
    private final EconomyHook economy;

    public AuctionListener(JavaPlugin plugin, AuctionService service, EconomyHook economy) {
        this.plugin = plugin;
        this.service = service;
        this.economy = economy;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryHolder topHolder = event.getView().getTopInventory().getHolder();
        if (!(topHolder instanceof AuctionGuiHolder)) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        int slot = event.getSlot();

        if (topHolder instanceof MarketHolder market) {
            handleMarketClick(player, market, slot);
        } else if (topHolder instanceof ConfirmHolder confirm) {
            if (slot == 11) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    service.executePurchase(player, confirm.getListingId());
                    service.openMarket(player, confirm.getReturnPage(), confirm.getReturnSort(), confirm.getReturnSearch());
                });
            } else if (slot == 15) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    service.openMarket(player, confirm.getReturnPage(), confirm.getReturnSort(), confirm.getReturnSearch());
                });
            }
        } else if (topHolder instanceof MyListingsHolder mine) {
            if (slot == 49) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) service.openMarket(player, 1, SortMode.NEWEST);
                });
                return;
            }
            Long listingId = mine.getListingId(slot);
            if (listingId != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    service.cancelListing(player, listingId);
                    service.openMyListings(player);
                });
            }
        } else if (topHolder instanceof ClaimBinHolder bin) {
            if (slot == 45 && bin.getPage() > 1) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) service.openClaimBin(player, bin.getPage() - 1);
                });
                return;
            }
            if (slot == 53) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) service.openClaimBin(player, bin.getPage() + 1);
                });
                return;
            }
            if (slot == 49) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) service.openMarket(player, 1, SortMode.NEWEST);
                });
                return;
            }
            Long entryId = bin.getEntryId(slot);
            if (entryId != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    service.claimFromBin(player, entryId);
                    service.openClaimBin(player, bin.getPage());
                });
            }
        }
    }

    private void handleMarketClick(Player player, MarketHolder market, int slot) {
        if (slot == 45 && market.getPage() > 1) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) service.openMarket(player, market.getPage() - 1, market.getSortMode(), market.getSearchQuery());
            });
        } else if (slot == 53) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) service.openMarket(player, market.getPage() + 1, market.getSortMode(), market.getSearchQuery());
            });
        } else if (slot == 47) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) service.openMyListings(player);
            });
        } else if (slot == 49) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) service.openMarket(player, 1, market.getSortMode().next(), market.getSearchQuery());
            });
        } else if (slot == 50 && market.getSearchQuery() != null) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) service.openMarket(player, 1, market.getSortMode(), null);
            });
        } else if (slot == 51) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) service.openClaimBin(player, 1);
            });
        } else {
            Long listingId = market.getListingId(slot);
            if (listingId != null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) service.openConfirmMenu(player, listingId, market.getPage(), market.getSortMode(), market.getSearchQuery());
                });
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AuctionGuiHolder) {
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
