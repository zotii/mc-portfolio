package ua.portfolio.dailyquests.model;

import org.bukkit.Material;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.List;
import java.util.Locale;

/**
 * Immutable quest definitions, progress snapshots, and period key helpers.
 */
public final class QuestModels {

    private QuestModels() {
    }

    public enum QuestPeriod {
        DAILY,
        WEEKLY;

        public String currentPeriodKey(Clock clock) {
            LocalDate today = LocalDate.now(clock);
            if (this == DAILY) {
                return "D-" + today;
            }
            WeekFields iso = WeekFields.ISO;
            int weekYear = today.get(iso.weekBasedYear());
            int week = today.get(iso.weekOfWeekBasedYear());
            return String.format(Locale.ROOT, "W-%04d-%02d", weekYear, week);
        }
    }

    public enum QuestType {
        BLOCK_BREAK,
        MOB_KILL,
        CRAFT,
        FISH,
        COLLECT
    }

    public record RewardItem(Material material, int amount) {
    }

    public record QuestDefinition(
            String id,
            QuestPeriod period,
            QuestType type,
            String target,
            int goal,
            Material icon,
            String displayName,
            String description,
            double rewardMoney,
            List<RewardItem> rewardItems,
            List<String> rewardCommands
    ) {
        public boolean matchesTarget(String candidate) {
            if ("ANY".equalsIgnoreCase(target)) {
                return true;
            }
            return candidate != null && target.equalsIgnoreCase(candidate);
        }
    }

    public record QuestProgress(int progress, boolean claimed) {
        public static final QuestProgress EMPTY = new QuestProgress(0, false);
    }

    public record LeaderboardEntry(String playerName, int completedCount) {
    }
}
