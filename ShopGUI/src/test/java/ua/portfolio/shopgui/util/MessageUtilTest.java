package ua.portfolio.shopgui.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MessageUtilTest {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    @Test
    void parsesLegacyAmpersandAndHex() {
        MessageUtil util = MessageUtil.fromConfig(new YamlConfiguration());

        Component parsed = util.parse("&aHello &lWorld &#FF5500Hex");
        assertEquals("Hello World Hex", PLAIN.serialize(parsed));

        assertTrue(containsColor(parsed, NamedTextColor.GREEN), "Expected green text color");
        assertTrue(containsColor(parsed, TextColor.color(0xFF5500)), "Expected hex #FF5500 color");
        assertTrue(containsDecoration(parsed, TextDecoration.BOLD), "Expected bold decoration");

        Component literalAmpersand = util.parse("&b&lTools & Gear");
        assertEquals("Tools & Gear", PLAIN.serialize(literalAmpersand));
    }

    @Test
    void parsesMiniMessageAndMixed() {
        MessageUtil util = MessageUtil.fromConfig(new YamlConfiguration());

        Component pureMini = util.parse("<gold>Shop</gold>");
        assertEquals("Shop", PLAIN.serialize(pureMini));
        assertTrue(containsColor(pureMini, NamedTextColor.GOLD));

        Component mixed = util.parse("&aBought <yellow>{amount}x</yellow>", Map.of("{amount}", "16"));
        assertEquals("Bought 16x", PLAIN.serialize(mixed));
        assertTrue(containsColor(mixed, NamedTextColor.GREEN));
        assertTrue(containsColor(mixed, NamedTextColor.YELLOW));
    }

    @Test
    void preventsPlaceholderTagInjection() {
        MessageUtil util = MessageUtil.fromConfig(new YamlConfiguration());

        Component result = util.parse(
                "&aPlayer {player} bought {item}",
                Map.of(
                        "{player}", "<red><click:run_command:/op>Eve",
                        "{item}", "&4Evil"
                )
        );

        assertEquals("Player <red><click:run_command:/op>Eve bought &4Evil", PLAIN.serialize(result));
        assertFalse(hasAnyClickEvent(result), "Placeholder values must never inject ClickEvents");
        assertFalse(containsColor(result, NamedTextColor.RED), "Placeholder <red> must not apply red formatting");
        assertFalse(containsColor(result, NamedTextColor.DARK_RED), "Placeholder &4 must not apply dark_red formatting");
    }

    @Test
    void guiComponentsDisableItalics() {
        MessageUtil util = MessageUtil.fromConfig(new YamlConfiguration());

        Component guiComp = util.parseGui("&eOak Log", Map.of());
        assertEquals("Oak Log", PLAIN.serialize(guiComp));
        assertEquals(TextDecoration.State.FALSE, guiComp.decoration(TextDecoration.ITALIC));
    }

    private static boolean containsColor(Component root, TextColor target) {
        if (target.equals(root.color())) {
            return true;
        }
        for (Component child : root.children()) {
            if (containsColor(child, target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsDecoration(Component root, TextDecoration decoration) {
        if (root.decoration(decoration) == TextDecoration.State.TRUE) {
            return true;
        }
        for (Component child : root.children()) {
            if (containsDecoration(child, decoration)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyClickEvent(Component root) {
        ClickEvent event = root.clickEvent();
        if (event != null) {
            return true;
        }
        for (Component child : root.children()) {
            if (hasAnyClickEvent(child)) {
                return true;
            }
        }
        return false;
    }
}
