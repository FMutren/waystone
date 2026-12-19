package top.fmutren.waystone.service;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import top.fmutren.waystone.WaystonePlugin;
import top.fmutren.waystone.data.Coord;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 长按右键检测。
 *
 * Minecraft 客户端在持续按住右键时会周期性重复发送交互包，这里用同一个方块坐标上的重复交互
 * 来计算“按住”的时长；单次点击只会显示一条提示，不会打开界面。
 */
public final class LongPressService {

    private record Press(String key, long firstMs, long lastMs) {
    }

    private final WaystonePlugin plugin;
    private final Map<UUID, Press> presses = new ConcurrentHashMap<>();

    public LongPressService(WaystonePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * @return true 表示已达到长按时长，可以打开界面；false 表示继续等待/这是单次点击
     */
    public boolean shouldOpen(Player player, Location baseLocation) {
        return shouldOpen(player, Coord.of(baseLocation).toString());
    }

    public boolean shouldOpen(Player player, String key) {
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        long threshold = plugin.config().holdRightClickMillis();
        long window = Math.max(900L, threshold + 400L);

        Press previous = presses.get(uuid);
        if (previous == null || !previous.key().equals(key) || now - previous.lastMs() > window) {
            presses.put(uuid, new Press(key, now, now));
            player.sendActionBar(plugin.config().message("hold-hint"));
            return false;
        }
        if (now - previous.firstMs() >= threshold) {
            presses.remove(uuid);
            return true;
        }
        presses.put(uuid, new Press(key, previous.firstMs(), now));
        return false;
    }

    public void clear(UUID uuid) {
        presses.remove(uuid);
    }
}
