package top.fmutren.waystone.service;

import net.momirealms.craftengine.bukkit.api.CraftEngineBlocks;
import net.momirealms.craftengine.core.block.ImmutableBlockState;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import top.fmutren.waystone.WaystonePlugin;
import top.fmutren.waystone.config.PluginConfig;
import top.fmutren.waystone.data.Waystone;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class TeleportService {

    private final WaystonePlugin plugin;
    private final Map<UUID, Long> cooldownUntil = new ConcurrentHashMap<>();
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();

    public TeleportService(WaystonePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 发起传送请求。返回 true 表示已接受并开始异步处理，调用方可以关闭界面。
     */
    public boolean request(Player player, Waystone target) {
        return request(player, target, null);
    }

    /**
     * @param onSuccess 传送真正成功（teleportAsync 成功返回）后才在主线程执行的回调，可为 null
     */
    public boolean request(Player player, Waystone target, Runnable onSuccess) {
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        Long until = cooldownUntil.get(uuid);
        if (until != null && until > now) {
            long seconds = (until - now + 999L) / 1000L;
            player.sendMessage(plugin.config().message("cooldown", "%seconds%", String.valueOf(seconds)));
            return false;
        }
        if (!pending.add(uuid)) {
            player.sendMessage(plugin.config().message("teleport-pending"));
            return false;
        }
        World world = Bukkit.getWorld(target.world());
        if (world == null) {
            pending.remove(uuid);
            player.sendMessage(plugin.config().message("teleport-target-invalid"));
            return false;
        }
        world.getChunkAtAsync(target.x() >> 4, target.z() >> 4, true).thenAccept(chunk ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    try {
                        attemptTeleport(player, target, world, onSuccess);
                    } catch (Throwable t) {
                        pending.remove(uuid);
                        plugin.getLogger().log(Level.SEVERE, "传送处理发生异常: " + target.coord().display(), t);
                        if (player.isOnline()) {
                            player.sendMessage(plugin.config().message("teleport-failed"));
                        }
                    }
                })
        ).exceptionally(ex -> {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                pending.remove(uuid);
                if (player.isOnline()) {
                    player.sendMessage(plugin.config().message("teleport-target-invalid"));
                }
            });
            plugin.getLogger().log(Level.WARNING, "加载传送目标区块失败: " + target.coord().display(), ex);
            return null;
        });
        return true;
    }

    private void attemptTeleport(Player player, Waystone target, World world, Runnable onSuccess) {
        UUID uuid = player.getUniqueId();
        if (!player.isOnline()) {
            pending.remove(uuid);
            return;
        }
        Block block = world.getBlockAt(target.x(), target.y(), target.z());
        ImmutableBlockState state = CraftEngineBlocks.getCustomBlockState(block);
        PluginConfig.WaystoneDefinition definition = plugin.config().waystone(target.material());
        String actualBlockId = state == null ? null
                : state.owner().value().id().namespace() + ":" + state.owner().value().id().value();
        boolean valid = state != null
                && definition != null
                && definition.type() == target.type()
                && actualBlockId != null
                && (actualBlockId.equalsIgnoreCase(target.material())
                || (definition.hasActiveVariant() && actualBlockId.equalsIgnoreCase(definition.activeBlockId())));
        if (!valid) {
            pending.remove(uuid);
            plugin.manager().removeWaystone(target);
            player.sendMessage(plugin.config().message("teleport-target-invalid"));
            return;
        }
        plugin.barrier().ensureUpperBarrier(block.getLocation());
        Location safe = findSafeLocation(world, target.x(), target.y(), target.z(),
                player.getLocation().getYaw(), player.getLocation().getPitch());
        if (safe == null) {
            pending.remove(uuid);
            player.sendMessage(plugin.config().message("teleport-no-safe-location"));
            return;
        }
        plugin.effects().teleportDepart(player, player.getLocation());
        player.teleportAsync(safe, PlayerTeleportEvent.TeleportCause.PLUGIN).whenComplete((success, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    pending.remove(uuid);
                    if (error != null || !Boolean.TRUE.equals(success)) {
                        if (player.isOnline()) {
                            player.sendMessage(plugin.config().message("teleport-failed"));
                        }
                        if (error != null) {
                            plugin.getLogger().log(Level.WARNING, "传送到石碑失败: " + target.coord().display(), error);
                        }
                        return;
                    }
                    long cooldownMillis = (long) (plugin.config().cooldownSeconds() * 1000.0);
                    cooldownUntil.put(uuid, System.currentTimeMillis() + cooldownMillis);
                    if (onSuccess != null) {
                        try {
                            onSuccess.run();
                        } catch (Throwable t) {
                            plugin.getLogger().log(Level.WARNING, "传送成功回调执行失败", t);
                        }
                    }
                    if (player.isOnline()) {
                        plugin.effects().teleportArrive(player, player.getLocation());
                        player.sendMessage(plugin.config().message("teleport-success", "%name%", target.name()));
                    }
                })
        );
    }

    private Location findSafeLocation(World world, int baseX, int baseY, int baseZ, float yaw, float pitch) {
        // 优先尝试石碑周围的 8 格（四个正向 + 四个斜向），最后才尝试石碑正上方
        int[][] sideOffsets = {
                {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
        };
        // 优先尝试站在石碑周围的 8 格：先与石碑同一层（玩家脚部高度 = 石碑方块所在高度），
        // 再尝试高一格/两格；最后才回退到石碑正上方（屏障之上的视觉顶部）。
        for (int dy = 0; dy <= 2; dy++) {
            for (int[] offset : sideOffsets) {
                Location safe = safeAt(world, baseX + offset[0], baseY + dy, baseZ + offset[1], yaw, pitch);
                if (safe != null) {
                    return safe;
                }
            }
        }
        for (int dy = 1; dy <= 3; dy++) {
            Location safe = safeAt(world, baseX, baseY + dy, baseZ, yaw, pitch);
            if (safe != null) {
                return safe;
            }
        }
        return null;
    }

    private Location safeAt(World world, int x, int y, int z, float yaw, float pitch) {
        if (y < world.getMinHeight() + 1 || y + 1 >= world.getMaxHeight()) {
            return null;
        }
        Block feet = world.getBlockAt(x, y, z);
        Block head = world.getBlockAt(x, y + 1, z);
        Block below = world.getBlockAt(x, y - 1, z);
        if (isClear(feet) && isClear(head) && isSolidGround(below)) {
            return new Location(world, x + 0.5, y, z + 0.5, yaw, pitch);
        }
        return null;
    }

    private boolean isClear(Block block) {
        Material type = block.getType();
        if (block.isLiquid()) {
            return false;
        }
        if (type == Material.FIRE || type == Material.SOUL_FIRE || type == Material.CACTUS
                || type == Material.SWEET_BERRY_BUSH || type == Material.POWDER_SNOW) {
            return false;
        }
        return block.isPassable();
    }

    private boolean isSolidGround(Block block) {
        Material type = block.getType();
        if (block.isLiquid() || !type.isSolid()) {
            return false;
        }
        return type != Material.MAGMA_BLOCK && type != Material.CAMPFIRE && type != Material.SOUL_CAMPFIRE
                && type != Material.CACTUS && type != Material.SWEET_BERRY_BUSH && type != Material.POWDER_SNOW;
    }

    public void clearPlayer(UUID uuid) {
        pending.remove(uuid);
    }
}
