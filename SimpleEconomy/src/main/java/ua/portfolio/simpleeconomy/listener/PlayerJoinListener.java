package ua.portfolio.simpleeconomy.listener;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import ua.portfolio.simpleeconomy.service.EconomyManager;

import java.util.Objects;

/**
 * Initializes accounts on first join and synchronizes username updates.
 */
public final class PlayerJoinListener implements Listener {

    private final EconomyManager economyManager;

    public PlayerJoinListener(EconomyManager economyManager) {
        this.economyManager = Objects.requireNonNull(economyManager, "economyManager");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        economyManager.handlePlayerJoin(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }
}
