package ua.portfolio.simpleauction.model;

import org.bukkit.inventory.ItemStack;

import java.util.UUID;

public final class AuctionModels {

    private AuctionModels() {
    }

    public enum SortMode {
        NEWEST("Newest First"),
        PRICE_LOW("Lowest Price"),
        PRICE_HIGH("Highest Price");

        private final String label;

        SortMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public SortMode next() {
            SortMode[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public record AuctionListing(
            long id,
            UUID sellerUuid,
            String sellerName,
            long priceCents,
            byte[] itemBytes,
            long createdMs,
            long expiresMs
    ) {
        public ItemStack deserializeItem() {
            if (itemBytes == null || itemBytes.length == 0) {
                return null;
            }
            try {
                return ItemStack.deserializeBytes(itemBytes);
            } catch (Exception ex) {
                return null;
            }
        }

        public double priceDouble() {
            return priceCents / 100.0;
        }
    }

    public record ClaimBinEntry(
            long id,
            UUID ownerUuid,
            byte[] itemBytes,
            String reason,
            long createdMs
    ) {
        public ItemStack deserializeItem() {
            if (itemBytes == null || itemBytes.length == 0) {
                return null;
            }
            try {
                return ItemStack.deserializeBytes(itemBytes);
            } catch (Exception ex) {
                return null;
            }
        }
    }
}
