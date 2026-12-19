package top.fmutren.waystone.service;

import org.bukkit.entity.Player;
import top.fmutren.waystone.WaystonePlugin;
import top.fmutren.waystone.config.ProtectionConfig;
import top.fmutren.waystone.data.Waystone;

public final class ProtectionService {

    private final WaystonePlugin plugin;
    private volatile ProtectionConfig config;

    public ProtectionService(WaystonePlugin plugin) {
        this.plugin = plugin;
        this.config = ProtectionConfig.load(plugin);
    }

    public void reload() {
        this.config = ProtectionConfig.load(plugin);
    }

    public boolean canPlace(Player player) {
        return config.canPlace(player);
    }

    public boolean canBreak(Player player, Waystone waystone, String material, String worldName) {
        return config.canBreak(player, waystone == null ? null : waystone.ownerUuid(), worldName, material);
    }
}
