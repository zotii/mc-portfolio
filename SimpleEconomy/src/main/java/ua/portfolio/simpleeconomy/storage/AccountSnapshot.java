package ua.portfolio.simpleeconomy.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable snapshot of a player's economy account for persistence.
 */
public record AccountSnapshot(UUID uuid, String username, long balanceCents, long updatedAt) {

    public AccountSnapshot {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(username, "username");
    }
}
