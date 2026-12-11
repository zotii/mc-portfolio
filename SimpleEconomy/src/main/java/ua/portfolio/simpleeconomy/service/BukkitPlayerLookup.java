package ua.portfolio.simpleeconomy.service;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Optional;
import java.util.UUID;

/**
 * Paper/Bukkit implementation of non-blocking player lookup.
 */
public final class BukkitPlayerLookup implements PlayerLookup {

    @Override
    public Optional<ResolvedPlayer> findOnlineExact(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online == null) {
            return Optional.empty();
        }
        return Optional.of(new ResolvedPlayer(online.getUniqueId(), online.getName()));
    }

    @Override
    public Optional<ResolvedPlayer> findOfflineCached(String name) {
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        if (cached == null || cached.getUniqueId() == null) {
            return Optional.empty();
        }
        String resolvedName = cached.getName() != null ? cached.getName() : name;
        return Optional.of(new ResolvedPlayer(cached.getUniqueId(), resolvedName));
    }

    @Override
    public boolean isOnline(UUID uuid) {
        return uuid != null && Bukkit.getPlayer(uuid) != null;
    }
}
