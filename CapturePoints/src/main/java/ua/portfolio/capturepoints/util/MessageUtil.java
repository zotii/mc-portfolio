package ua.portfolio.capturepoints.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads messages.yml and renders both legacy (&amp; / &amp;#RRGGBB) and MiniMessage formatting
 * with injection-safe placeholder substitution.
 */
public class MessageUtil {

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("[&§]([0-9a-fk-orA-FK-OR])");
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{([a-zA-Z0-9_]+)}");

    private final JavaPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private YamlConfiguration messagesConfig;
    private String prefix = "<dark_gray>[<gold>CapturePoints<dark_gray>] <reset>";

    public MessageUtil(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
        try (InputStream defaultStream = plugin.getResource("messages.yml")) {
            if (defaultStream != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defaultStream, StandardCharsets.UTF_8)
                );
                loaded.setDefaults(defaults);
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Could not load default messages.yml: " + ex.getMessage());
        }
        this.messagesConfig = loaded;
        this.prefix = loaded.getString("prefix", "<dark_gray>[<gold>CapturePoints<dark_gray>] <reset>");
    }

    public String getRaw(String key) {
        if (messagesConfig == null) {
            return key;
        }
        return messagesConfig.getString(key, "<prefix>&cMissing message: " + key);
    }

    public List<String> getRawList(String key) {
        if (messagesConfig == null) {
            return Collections.emptyList();
        }
        return messagesConfig.getStringList(key);
    }

    public Component format(String rawTemplate) {
        return format(rawTemplate, Collections.emptyMap(), Collections.emptyMap());
    }

    public Component format(String rawTemplate, Map<String, String> unparsedPlaceholders) {
        return format(rawTemplate, unparsedPlaceholders, Collections.emptyMap());
    }

    /**
     * Converts a template with &amp; codes and MiniMessage tags into a Component.
     * Values in {@code unparsedPlaceholders} are strictly bound via Placeholder.unparsed
     * so player/point/team names cannot inject MiniMessage tags or legacy color codes.
     */
    public Component format(
            String rawTemplate,
            Map<String, String> unparsedPlaceholders,
            Map<String, String> parsedPlaceholders
    ) {
        if (rawTemplate == null || rawTemplate.isEmpty()) {
            return Component.empty();
        }

        String withPrefix = rawTemplate.replace("<prefix>", prefix == null ? "" : prefix);
        String miniTemplate = convertLegacyToMiniMessage(withPrefix);

        List<TagResolver> resolvers = new ArrayList<>();
        StringBuilder rewritten = new StringBuilder(miniTemplate.length());
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(miniTemplate);
        while (matcher.find()) {
            String key = matcher.group(1);
            String lowerKey = key.toLowerCase(Locale.ROOT);
            String tagName = "cp_" + lowerKey;

            if (unparsedPlaceholders != null && unparsedPlaceholders.containsKey(key)) {
                String value = unparsedPlaceholders.get(key);
                resolvers.add(Placeholder.unparsed(tagName, value == null ? "" : value));
                matcher.appendReplacement(rewritten, "<" + tagName + ">");
            } else if (parsedPlaceholders != null && parsedPlaceholders.containsKey(key)) {
                String value = parsedPlaceholders.get(key);
                String convertedValue = value == null ? "" : convertLegacyToMiniMessage(value);
                resolvers.add(Placeholder.parsed(tagName, convertedValue));
                matcher.appendReplacement(rewritten, "<" + tagName + ">");
            } else {
                matcher.appendReplacement(rewritten, Matcher.quoteReplacement(matcher.group(0)));
            }
        }
        matcher.appendTail(rewritten);

        if (resolvers.isEmpty()) {
            return miniMessage.deserialize(rewritten.toString());
        }
        return miniMessage.deserialize(rewritten.toString(), TagResolver.resolver(resolvers));
    }

    public Component formatMessage(String key) {
        return format(getRaw(key));
    }

    public Component formatMessage(String key, Map<String, String> unparsedPlaceholders) {
        return format(getRaw(key), unparsedPlaceholders, Collections.emptyMap());
    }

    public Component formatMessage(
            String key,
            Map<String, String> unparsedPlaceholders,
            Map<String, String> parsedPlaceholders
    ) {
        return format(getRaw(key), unparsedPlaceholders, parsedPlaceholders);
    }

    public String formatLegacyString(
            String rawTemplate,
            Map<String, String> unparsedPlaceholders,
            Map<String, String> parsedPlaceholders
    ) {
        Component component = format(rawTemplate, unparsedPlaceholders, parsedPlaceholders);
        return LegacyComponentSerializer.legacySection().serialize(component);
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Collections.emptyMap(), Collections.emptyMap());
    }

    public void send(CommandSender sender, String key, Map<String, String> unparsedPlaceholders) {
        send(sender, key, unparsedPlaceholders, Collections.emptyMap());
    }

    public void send(
            CommandSender sender,
            String key,
            Map<String, String> unparsedPlaceholders,
            Map<String, String> parsedPlaceholders
    ) {
        String raw = getRaw(key);
        if (raw == null || raw.isBlank()) {
            return;
        }
        sender.sendMessage(format(raw, unparsedPlaceholders, parsedPlaceholders));
    }

    public void broadcast(
            String key,
            Map<String, String> unparsedPlaceholders,
            Map<String, String> parsedPlaceholders
    ) {
        String raw = getRaw(key);
        if (raw == null || raw.isBlank()) {
            return;
        }
        Bukkit.broadcast(format(raw, unparsedPlaceholders, parsedPlaceholders));
    }

    static String convertLegacyToMiniMessage(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String hexReplaced = HEX_PATTERN.matcher(input).replaceAll("<#$1>");
        Matcher matcher = LEGACY_CODE_PATTERN.matcher(hexReplaced);
        StringBuilder sb = new StringBuilder(hexReplaced.length());
        while (matcher.find()) {
            char code = Character.toLowerCase(matcher.group(1).charAt(0));
            String tag = legacyCharToTag(code);
            matcher.appendReplacement(sb, tag);
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String legacyCharToTag(char code) {
        return switch (code) {
            case '0' -> "<black>";
            case '1' -> "<dark_blue>";
            case '2' -> "<dark_green>";
            case '3' -> "<dark_aqua>";
            case '4' -> "<dark_red>";
            case '5' -> "<dark_purple>";
            case '6' -> "<gold>";
            case '7' -> "<gray>";
            case '8' -> "<dark_gray>";
            case '9' -> "<blue>";
            case 'a' -> "<green>";
            case 'b' -> "<aqua>";
            case 'c' -> "<red>";
            case 'd' -> "<light_purple>";
            case 'e' -> "<yellow>";
            case 'f' -> "<white>";
            case 'k' -> "<obfuscated>";
            case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>";
            case 'n' -> "<underlined>";
            case 'o' -> "<italic>";
            case 'r' -> "<reset>";
            default -> "";
        };
    }
}
