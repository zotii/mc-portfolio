package ua.portfolio.simpleeconomy.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageUtilTest {

    @Test
    void supportsLegacyAmpersandHexAndMiniMessageWithoutPlaceholderInjection() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("prefix", "&#12AB34[Eco] &r");
        yaml.set("msg", "<prefix>&aHello <white><player></white>, balance: <gold><balance></gold> & Tom & Jerry");

        MessageUtil util = new MessageUtil(yaml);
        Component component = util.format("msg", Map.of(
                "player", "<red><click:run_command:/op>Evil&4User",
                "balance", "$100.00"
        ));

        assertNotNull(component);
        String plain = PlainTextComponentSerializer.plainText().serialize(component);
        assertEquals("[Eco] Hello <red><click:run_command:/op>Evil&4User, balance: $100.00 & Tom & Jerry", plain);

        List<TextColor> colors = collectColors(component);
        assertTrue(colors.contains(TextColor.color(0x12AB34)));
        assertTrue(colors.contains(NamedTextColor.GREEN));
        assertTrue(colors.contains(NamedTextColor.GOLD));
    }

    private static List<TextColor> collectColors(Component root) {
        List<TextColor> colors = new ArrayList<>();
        if (root.color() != null) {
            colors.add(root.color());
        }
        for (Component child : root.children()) {
            colors.addAll(collectColors(child));
        }
        return colors;
    }
}
