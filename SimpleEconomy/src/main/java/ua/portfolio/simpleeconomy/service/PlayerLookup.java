package ua.portfolio.simpleeconomy.service;

import java.util.Optional;
import java.util.UUID;

/**
 * Non-blocking player lookup bridge (allows pure unit testing without a live Bukkit server).
 */
public interface PlayerLookup {

    Optional<ResolvedPlayer> findOnlineExact(String name);

    Optional<ResolvedPlayer> findOfflineCached(String name);

    default boolean isOnline(UUID uuid) {
        return false;
    }
}
