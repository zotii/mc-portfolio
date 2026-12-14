package ua.portfolio.simplebounties.model;

import java.util.UUID;

/**
 * Domain models for SimpleBounties.
 */
public final class BountyModels {

    private BountyModels() {
    }

    public enum SortMode {
        HIGHEST,
        NEWEST;

        public SortMode next() {
            return this == HIGHEST ? NEWEST : HIGHEST;
        }
    }

    public record BountyEntry(
            UUID targetUuid,
            String targetName,
            long totalCents,
            int contributors,
            long updatedMs,
            long expiresMs
    ) {
    }

    public record HunterStats(
            UUID playerUuid,
            String playerName,
            int claimedCount,
            long totalEarnedCents
    ) {
    }
}
