package ua.portfolio.simpleeconomy.service;

import java.util.Objects;
import java.util.UUID;

/**
 * Resolved target player identity.
 */
public record ResolvedPlayer(UUID uuid, String name) {

    public ResolvedPlayer {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(name, "name");
    }
}
