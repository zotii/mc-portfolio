package ua.portfolio.capturepoints.model;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.boss.BarColor;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Represents a CapturePoints team with color metadata, score, and member UUIDs.
 */
public class TeamData {

    public enum TeamColor {
        RED(BarColor.RED, NamedTextColor.RED, "<red>"),
        BLUE(BarColor.BLUE, NamedTextColor.BLUE, "<blue>"),
        GREEN(BarColor.GREEN, NamedTextColor.GREEN, "<green>"),
        YELLOW(BarColor.YELLOW, NamedTextColor.YELLOW, "<yellow>"),
        WHITE(BarColor.WHITE, NamedTextColor.WHITE, "<white>"),
        AQUA(BarColor.BLUE, NamedTextColor.AQUA, "<aqua>"),
        PURPLE(BarColor.PURPLE, NamedTextColor.DARK_PURPLE, "<dark_purple>"),
        PINK(BarColor.PINK, NamedTextColor.LIGHT_PURPLE, "<light_purple>"),
        GOLD(BarColor.YELLOW, NamedTextColor.GOLD, "<gold>"),
        DARK_RED(BarColor.RED, NamedTextColor.DARK_RED, "<dark_red>"),
        DARK_BLUE(BarColor.BLUE, NamedTextColor.DARK_BLUE, "<dark_blue>"),
        DARK_GREEN(BarColor.GREEN, NamedTextColor.DARK_GREEN, "<dark_green>"),
        GRAY(BarColor.WHITE, NamedTextColor.GRAY, "<gray>");

        private final BarColor barColor;
        private final NamedTextColor textColor;
        private final String miniMessageTag;

        TeamColor(BarColor barColor, NamedTextColor textColor, String miniMessageTag) {
            this.barColor = barColor;
            this.textColor = textColor;
            this.miniMessageTag = miniMessageTag;
        }

        public BarColor getBarColor() {
            return barColor;
        }

        public NamedTextColor getTextColor() {
            return textColor;
        }

        public String getMiniMessageTag() {
            return miniMessageTag;
        }

        public static Optional<TeamColor> parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            try {
                return Optional.of(TeamColor.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
        }
    }

    private final String name;
    private TeamColor color;
    private long score;
    private final Set<UUID> members;

    public TeamData(String name, TeamColor color) {
        this(name, color, 0L, Collections.emptySet());
    }

    public TeamData(String name, TeamColor color, long score, Set<UUID> members) {
        this.name = name;
        this.color = color == null ? TeamColor.WHITE : color;
        this.score = Math.max(0L, score);
        this.members = new LinkedHashSet<>(members == null ? Collections.emptySet() : members);
    }

    public String getName() {
        return name;
    }

    public TeamColor getColor() {
        return color;
    }

    public void setColor(TeamColor color) {
        this.color = color == null ? TeamColor.WHITE : color;
    }

    public long getScore() {
        return score;
    }

    public void setScore(long score) {
        this.score = Math.max(0L, score);
    }

    public void addScore(long delta) {
        if (delta <= 0L) {
            return;
        }
        if (this.score > Long.MAX_VALUE - delta) {
            this.score = Long.MAX_VALUE;
        } else {
            this.score += delta;
        }
    }

    public Set<UUID> getMembers() {
        return members;
    }

    public boolean addMember(UUID uuid) {
        return uuid != null && members.add(uuid);
    }

    public boolean removeMember(UUID uuid) {
        return uuid != null && members.remove(uuid);
    }

    public boolean hasMember(UUID uuid) {
        return uuid != null && members.contains(uuid);
    }
}
