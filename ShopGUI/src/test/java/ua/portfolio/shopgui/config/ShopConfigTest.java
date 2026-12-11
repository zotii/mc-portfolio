package ua.portfolio.shopgui.config;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class ShopConfigTest {

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static Logger capturingLogger(List<String> warnings) {
        Logger logger = Logger.getLogger("ShopConfigTest-" + System.nanoTime());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getLevel().getName() + ": " + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private static YamlConfiguration yaml(String content) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(content);
        return config;
    }

    @Test
    void loadsStarterCategoriesAndItems() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));

        YamlConfiguration config = new YamlConfiguration();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in, "Starter config.yml resource must exist on test classpath");
            config.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }

        shopConfig.load(config);

        assertTrue(warnings.isEmpty(), "Starter config.yml should load with zero warnings, got: " + warnings);
        assertEquals(27, shopConfig.gui().mainSize());
        assertTrue(shopConfig.gui().filler().enabled());
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, shopConfig.gui().filler().material());
        assertEquals(Material.ARROW, shopConfig.gui().backButton().material());

        assertEquals(4, shopConfig.categories().size());
        assertNotNull(shopConfig.category("blocks"));
        assertNotNull(shopConfig.category("tools"));
        assertNotNull(shopConfig.category("food"));
        assertNotNull(shopConfig.category("ores"));

        assertEquals(5, shopConfig.category("blocks").items().size());
        assertEquals(6, shopConfig.category("tools").items().size());
        assertEquals(4, shopConfig.category("food").items().size());
        assertEquals(5, shopConfig.category("ores").items().size());

        ShopConfig.ShopItem oakLog = shopConfig.category("blocks").itemsBySlot().get(10);
        assertNotNull(oakLog);
        assertEquals(Material.OAK_LOG, oakLog.material());
        assertEquals(16, oakLog.amount());
        assertEquals(32.0, oakLog.buyPrice());
        assertEquals(8.0, oakLog.sellPrice());
        assertTrue(oakLog.canBuy());
        assertTrue(oakLog.canSell());
    }

    @Test
    void invalidInventorySizesFallBack() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));

        YamlConfiguration cfg = yaml("""
                gui:
                  main-title: "Shop"
                  main-size: 10
                categories:
                  c1:
                    icon: STONE
                    slot: 0
                    size: 63
                    items:
                      i1:
                        material: STONE
                        slot: 0
                        amount: 1
                        buy-price: 5.0
                  c2:
                    icon: DIRT
                    slot: 1
                    size: 0
                    items:
                      i2:
                        material: DIRT
                        slot: 0
                        amount: 1
                        buy-price: 5.0
                  c3:
                    icon: SAND
                    slot: 2
                    size: -9
                    items:
                      i3:
                        material: SAND
                        slot: 0
                        amount: 1
                        buy-price: 5.0
                """);

        shopConfig.load(cfg);

        assertEquals(27, shopConfig.gui().mainSize());
        assertEquals(27, shopConfig.category("c1").size());
        assertEquals(27, shopConfig.category("c2").size());
        assertEquals(27, shopConfig.category("c3").size());
        assertFalse(warnings.isEmpty());
    }

    @Test
    void invalidAndNonItemMaterialsSkipped() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));

        YamlConfiguration cfg = yaml("""
                gui:
                  main-size: 27
                  filler:
                    enabled: true
                    material: WATER
                categories:
                  bad_cat:
                    icon: AIR
                    slot: 0
                  good_cat:
                    icon: STONE
                    slot: 1
                    size: 27
                    back-slot: 22
                    items:
                      fake:
                        material: NOT_A_REAL_MATERIAL
                        slot: 0
                        amount: 1
                        buy-price: 10.0
                      air:
                        material: AIR
                        slot: 1
                        amount: 1
                        buy-price: 10.0
                      water:
                        material: WATER
                        slot: 2
                        amount: 1
                        buy-price: 10.0
                      lava:
                        material: LAVA
                        slot: 3
                        amount: 1
                        buy-price: 10.0
                      valid:
                        material: COBBLESTONE
                        slot: 4
                        amount: 1
                        buy-price: 10.0
                """);

        shopConfig.load(cfg);

        assertEquals(Material.GRAY_STAINED_GLASS_PANE, shopConfig.gui().filler().material());
        assertNull(shopConfig.category("bad_cat"));
        assertNotNull(shopConfig.category("good_cat"));
        assertEquals(1, shopConfig.category("good_cat").items().size());
        assertEquals("valid", shopConfig.category("good_cat").itemsBySlot().get(4).id());
        assertTrue(warnings.size() >= 5);
    }

    @Test
    void outOfBoundsAndCollidingSlotsHandled() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));

        YamlConfiguration cfg = yaml("""
                gui:
                  main-size: 27
                categories:
                  oob_neg:
                    icon: STONE
                    slot: -1
                  oob_high:
                    icon: STONE
                    slot: 27
                  first:
                    icon: STONE
                    slot: 5
                    size: 27
                    back-slot: 99
                    items:
                      back_collision:
                        material: COAL
                        slot: 22
                        amount: 1
                        buy-price: 5.0
                      first_item:
                        material: IRON_INGOT
                        slot: 10
                        amount: 1
                        buy-price: 10.0
                      dup_item:
                        material: GOLD_INGOT
                        slot: 10
                        amount: 1
                        buy-price: 20.0
                  dup_cat:
                    icon: DIRT
                    slot: 5
                """);

        shopConfig.load(cfg);

        assertNull(shopConfig.category("oob_neg"));
        assertNull(shopConfig.category("oob_high"));
        assertNull(shopConfig.category("dup_cat"));
        ShopConfig.ShopCategory first = shopConfig.category("first");
        assertNotNull(first);
        assertEquals(22, first.backSlot());
        assertEquals(1, first.items().size());
        assertEquals("first_item", first.itemsBySlot().get(10).id());
    }

    @Test
    void invalidAmountsSkipped() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));

        YamlConfiguration cfg = yaml("""
                gui:
                  main-size: 27
                categories:
                  test:
                    icon: CHEST
                    slot: 0
                    size: 27
                    back-slot: 22
                    items:
                      zero:
                        material: STONE
                        slot: 0
                        amount: 0
                        buy-price: 10.0
                      neg:
                        material: STONE
                        slot: 1
                        amount: -5
                        buy-price: 10.0
                      over64:
                        material: STONE
                        slot: 2
                        amount: 65
                        buy-price: 10.0
                      over_tool:
                        material: DIAMOND_PICKAXE
                        slot: 3
                        amount: 2
                        buy-price: 100.0
                      over_pearl:
                        material: ENDER_PEARL
                        slot: 4
                        amount: 17
                        buy-price: 50.0
                      valid_pearl:
                        material: ENDER_PEARL
                        slot: 5
                        amount: 16
                        buy-price: 50.0
                """);

        shopConfig.load(cfg);

        ShopConfig.ShopCategory cat = shopConfig.category("test");
        assertNotNull(cat);
        assertEquals(1, cat.items().size());
        assertEquals("valid_pearl", cat.itemsBySlot().get(5).id());
    }

    @Test
    void nonPositiveNanInfinitePricesHandled() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));

        YamlConfiguration cfg = yaml("""
                gui:
                  main-size: 27
                categories:
                  test:
                    icon: EMERALD
                    slot: 0
                    size: 27
                    back-slot: 22
                    items:
                      zero_buy:
                        material: STONE
                        slot: 0
                        amount: 1
                        buy-price: 0.0
                      neg_buy:
                        material: STONE
                        slot: 1
                        amount: 1
                        buy-price: -10.0
                      nan_buy:
                        material: STONE
                        slot: 2
                        amount: 1
                        buy-price: .NaN
                      inf_buy:
                        material: STONE
                        slot: 3
                        amount: 1
                        buy-price: .Inf
                      nan_sell:
                        material: STONE
                        slot: 4
                        amount: 1
                        buy-price: 10.0
                        sell-price: .NaN
                      arbitrage:
                        material: DIAMOND
                        slot: 5
                        amount: 1
                        buy-price: 10.0
                        sell-price: 25.0
                """);

        shopConfig.load(cfg);

        ShopConfig.ShopCategory cat = shopConfig.category("test");
        assertNotNull(cat);
        assertEquals(1, cat.items().size());
        ShopConfig.ShopItem arbitrage = cat.itemsBySlot().get(5);
        assertNotNull(arbitrage);
        assertTrue(arbitrage.canBuy());
        assertFalse(arbitrage.canSell(), "Sell price > buy price must be disabled to prevent arbitrage");
    }

    @Test
    void missingCategoriesSectionSafeAndReloadIncrementsGeneration() throws Exception {
        List<String> warnings = new ArrayList<>();
        ShopConfig shopConfig = new ShopConfig(capturingLogger(warnings));
        assertEquals(0L, shopConfig.generation());

        shopConfig.load(yaml("""
                gui:
                  main-title: "Empty Shop"
                  main-size: 27
                """));

        assertEquals(1L, shopConfig.generation());
        assertTrue(shopConfig.categories().isEmpty());
        assertFalse(warnings.isEmpty());

        shopConfig.load(yaml("gui:\n  main-size: 27\n"));
        assertEquals(2L, shopConfig.generation());
    }
}
