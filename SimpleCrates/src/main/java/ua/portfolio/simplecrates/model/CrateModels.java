package ua.portfolio.simplecrates.model;

import org.bukkit.Material;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;

/**
 * Immutable domain models for crates, weighted rewards, daily streak days, and block bindings.
 */
public final class CrateModels {

    private CrateModels() {
    }

    public record CrateReward(
            String id,
            String displayName,
            Material material,
            int amount,
            double money,
            boolean giveItem,
            List<String> commands,
            double weight,
            boolean broadcast,
            List<String> lore,
            java.util.Map<String, Integer> enchantments
    ) {
        public CrateReward {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(material, "material");
            if (weight <= 0.0 || !Double.isFinite(weight)) {
                throw new IllegalArgumentException("Reward weight must be positive: " + weight);
            }
            amount = Math.max(1, Math.min(amount, material.getMaxStackSize()));
            money = (Double.isFinite(money) && money > 0.0) ? money : 0.0;
            commands = commands == null ? List.of() : List.copyOf(commands);
            lore = lore == null ? List.of() : List.copyOf(lore);
            enchantments = enchantments == null ? java.util.Map.of() : java.util.Map.copyOf(enchantments);
            displayName = (displayName == null || displayName.isBlank()) ? material.name() : displayName;
        }
    }

    public record CrateDefinition(
            String id,
            String displayName,
            Material keyMaterial,
            String keyName,
            List<String> keyLore,
            List<CrateReward> rewards,
            double totalWeight
    ) {
        public CrateDefinition {
            id = id.toLowerCase(Locale.ROOT);
            keyLore = keyLore == null ? List.of() : List.copyOf(keyLore);
            rewards = rewards == null ? List.of() : List.copyOf(rewards);
        }

        public double chancePercent(CrateReward reward) {
            if (totalWeight <= 0.0) {
                return 0.0;
            }
            return (reward.weight() / totalWeight) * 100.0;
        }

        public CrateReward roll(Random random) {
            if (rewards.isEmpty()) {
                throw new IllegalStateException("Crate '" + id + "' has no rewards configured.");
            }
            double target = random.nextDouble() * totalWeight;
            double cumulative = 0.0;
            for (CrateReward reward : rewards) {
                cumulative += reward.weight();
                if (target < cumulative) {
                    return reward;
                }
            }
            return rewards.get(rewards.size() - 1);
        }
    }

    public record DailyItem(Material material, int amount) {
    }

    public record DailyRewardDay(
            int day,
            String displayName,
            double money,
            String crateKeyId,
            int keyAmount,
            List<DailyItem> items
    ) {
    }

    public record BlockKey(String world, int x, int y, int z) {
        public String serialize() {
            return world + ":" + x + ":" + y + ":" + z;
        }

        public static BlockKey deserialize(String raw) {
            if (raw == null) {
                return null;
            }
            String[] parts = raw.split(":");
            if (parts.length != 4) {
                return null;
            }
            try {
                return new BlockKey(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }
}
