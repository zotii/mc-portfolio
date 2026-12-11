package ua.portfolio.shopgui.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MessageUtil {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();
    private static final Pattern HEX_LEGACY_PATTERN = Pattern.compile("&#([0-9a-fA-F]{6})");
    private static final Pattern CODE_LEGACY_PATTERN = Pattern.compile("&([0-9a-fA-Fk-oK-OrR])");

    private final JavaPlugin plugin;
    private FileConfiguration messagesConfig;

    public MessageUtil(JavaPlugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.messagesConfig = new YamlConfiguration();
    }

    private MessageUtil(FileConfiguration messagesConfig) {
        this.plugin = null;
        this.messagesConfig = Objects.requireNonNull(messagesConfig, "messagesConfig");
    }

    public static MessageUtil fromConfig(FileConfiguration messagesConfig) {
        return new MessageUtil(messagesConfig);
    }

    public void reload() {
        if (plugin == null) {
            return;
        }
        File messagesFile = new File(plugin.getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(messagesFile);
        try (InputStream defaultStream = plugin.getResource("messages.yml")) {
            if (defaultStream != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defaultStream, StandardCharsets.UTF_8));
                loaded.setDefaults(defaults);
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to load default messages.yml: " + ex.getMessage());
        }
        this.messagesConfig = loaded;
    }

    public String getRaw(String key, String fallback) {
        String value = messagesConfig.getString(key);
        return value != null ? value : fallback;
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        String raw = messagesConfig.getString(key);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String prefixRaw = messagesConfig.getString("prefix", "");
        Component message = parse(raw, placeholders);
        if (prefixRaw != null && !prefixRaw.isEmpty()) {
            Component prefix = parse(prefixRaw, Map.of());
            sender.sendMessage(Component.empty().append(prefix).append(message));
        } else {
            sender.sendMessage(message);
        }
    }

    public Component parse(String template) {
        return parse(template, Map.of());
    }

    public Component parse(String template, Map<String, String> placeholders) {
        if (template == null || template.isEmpty()) {
            return Component.empty();
        }
        String converted = legacyToMiniMessage(template);
        Component component = MINI_MESSAGE.deserialize(converted);
        if (placeholders != null && !placeholders.isEmpty()) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isEmpty()) {
                    continue;
                }
                String value = entry.getValue() != null ? entry.getValue() : "";
                component = component.replaceText(TextReplacementConfig.builder()
                        .matchLiteral(key)
                        .replacement(Component.text(value))
                        .build());
            }
        }
        return component;
    }

    public Component parseGui(String template) {
        return parseGui(template, Map.of());
    }

    public Component parseGui(String template, Map<String, String> placeholders) {
        return parse(template, placeholders).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public String plainText(String template) {
        return PLAIN_TEXT.serialize(parse(template));
    }

    static String legacyToMiniMessage(String input) {
        Matcher hexMatcher = HEX_LEGACY_PATTERN.matcher(input);
        StringBuilder hexBuffer = new StringBuilder();
        while (hexMatcher.find()) {
            String hex = hexMatcher.group(1);
            hexMatcher.appendReplacement(hexBuffer, Matcher.quoteReplacement("<reset><#" + hex + ">"));
        }
        hexMatcher.appendTail(hexBuffer);

        Matcher codeMatcher = CODE_LEGACY_PATTERN.matcher(hexBuffer.toString());
        StringBuilder codeBuffer = new StringBuilder();
        while (codeMatcher.find()) {
            char code = Character.toLowerCase(codeMatcher.group(1).charAt(0));
            String replacement = mapLegacyCode(code);
            codeMatcher.appendReplacement(codeBuffer, Matcher.quoteReplacement(replacement));
        }
        codeMatcher.appendTail(codeBuffer);
        return codeBuffer.toString();
    }

    private static String mapLegacyCode(char code) {
        return switch (code) {
            case '0' -> "<reset><black>";
            case '1' -> "<reset><dark_blue>";
            case '2' -> "<reset><dark_green>";
            case '3' -> "<reset><dark_aqua>";
            case '4' -> "<reset><dark_red>";
            case '5' -> "<reset><dark_purple>";
            case '6' -> "<reset><gold>";
            case '7' -> "<reset><gray>";
            case '8' -> "<reset><dark_gray>";
            case '9' -> "<reset><blue>";
            case 'a' -> "<reset><green>";
            case 'b' -> "<reset><aqua>";
            case 'c' -> "<reset><red>";
            case 'd' -> "<reset><light_purple>";
            case 'e' -> "<reset><yellow>";
            case 'f' -> "<reset><white>";
            case 'k' -> "<obfuscated>";
            case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>";
            case 'n' -> "<underlined>";
            case 'o' -> "<italic>";
            case 'r' -> "<reset>";
            default -> "&" + code;
        };
    }
}
