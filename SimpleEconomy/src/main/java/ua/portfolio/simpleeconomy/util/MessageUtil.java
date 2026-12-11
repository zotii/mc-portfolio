package ua.portfolio.simpleeconomy.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adventure message helper supporting both legacy &amp;/&#RRGGBB codes and MiniMessage tags safely.
 */
public final class MessageUtil {

    private static final Pattern HEX_LEGACY_PATTERN = Pattern.compile("[&§]#([0-9a-fA-F]{6})");
    private static final Pattern CODE_LEGACY_PATTERN = Pattern.compile("[&§]([0-9a-fA-Fk-oK-OrR])");

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private final YamlConfiguration messages;
    private final YamlConfiguration fallbackMessages;

    public MessageUtil(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        this.messages = YamlConfiguration.loadConfiguration(file);
        try (InputStream stream = plugin.getResource("messages.yml")) {
            if (stream != null) {
                this.fallbackMessages = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(stream, StandardCharsets.UTF_8));
            } else {
                this.fallbackMessages = new YamlConfiguration();
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read bundled messages.yml", ex);
        }
    }

    public MessageUtil(YamlConfiguration messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
        this.fallbackMessages = new YamlConfiguration();
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        Objects.requireNonNull(sender, "sender");
        sender.sendMessage(format(key, placeholders));
    }

    public Component format(String key, Map<String, String> placeholders) {
        String template = getTemplate(key);
        String prefixTemplate = getTemplate("prefix");

        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.component("prefix", formatRaw(prefixTemplate)));
        if (placeholders != null) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                resolvers.add(Placeholder.unparsed(
                        entry.getKey(),
                        entry.getValue() != null ? entry.getValue() : ""
                ));
            }
        }
        return formatRaw(template, resolvers.toArray(TagResolver[]::new));
    }

    public static Component formatRaw(String template, TagResolver... resolvers) {
        String normalized = normalizeLegacyToMiniMessage(template != null ? template : "");
        return MINI_MESSAGE.deserialize(normalized, TagResolver.resolver(resolvers));
    }

    public static String normalizeLegacyToMiniMessage(String template) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        Matcher hexMatcher = HEX_LEGACY_PATTERN.matcher(template);
        StringBuffer hexBuffer = new StringBuffer();
        while (hexMatcher.find()) {
            hexMatcher.appendReplacement(hexBuffer, "<#" + hexMatcher.group(1).toLowerCase(Locale.ROOT) + ">");
        }
        hexMatcher.appendTail(hexBuffer);

        Matcher codeMatcher = CODE_LEGACY_PATTERN.matcher(hexBuffer.toString());
        StringBuffer out = new StringBuffer();
        while (codeMatcher.find()) {
            char code = Character.toLowerCase(codeMatcher.group(1).charAt(0));
            String replacement = legacyCodeToTag(code);
            codeMatcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        codeMatcher.appendTail(out);
        return out.toString();
    }

    private String getTemplate(String key) {
        String value = messages.getString(key);
        if (value == null) {
            value = fallbackMessages.getString(key, key);
        }
        return value;
    }

    private static String legacyCodeToTag(char code) {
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
