package ua.portfolio.simplecrates.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import ua.portfolio.simplecrates.service.CrateService;
import ua.portfolio.simplecrates.service.CrateService.DailyClaimResult;
import ua.portfolio.simplecrates.util.MessageUtil;

import java.util.Map;

/**
 * Handles /daily streak reward command.
 */
public class DailyCommand implements CommandExecutor {

    private final CrateService service;
    private final MessageUtil messages;

    public DailyCommand(CrateService service, MessageUtil messages) {
        this.service = service;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "player-only");
            return true;
        }
        if (!player.hasPermission("simplecrates.daily")) {
            messages.send(player, "no-permission");
            return true;
        }
        DailyClaimResult res = service.claimDaily(player, System.currentTimeMillis());
        if (res.disabled()) {
            messages.send(player, "daily-disabled");
            return true;
        }
        if (!res.success()) {
            messages.send(player, "daily-cooldown", Map.of(
                    "remaining", CrateService.formatDuration(res.remainingMs())
            ));
            return true;
        }
        messages.send(player, "daily-claimed", Map.of(
                "name", res.reward().displayName(),
                "day", String.valueOf(res.streakDay())
        ));
        return true;
    }
}
