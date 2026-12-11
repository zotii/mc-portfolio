package ua.portfolio.shopgui;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import ua.portfolio.shopgui.command.ShopCommand;
import ua.portfolio.shopgui.config.ShopConfig;
import ua.portfolio.shopgui.economy.EconomyHook;
import ua.portfolio.shopgui.gui.ShopMenuService;
import ua.portfolio.shopgui.listener.ShopInventoryListener;
import ua.portfolio.shopgui.util.MessageUtil;

public class ShopGuiPlugin extends JavaPlugin {

    private ShopConfig shopConfig;
    private MessageUtil messageUtil;
    private EconomyHook economyHook;
    private ShopMenuService menuService;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.messageUtil = new MessageUtil(this);
        this.messageUtil.reload();

        this.shopConfig = new ShopConfig(getLogger());
        this.shopConfig.load(getConfig());

        this.economyHook = new EconomyHook(getLogger());
        if (!this.economyHook.refresh()) {
            getLogger().warning("No Vault Economy provider found yet; waiting for registration.");
        }

        this.menuService = new ShopMenuService(this, shopConfig, economyHook, messageUtil);

        getServer().getPluginManager().registerEvents(
                new ShopInventoryListener(this, shopConfig, menuService, economyHook, messageUtil),
                this
        );

        PluginCommand shopCmd = getCommand("shop");
        if (shopCmd != null) {
            ShopCommand commandExecutor = new ShopCommand(this, menuService, economyHook, messageUtil);
            shopCmd.setExecutor(commandExecutor);
            shopCmd.setTabCompleter(commandExecutor);
        } else {
            getLogger().severe("Command 'shop' is missing from plugin.yml!");
        }
    }

    @Override
    public void onDisable() {
        if (menuService != null) {
            menuService.closeAllShopInventories(null);
        }
    }

    public void reloadShop() {
        if (menuService != null) {
            menuService.closeAllShopInventories("shop-reloaded-closed");
        }
        reloadConfig();
        shopConfig.load(getConfig());
        messageUtil.reload();
        economyHook.ensureHooked();
    }

    public ShopConfig shopConfig() {
        return shopConfig;
    }

    public MessageUtil messageUtil() {
        return messageUtil;
    }

    public EconomyHook economyHook() {
        return economyHook;
    }

    public ShopMenuService menuService() {
        return menuService;
    }
}
