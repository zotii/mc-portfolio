package ua.portfolio.shopgui.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.Mockito;
import ua.portfolio.shopgui.ShopGuiPlugin;

import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EconomyHookTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void hooksOnEnableWhenProviderRegisteredFirst() {
        Economy economy = Mockito.mock(Economy.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.getName()).thenReturn("TestEco");

        ShopGuiPlugin providerOwner = MockBukkit.load(ShopGuiPlugin.class);
        Bukkit.getServicesManager().register(Economy.class, economy, providerOwner, ServicePriority.Highest);

        // Reload or create a fresh hook to simulate onEnable with provider already present
        EconomyHook hook = new EconomyHook(Logger.getLogger("EconomyHookTest"));
        assertTrue(hook.refresh());
        assertTrue(hook.isAvailable());
    }

    @Test
    void reactsToLateServiceRegisterAndUnregisterEvents() {
        ShopGuiPlugin plugin = MockBukkit.load(ShopGuiPlugin.class);
        assertTrue(plugin.isEnabled(), "Plugin must stay enabled even when no Economy provider is present");
        assertFalse(plugin.economyHook().isAvailable());

        Economy economy = Mockito.mock(Economy.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.getName()).thenReturn("LateEco");

        Bukkit.getServicesManager().register(Economy.class, economy, plugin, ServicePriority.Highest);
        assertTrue(plugin.economyHook().isAvailable(), "ServiceRegisterEvent should hook Economy automatically");

        Bukkit.getServicesManager().unregisterAll(plugin);
        assertFalse(plugin.economyHook().isAvailable(), "ServiceUnregisterEvent should clear Economy hook");
    }

    @Test
    void handlesProviderDisabledAndInvalidOrFailingAmounts() {
        ShopGuiPlugin plugin = MockBukkit.load(ShopGuiPlugin.class);
        PlayerMock player = server.addPlayer();
        Economy economy = Mockito.mock(Economy.class);

        when(economy.isEnabled()).thenReturn(false);
        Bukkit.getServicesManager().register(Economy.class, economy, plugin, ServicePriority.Highest);

        EconomyHook hook = plugin.economyHook();
        assertFalse(hook.isAvailable());
        assertFalse(hook.has(player, 10.0));
        EconomyResponse unavailableResp = hook.withdraw(player, 10.0);
        assertFalse(unavailableResp.transactionSuccess());
        verify(economy, never()).withdrawPlayer(any(PlayerMock.class), anyDouble());

        when(economy.isEnabled()).thenReturn(true);
        when(economy.getBalance(player)).thenReturn(50.0);
        assertTrue(hook.isAvailable());

        assertFalse(hook.has(player, 0.0));
        assertFalse(hook.has(player, -5.0));
        assertFalse(hook.has(player, Double.NaN));
        assertFalse(hook.has(player, Double.POSITIVE_INFINITY));
        assertFalse(hook.withdraw(player, 0.0).transactionSuccess());
        assertFalse(hook.withdraw(player, -1.0).transactionSuccess());
        assertFalse(hook.withdraw(player, Double.NaN).transactionSuccess());
        assertFalse(hook.deposit(player, Double.POSITIVE_INFINITY).transactionSuccess());
        verify(economy, never()).withdrawPlayer(any(org.bukkit.OfflinePlayer.class), anyDouble());
        verify(economy, never()).depositPlayer(any(org.bukkit.OfflinePlayer.class), anyDouble());

        when(economy.withdrawPlayer(player, 25.0))
                .thenReturn(new EconomyResponse(0.0, 50.0, EconomyResponse.ResponseType.FAILURE, "Declined"));
        EconomyResponse failed = hook.withdraw(player, 25.0);
        assertFalse(failed.transactionSuccess());
        assertEquals("Declined", failed.errorMessage);
    }
}
