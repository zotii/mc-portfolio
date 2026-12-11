package ua.portfolio.simplecrates.command;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import ua.portfolio.simplecrates.SimpleCratesPlugin;
import ua.portfolio.simplecrates.config.CrateConfig;
import ua.portfolio.simplecrates.model.CrateModels.BlockKey;
import ua.portfolio.simplecrates.model.CrateModels.CrateDefinition;
import ua.portfolio.simplecrates.service.CrateService;
import ua.portfolio.simplecrates.storage.SqliteCrateStorage;
import ua.portfolio.simplecrates.util.MessageUtil;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Handles /crate <list|keys|preview|open|givekey|setblock|delblock|reload>.
 */
public class CrateCommand implements TabExecutor {

    private final SimpleCratesPlugin plugin;
    private final CrateConfig config;
    private final SqliteCrateStorage storage;
    private final CrateService service;
    private final MessageUtil messages;

    public CrateCommand(
            SimpleCratesPlugin plugin,
            CrateConfig config,
            SqliteCrateStorage storage,
            CrateService service,
            MessageUtil messages
    ) {
        this.plugin = plugin;
        this.config = config;
        this.storage = storage;
        this.service = service;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            messages.send(sender, "usage-crate");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list" -> handleList(sender);
            case "keys" -> handleKeys(sender, args);
            case "preview" -> handlePreview(sender, args);
            case "open" -> handleOpen(sender, args);
            case "givekey" -> handleGiveKey(sender, args);
            case "setblock" -> handleSetBlock(sender, args);
            case "delblock" -> handleDelBlock(sender);
            case "reload" -> handleReload(sender);
            default -> messages.send(sender, "usage-crate");
        }
        return true;
    }

    private void handleList(CommandSender sender) {
        if (!sender.hasPermission("simplecrates.use")) {
            messages.send(sender, "no-permission");
            return;
        }
        messages.send(sender, "crate-list-header");
        for (CrateDefinition crate : config.getCrates()) {
            messages.send(sender, "crate-list-entry", Map.of(
                    "id", crate.id(),
                    "name", crate.displayName(),
                    "rewards", String.valueOf(crate.rewards().size())
            ));
        }
    }

    private void handleKeys(CommandSender sender, String[] args) {
        if (!sender.hasPermission("simplecrates.use")) {
            messages.send(sender, "no-permission");
            return;
        }
        UUID targetUuid;
        String targetName;
        if (args.length >= 2) {
            if (!sender.hasPermission("simplecrates.admin")) {
                messages.send(sender, "no-permission");
                return;
            }
            Player online = Bukkit.getPlayerExact(args[1]);
            if (online != null) {
                targetUuid = online.getUniqueId();
                targetName = online.getName();
            } else {
                targetUuid = offlineUuid(args[1]);
                if (targetUuid == null) {
                    messages.send(sender, "player-not-found", Map.of("player", args[1]));
                    return;
                }
                targetName = args[1];
            }
        } else {
            if (!(sender instanceof Player player)) {
                messages.send(sender, "player-only");
                return;
            }
            targetUuid = player.getUniqueId();
            targetName = player.getName();
        }

        Map<String, Integer> keys = storage.getAllVirtualKeys(targetUuid);
        if (keys.isEmpty()) {
            messages.send(sender, "keys-empty", Map.of("player", targetName));
            return;
        }
        messages.send(sender, "keys-header", Map.of("player", targetName));
        for (Map.Entry<String, Integer> entry : keys.entrySet()) {
            CrateDefinition crate = config.getCrate(entry.getKey());
            String name = crate != null ? crate.displayName() : entry.getKey();
            messages.send(sender, "keys-entry", Map.of(
                    "name", name,
                    "amount", String.valueOf(entry.getValue())
            ));
        }
    }

    private void handlePreview(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return;
        }
        if (!player.hasPermission("simplecrates.use")) {
            messages.send(player, "no-permission");
            return;
        }
        if (args.length < 2) {
            messages.send(player, "usage-preview");
            return;
        }
        CrateDefinition crate = config.getCrate(args[1]);
        if (crate == null) {
            messages.send(player, "crate-not-found", Map.of("crate", args[1]));
            return;
        }
        service.openPreviewGui(player, crate);
    }

    private void handleOpen(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return;
        }
        if (!player.hasPermission("simplecrates.use")) {
            messages.send(player, "no-permission");
            return;
        }
        if (args.length < 2) {
            messages.send(player, "usage-open");
            return;
        }
        CrateDefinition crate = config.getCrate(args[1]);
        if (crate == null) {
            messages.send(player, "crate-not-found", Map.of("crate", args[1]));
            return;
        }
        service.tryOpenCrate(player, crate);
    }

    private void handleGiveKey(CommandSender sender, String[] args) {
        if (!sender.hasPermission("simplecrates.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        if (args.length < 3) {
            messages.send(sender, "usage-givekey");
            return;
        }
        String targetArg = args[1];
        CrateDefinition crate = config.getCrate(args[2]);
        if (crate == null) {
            messages.send(sender, "crate-not-found", Map.of("crate", args[2]));
            return;
        }
        int amount = 1;
        if (args.length >= 4) {
            try {
                amount = Integer.parseInt(args[3]);
            } catch (NumberFormatException ex) {
                messages.send(sender, "invalid-amount");
                return;
            }
            if (amount <= 0 || amount > 1000) {
                messages.send(sender, "invalid-amount");
                return;
            }
        }

        String mode = args.length >= 5 ? args[4].toLowerCase(Locale.ROOT) : "auto";
        Player online = Bukkit.getPlayerExact(targetArg);

        if ("physical".equals(mode) || ("auto".equals(mode) && online != null)) {
            if (online == null) {
                messages.send(sender, "player-not-found", Map.of("player", targetArg));
                return;
            }
            service.givePhysicalKeys(online, crate, amount);
            messages.send(sender, "givekey-sender", Map.of(
                    "amount", String.valueOf(amount),
                    "mode", "physical",
                    "crate", crate.displayName(),
                    "player", online.getName()
            ));
            messages.send(online, "givekey-target", Map.of(
                    "amount", String.valueOf(amount),
                    "mode", "physical",
                    "crate", crate.displayName()
            ));
        } else {
            UUID targetUuid = online != null ? online.getUniqueId() : offlineUuid(targetArg);
            if (targetUuid == null) {
                messages.send(sender, "player-not-found", Map.of("player", targetArg));
                return;
            }
            String targetName = online != null ? online.getName() : targetArg;
            storage.addVirtualKeys(targetUuid, crate.id(), amount);
            messages.send(sender, "givekey-sender", Map.of(
                    "amount", String.valueOf(amount),
                    "mode", "virtual",
                    "crate", crate.displayName(),
                    "player", targetName
            ));
            if (online != null) {
                messages.send(online, "givekey-target", Map.of(
                        "amount", String.valueOf(amount),
                        "mode", "virtual",
                        "crate", crate.displayName()
                ));
            }
        }
    }

    private void handleSetBlock(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return;
        }
        if (!player.hasPermission("simplecrates.admin")) {
            messages.send(player, "no-permission");
            return;
        }
        if (args.length < 2) {
            messages.send(player, "usage-setblock");
            return;
        }
        CrateDefinition crate = config.getCrate(args[1]);
        if (crate == null) {
            messages.send(player, "crate-not-found", Map.of("crate", args[1]));
            return;
        }
        Block target = player.getTargetBlockExact(6);
        if (target == null || target.getType().isAir()) {
            messages.send(player, "no-target-block");
            return;
        }
        config.bindBlock(new BlockKey(target.getWorld().getName(), target.getX(), target.getY(), target.getZ()), crate.id());
        messages.send(player, "block-bound", Map.of("crate", crate.displayName()));
    }

    private void handleDelBlock(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return;
        }
        if (!player.hasPermission("simplecrates.admin")) {
            messages.send(player, "no-permission");
            return;
        }
        Block target = player.getTargetBlockExact(6);
        if (target == null || target.getType().isAir()) {
            messages.send(player, "no-target-block");
            return;
        }
        boolean removed = config.unbindBlock(new BlockKey(target.getWorld().getName(), target.getX(), target.getY(), target.getZ()));
        messages.send(player, removed ? "block-removed" : "block-not-crate");
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission("simplecrates.admin")) {
            messages.send(sender, "no-permission");
            return;
        }
        plugin.reloadAll();
        messages.send(sender, "reload-success");
    }

    private static UUID offlineUuid(String playerName) {
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(playerName);
        if (cached != null) {
            return cached.getUniqueId();
        }
        if (!Bukkit.getOnlineMode()) {
            return UUID.nameUUIDFromBytes(("OfflinePlayer:" + playerName).getBytes(StandardCharsets.UTF_8));
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("list", "keys", "preview", "open"));
            if (sender.hasPermission("simplecrates.admin")) {
                subs.addAll(List.of("givekey", "setblock", "delblock", "reload"));
            }
            for (String s : subs) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("preview") || sub.equals("open")
                    || (sub.equals("setblock") && sender.hasPermission("simplecrates.admin"))) {
                for (CrateDefinition c : config.getCrates()) {
                    if (c.id().startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(c.id());
                    }
                }
            } else if ((sub.equals("givekey") || sub.equals("keys")) && sender.hasPermission("simplecrates.admin")) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(p.getName());
                    }
                }
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("givekey") && sender.hasPermission("simplecrates.admin")) {
            for (CrateDefinition c : config.getCrates()) {
                if (c.id().startsWith(args[2].toLowerCase(Locale.ROOT))) {
                    out.add(c.id());
                }
            }
        } else if (args.length == 5 && args[0].equalsIgnoreCase("givekey") && sender.hasPermission("simplecrates.admin")) {
            for (String m : List.of("physical", "virtual")) {
                if (m.startsWith(args[4].toLowerCase(Locale.ROOT))) {
                    out.add(m);
                }
            }
        }
        return out;
    }
}
