package ua.portfolio.shopgui.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.shopgui.ShopGuiPlugin;
import ua.portfolio.shopgui.economy.EconomyHook;
import ua.portfolio.shopgui.gui.ShopMenuService;
import ua.portfolio.shopgui.util.MessageUtil;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class ShopCommand implements TabExecutor {

    private final ShopGuiPlugin plugin;
    private final ShopMenuService menuService;
    private final EconomyHook economyHook;
    private final MessageUtil messageUtil;

    public ShopCommand(
            ShopGuiPlugin plugin,
            ShopMenuService menuService,
            EconomyHook economyHook,
            MessageUtil messageUtil
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.menuService = Objects.requireNonNull(menuService, "menuService");
        this.economyHook = Objects.requireNonNull(economyHook, "economyHook");
        this.messageUtil = Objects.requireNonNull(messageUtil, "messageUtil");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                messageUtil.send(sender, "player-only");
                return true;
            }
            if (!player.hasPermission("shopgui.use")) {
                messageUtil.send(player, "no-permission");
                return true;
            }
            economyHook.ensureHooked();
            menuService.openMainMenu(player);
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("shopgui.admin")) {
                messageUtil.send(sender, "no-permission");
                return true;
            }
            plugin.reloadShop();
            messageUtil.send(sender, "reload-success");
            return true;
        }

        messageUtil.send(sender, "usage");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission("shopgui.admin")) {
            if ("reload".startsWith(args[0].toLowerCase(Locale.ROOT))) {
                return List.of("reload");
            }
        }
        return List.of();
    }
}
