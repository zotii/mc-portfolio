package ua.portfolio.simplecrates.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads messages.yml and renders Adventure Components supporting both '&'/'&#RRGGBB' legacy codes
 * and MiniMessage tags, with literal placeholder substitution.
 */
public class MessageUtil {

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final Pattern HEX_PATTERN = Pattern.compile("&#([0-9a-fA-F]{6})");

    private final JavaPlugin plugin;
    private YamlConfiguration messages;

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
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                loaded.setDefaults(YamlConfiguration.loadConfiguration(
                        new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (Exception ignored) {
        }
        this.messages = loaded;
    }

    public String raw(String key) {
        String val = messages.getString(key);
        if (val == null) {
            return key;
        }
        String prefix = messages.getString("prefix", "");
        return val.replace("<prefix>", prefix);
    }

    public Component parse(String template) {
        return parse(template, Map.of());
    }

    public Component parse(String template, Map<String, String> placeholders) {
        if (template == null || template.isEmpty()) {
            return Component.empty();
        }
        Component base = MINI.deserialize(legacyToMiniMessage(template));
        if (placeholders == null || placeholders.isEmpty()) {
            return base;
        }
        Component result = base;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            String key = "{" + entry.getKey() + "}";
            String val = entry.getValue() == null ? "" : entry.getValue();
            Component replacement = (val.indexOf('&') >= 0 || val.indexOf('<') >= 0)
                    ? MINI.deserialize(legacyToMiniMessage(val))
                    : Component.text(val);
            result = result.replaceText(TextReplacementConfig.builder()
                    .matchLiteral(key)
                    .replacement(replacement)
                    .build());
        }
        return result;
    }

    public Component parseGui(String template) {
        return parseGui(template, Map.of());
    }

    public Component parseGui(String template, Map<String, String> placeholders) {
        return parse(template, placeholders).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public void send(CommandSender sender, String key) {
        sender.sendMessage(parse(raw(key)));
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        sender.sendMessage(parse(raw(key), placeholders));
    }

    public static String legacyToMiniMessage(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        Matcher hex = HEX_PATTERN.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (hex.find()) {
            hex.appendReplacement(sb, "<#" + hex.group(1) + ">");
        }
        hex.appendTail(sb);
        String s = sb.toString();
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c == '&' || c == '\u00A7') && i + 1 < s.length()) {
                String tag = mapLegacyCode(Character.toLowerCase(s.charAt(i + 1)));
                if (tag != null) {
                    out.append(tag);
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String mapLegacyCode(char code) {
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
            case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>";
            case 'n' -> "<underlined>";
            case 'o' -> "<italic>";
            case 'k' -> "<obfuscated>";
            case 'r' -> "<reset>";
            default -> null;
        };
    }
}
