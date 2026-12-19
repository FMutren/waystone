package top.fmutren.waystone.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import top.fmutren.waystone.WaystonePlugin;

public final class WaystoneCommand implements CommandExecutor {

    private final WaystonePlugin plugin;

    public WaystoneCommand(WaystonePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("waystone.admin")) {
            sender.sendMessage(plugin.config().message("no-permission-command"));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadAll();
            sender.sendMessage(plugin.config().message("reloaded"));
            return true;
        }
        sender.sendMessage(plugin.config().message("usage"));
        return true;
    }
}
