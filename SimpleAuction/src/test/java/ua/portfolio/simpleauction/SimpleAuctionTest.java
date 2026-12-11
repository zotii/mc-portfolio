package ua.portfolio.simpleauction;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.Mockito;
import ua.portfolio.simpleauction.model.AuctionModels.AuctionListing;
import ua.portfolio.simpleauction.model.AuctionModels.ClaimBinEntry;
import ua.portfolio.simpleauction.model.AuctionModels.SortMode;
import ua.portfolio.simpleauction.service.AuctionService.MarketHolder;
import ua.portfolio.simpleauction.storage.SqliteAuctionStorage;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.when;

@SuppressWarnings("deprecation")
class SimpleAuctionTest {

    private ServerMock server;
    private SimpleAuctionPlugin plugin;
    private Economy mockEco;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        // Register mock Vault Economy before loading SimpleAuction
        mockEco = Mockito.mock(Economy.class);
        when(mockEco.has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        when(mockEco.withdrawPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 1000, EconomyResponse.ResponseType.SUCCESS, ""));
        when(mockEco.depositPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenReturn(new EconomyResponse(0, 1000, EconomyResponse.ResponseType.SUCCESS, ""));

        plugin = MockBukkit.load(SimpleAuctionPlugin.class);
        Bukkit.getServicesManager().register(Economy.class, mockEco, plugin, ServicePriority.Normal);
        plugin.getEconomyHook().refresh();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void priceParsingRejectsInvalidAndExtremeInputs() {
        assertEquals(2500L, plugin.getAuctionService().parsePriceCents("25"));
        assertEquals(1999L, plugin.getAuctionService().parsePriceCents("19.99"));
        assertEquals(-1L, plugin.getAuctionService().parsePriceCents("0"));
        assertEquals(-1L, plugin.getAuctionService().parsePriceCents("-10"));
        assertEquals(-1L, plugin.getAuctionService().parsePriceCents("10.123"));
        assertEquals(-1L, plugin.getAuctionService().parsePriceCents("NaN"));
        assertEquals(-1L, plugin.getAuctionService().parsePriceCents("1e2147483647"));
    }

    @Test
    void listBuyAntiDupeAndMarketGuiWorkEndToEnd() {
        PlayerMock seller = server.addPlayer("SellerOne");
        PlayerMock buyer1 = server.addPlayer("BuyerOne");
        PlayerMock buyer2 = server.addPlayer("BuyerTwo");

        // Simulate Vault plugin presence check by calling storage & service directly when Vault plugin isn't mocked
        long now = System.currentTimeMillis();
        byte[] itemBytes = new ItemStack(Material.DIAMOND_SWORD, 1).serializeAsBytes();
        long listingId = plugin.getStorage().createListing(
                seller.getUniqueId(), seller.getName(), 50_000L, itemBytes, now, now + 3_600_000L);
        assertTrue(listingId > 0L);

        // Open paginated market GUI
        plugin.getAuctionService().openMarket(buyer1, 1, SortMode.NEWEST);
        assertInstanceOf(MarketHolder.class, buyer1.getOpenInventory().getTopInventory().getHolder());

        // Anti-dupe: two buyers try to claim the same listing -> ONLY FIRST succeeds
        AuctionListing firstClaim = plugin.getStorage().claimListingForPurchase(listingId, now);
        AuctionListing secondClaim = plugin.getStorage().claimListingForPurchase(listingId, now);
        assertNotNull(firstClaim);
        assertNull(secondClaim, "Second concurrent purchase of same listing MUST fail!");
        assertEquals(Material.DIAMOND_SWORD, firstClaim.deserializeItem().getType());
        assertNotNull(buyer2);
    }

    @Test
    void expirySweepMovesListingToClaimBinAndAtomicClaimPreventsDupe(@TempDir Path tempDir) throws Exception {
        UUID sellerId = UUID.randomUUID();
        byte[] itemBytes = new ItemStack(Material.NETHERITE_INGOT, 3).serializeAsBytes();
        long t0 = 1_700_000_000_000L;

        SqliteAuctionStorage db1 = new SqliteAuctionStorage(tempDir.resolve("auction.db").toFile(), Logger.getLogger("test"));
        db1.init();
        long id = db1.createListing(sellerId, "Seller", 10_000L, itemBytes, t0, t0 + 1000L);
        assertTrue(id > 0L);

        // Sweep after expiry
        int swept = db1.sweepExpiredListings(t0 + 2000L);
        assertEquals(1, swept);
        assertEquals(0, db1.countAllActiveListings(t0 + 2000L));
        db1.shutdown();

        // Reopen DB (simulating server restart) and verify Claim Bin persists and claims only once
        SqliteAuctionStorage db2 = new SqliteAuctionStorage(tempDir.resolve("auction.db").toFile(), Logger.getLogger("test"));
        db2.init();
        List<ClaimBinEntry> bin = db2.getClaimBin(sellerId);
        assertEquals(1, bin.size());
        ClaimBinEntry claimedOnce = db2.takeClaimBinItemAtomically(bin.get(0).id(), sellerId);
        ClaimBinEntry claimedTwice = db2.takeClaimBinItemAtomically(bin.get(0).id(), sellerId);
        assertNotNull(claimedOnce);
        assertNull(claimedTwice, "Claim bin item must never be claimable twice!");
        assertEquals(Material.NETHERITE_INGOT, claimedOnce.deserializeItem().getType());
        assertEquals(3, claimedOnce.deserializeItem().getAmount());
        db2.shutdown();
    }

    @Test
    void sortModesReturnListingsInExpectedOrder(@TempDir Path tempDir) throws Exception {
        UUID sellerId = UUID.randomUUID();
        byte[] bytes = new ItemStack(Material.GOLD_INGOT, 1).serializeAsBytes();
        long t0 = 1_700_000_000_000L;

        SqliteAuctionStorage db = new SqliteAuctionStorage(tempDir.resolve("sort.db").toFile(), Logger.getLogger("test"));
        db.init();
        db.createListing(sellerId, "S", 5000L, bytes, t0 + 1, t0 + 999999L);
        db.createListing(sellerId, "S", 1000L, bytes, t0 + 2, t0 + 999999L);
        db.createListing(sellerId, "S", 9000L, bytes, t0 + 3, t0 + 999999L);

        List<AuctionListing> low = db.getActiveListings(SortMode.PRICE_LOW, t0 + 10, 10, 0);
        assertEquals(1000L, low.get(0).priceCents());
        assertEquals(9000L, low.get(2).priceCents());

        List<AuctionListing> high = db.getActiveListings(SortMode.PRICE_HIGH, t0 + 10, 10, 0);
        assertEquals(9000L, high.get(0).priceCents());

        List<AuctionListing> newest = db.getActiveListings(SortMode.NEWEST, t0 + 10, 10, 0);
        assertEquals(9000L, newest.get(0).priceCents());
        db.shutdown();
    }

    @Test
    void corruptBlobDoesNotCrashAndAdminCancelRoutesToSellerBinAndSearchFilters() {
        // Corrupt BLOB returns null safely instead of throwing
        AuctionListing corrupt = new AuctionListing(
                999L, UUID.randomUUID(), "Bad", 100L, new byte[]{1, 2, 3, 4}, 1L, 9999999999999L);
        assertNull(corrupt.deserializeItem());

        // Admin cancelling another player's listing must send item to seller's Claim Bin, NOT admin's inventory
        PlayerMock seller = server.addPlayer("RealOwner");
        PlayerMock admin = server.addPlayer("ServerAdmin");
        admin.setOp(true);
        long now = System.currentTimeMillis();
        byte[] swordBytes = new ItemStack(Material.DIAMOND_SWORD, 1).serializeAsBytes();
        byte[] appleBytes = new ItemStack(Material.GOLDEN_APPLE, 2).serializeAsBytes();
        long swordId = plugin.getStorage().createListing(seller.getUniqueId(), seller.getName(), 25_000L, swordBytes, now, now + 3_600_000L);
        plugin.getStorage().createListing(seller.getUniqueId(), seller.getName(), 5_000L, appleBytes, now, now + 3_600_000L);

        // Search filter matches only DIAMOND_SWORD
        List<AuctionListing> all = plugin.getStorage().getAllActiveListings(SortMode.NEWEST, now);
        List<AuctionListing> swords = ua.portfolio.simpleauction.service.AuctionService.filterListings(all, "diamond");
        assertEquals(1, swords.size());
        assertEquals(swordId, swords.get(0).id());

        // Admin cancel routes to seller's claim bin
        assertTrue(plugin.getAuctionService().cancelListing(admin, swordId));
        assertFalse(admin.getInventory().contains(Material.DIAMOND_SWORD));
        assertEquals(1, plugin.getStorage().countClaimBinForOwner(seller.getUniqueId()));

        // Filler glass pane hides tooltip
        plugin.getAuctionService().openMarket(admin, 1, SortMode.NEWEST);
        ItemStack bar = admin.getOpenInventory().getTopInventory().getItem(46);
        assertNotNull(bar);
        assertTrue(bar.getItemMeta().isHideTooltip());
    }
}
