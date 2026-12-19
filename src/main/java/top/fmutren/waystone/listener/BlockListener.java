package top.fmutren.waystone.listener;

import net.momirealms.craftengine.bukkit.api.CraftEngineBlocks;
import net.momirealms.craftengine.bukkit.api.CraftEngineItems;
import net.momirealms.craftengine.bukkit.api.event.CustomBlockBreakEvent;
import net.momirealms.craftengine.bukkit.api.event.CustomBlockInteractEvent;
import net.momirealms.craftengine.bukkit.api.event.CustomBlockPlaceEvent;
import net.momirealms.craftengine.core.block.ImmutableBlockState;
import net.momirealms.craftengine.core.entity.player.InteractionHand;
import net.momirealms.craftengine.core.util.Key;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import top.fmutren.waystone.WaystonePlugin;
import top.fmutren.waystone.config.PluginConfig.WaystoneDefinition;
import top.fmutren.waystone.data.Coord;
import top.fmutren.waystone.data.Waystone;
import top.fmutren.waystone.data.WaystoneType;
import top.fmutren.waystone.gui.MenuContext;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class BlockListener implements Listener {

    private final WaystonePlugin plugin;
    private final Map<UUID, Long> warpStoneCooldownUntil = new ConcurrentHashMap<>();
    /** 玩家当前按住传送石开始使用的时刻；仅在检测到“正在使用传送石”时保留 */
    private final Map<UUID, Long> warpStoneHoldStart = new ConcurrentHashMap<>();
    private volatile boolean stopUsingSyncFailed;

    public BlockListener(WaystonePlugin plugin) {
        this.plugin = plugin;
    }

    private static String blockId(Key key) {
        return (key.namespace() + ":" + key.value()).toLowerCase(Locale.ROOT);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlaceCheck(CustomBlockPlaceEvent event) {
        String blockId = blockId(event.customBlock().id());
        WaystoneDefinition definition = plugin.config().waystone(blockId);
        if (definition == null) {
            return;
        }
        Player player = event.player();
        if (!plugin.protection().canPlace(player)) {
            event.setCancelled(true);
            player.sendMessage(plugin.config().message("place-denied"));
            return;
        }
        // 石碑视觉/碰撞为两格高：正上方需要一格空间用于放置屏障碰撞块
        if (!plugin.barrier().hasHeadroom(event.bukkitBlock().getLocation())) {
            event.setCancelled(true);
            player.sendMessage(plugin.config().message("place-needs-space"));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceRegister(CustomBlockPlaceEvent event) {
        String blockId = blockId(event.customBlock().id());
        WaystoneDefinition definition = plugin.config().waystone(blockId);
        if (definition == null) {
            return;
        }
        Player player = event.player();
        Location location = event.bukkitBlock().getLocation();
        String baseBlockId = definition.blockId();
        plugin.manager().createOrReplace(definition.type(), definition.family(), baseBlockId, Coord.of(location),
                        player.getUniqueId(), player.getName(), definition.name(),
                        definition.type() == WaystoneType.NORMAL)
                .whenComplete((waystone, error) -> {
                    if (error != null) {
                        plugin.getLogger().log(Level.SEVERE,
                                "记录放置的传送石碑失败: " + baseBlockId + " @ " + Coord.of(location).display(), error);
                    }
                });
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.barrier().ensureUpperBarrier(location));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakCheck(CustomBlockBreakEvent event) {
        String blockId = blockId(event.customBlock().id());
        WaystoneDefinition definition = plugin.config().waystone(blockId);
        if (definition == null) {
            return;
        }
        Player player = event.getPlayer();
        Location location = event.bukkitBlock().getLocation();
        Waystone waystone = plugin.manager().get(Coord.of(location));
        if (!plugin.protection().canBreak(player, waystone, definition.blockId(), location.getWorld().getName())) {
            event.setCancelled(true);
            player.sendMessage(plugin.config().message("break-denied"));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreakRemove(CustomBlockBreakEvent event) {
        String blockId = blockId(event.customBlock().id());
        WaystoneDefinition definition = plugin.config().waystone(blockId);
        if (definition == null) {
            return;
        }
        Location location = event.bukkitBlock().getLocation();
        Waystone waystone = plugin.manager().get(Coord.of(location));
        if (waystone != null) {
            plugin.barrier().removeUpperBarrier(location);
            plugin.manager().removeWaystone(waystone);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(CustomBlockInteractEvent event) {
        if (event.action() != CustomBlockInteractEvent.Action.RIGHT_CLICK) {
            return;
        }
        if (event.hand() != InteractionHand.MAIN_HAND) {
            return;
        }
        String blockId = blockId(event.customBlock().id());
        WaystoneDefinition definition = plugin.config().waystone(blockId);
        if (definition == null) {
            return;
        }
        event.setCancelled(true);
        Location location = event.bukkitBlock().getLocation();
        Player player = event.player();
        plugin.barrier().ensureUpperBarrier(location);
        plugin.gui().openFromBlock(player, definition, definition.blockId(), location);
    }

    /**
     * 右键上方屏障（对应视觉上的上半部分）时，和右键基石一样打开界面。
     */
    @EventHandler
    public void onUpperBarrierInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null || clicked.getType() != Material.BARRIER) {
            return;
        }
        Location baseLocation = clicked.getLocation().subtract(0, 1, 0);
        Waystone waystone = plugin.manager().get(Coord.of(baseLocation));
        if (waystone == null) {
            return;
        }
        WaystoneDefinition definition = plugin.config().waystone(waystone.material());
        if (definition == null) {
            return;
        }
        Block baseBlock = baseLocation.getBlock();
        ImmutableBlockState state = CraftEngineBlocks.getCustomBlockState(baseBlock);
        String actualBaseId = state == null ? null : blockId(state.owner().value().id());
        boolean matchesBase = actualBaseId != null && (actualBaseId.equalsIgnoreCase(waystone.material())
                || (definition.hasActiveVariant() && actualBaseId.equalsIgnoreCase(definition.activeBlockId())));
        if (!matchesBase) {
            // 基石已被其他方式移除，顺手清理残留屏障和记录
            clicked.setType(Material.AIR, false);
            plugin.manager().removeWaystone(waystone);
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        plugin.gui().openFromBlock(player, definition, definition.blockId(), baseLocation);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onUpperBarrierBreakCheck(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.BARRIER) {
            return;
        }
        Location baseLocation = block.getLocation().subtract(0, 1, 0);
        Waystone waystone = plugin.manager().get(Coord.of(baseLocation));
        if (waystone == null) {
            return;
        }
        if (plugin.config().waystone(waystone.material()) == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!plugin.protection().canBreak(player, waystone, waystone.material(), baseLocation.getWorld().getName())) {
            event.setCancelled(true);
            player.sendMessage(plugin.config().message("break-denied"));
        }
    }

    /**
     * 创造模式玩家直接破坏上方屏障时，把基石方块一并移除并掉落物品。
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUpperBarrierBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.BARRIER) {
            return;
        }
        Location baseLocation = block.getLocation().subtract(0, 1, 0);
        Waystone waystone = plugin.manager().get(Coord.of(baseLocation));
        if (waystone == null || plugin.config().waystone(waystone.material()) == null) {
            return;
        }
        Block baseBlock = baseLocation.getBlock();
        ImmutableBlockState state = CraftEngineBlocks.getCustomBlockState(baseBlock);
        String actualBaseId = state == null ? null : blockId(state.owner().value().id());
        WaystoneDefinition definition = plugin.config().waystone(waystone.material());
        boolean matchesBase = actualBaseId != null && (actualBaseId.equalsIgnoreCase(waystone.material())
                || (definition != null && definition.hasActiveVariant() && actualBaseId.equalsIgnoreCase(definition.activeBlockId())));
        if (matchesBase) {
            boolean drop = event.getPlayer().getGameMode() != GameMode.CREATIVE;
            CraftEngineBlocks.remove(baseBlock, event.getPlayer(), false, drop, true);
        }
        plugin.manager().removeWaystone(waystone);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        handleExplosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        handleExplosion(event.blockList());
    }

    private void handleExplosion(List<Block> blocks) {
        for (Block block : blocks) {
            ImmutableBlockState state = CraftEngineBlocks.getCustomBlockState(block);
            if (state == null) {
                continue;
            }
            String blockId = blockId(state.owner().value().id());
            if (plugin.config().waystone(blockId) == null) {
                continue;
            }
            Location location = block.getLocation();
            Waystone waystone = plugin.manager().get(Coord.of(location));
            if (waystone != null) {
                plugin.manager().removeWaystone(waystone);
            }
            plugin.barrier().removeUpperBarrier(location);
        }
    }

    private boolean isWarpStone(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        String warpItemId = plugin.config().warpStoneItem();
        if (warpItemId == null || warpItemId.isBlank()) {
            return false;
        }
        try {
            Key customId = CraftEngineItems.getCustomItemId(item);
            if (customId == null) {
                return false;
            }
            String actualId = (customId.namespace() + ":" + customId.value()).toLowerCase(Locale.ROOT);
            return actualId.equals(warpItemId);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 传送石（合成所需物品）开始长按右键时给出提示；真正的长按判定由 tickWarpStoneUse 完成
     * （CE 物品的 consumable 组件只负责维持“使用中”状态）。冷却中不在这里提示，
     * 由 tickWarpStoneUse 立即停止使用并提示剩余冷却时间。
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWarpStoneUseHint(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (!isWarpStone(event.getItem())) {
            return;
        }
        Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        Long until = warpStoneCooldownUntil.get(player.getUniqueId());
        if (until != null && until > now) {
            // 冷却中由 tickWarpStoneUse 立即停止使用并提示冷却，这里不再重复提示
            return;
        }
        player.sendActionBar(plugin.config().message("hold-hint"));
    }

    /**
     * 每 tick 检查正在使用传送石的玩家。
     *
     * <p>传送石的 CE consumable 组件只负责让客户端进入“使用中”状态（consume_seconds 默认为 5 秒，
     * 大于长按时长）。插件在长按满 hold-right-click-millis 后先 clearActiveItem() 停止使用，
     * 再打开列表——这样客户端永远不会到达 consumable 完成时刻，也就不会播放吃完食物时的音效与粒子。
     * 打开列表本身不进入冷却；只有通过传送石列表成功传送到目标后，才由传送流程调用
     * startWarpStoneCooldown() 开始计时。已处于冷却中时检测到使用则立刻停止并提示，不打开界面。</p>
     */
    public void tickWarpStoneUse() {
        long now = System.currentTimeMillis();
        long holdMillis = plugin.config().holdRightClickMillis();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            UUID uuid = player.getUniqueId();
            if (!player.hasActiveItem() || !isWarpStone(player.getActiveItem())) {
                warpStoneHoldStart.remove(uuid);
                continue;
            }
            Long until = warpStoneCooldownUntil.get(uuid);
            if (until != null && until > now) {
                warpStoneHoldStart.remove(uuid);
                stopUsingItem(player);
                notifyWarpStoneCooldown(player, now);
                continue;
            }
            long started = warpStoneHoldStart.computeIfAbsent(uuid, key -> now);
            if (now - started >= holdMillis) {
                warpStoneHoldStart.remove(uuid);
                stopUsingItem(player);
                useWarpStone(player, now);
            }
        }
    }

    /**
     * 服务端清理“使用中”状态，并额外通知该玩家自己的客户端同步退出使用状态。
     * clearActiveItem() 只调用服务端的 stopUsingItem()，玩家自己的客户端不会收到同步，
     * 打开箱子界面后仍会在背景中看到传送石处于“使用中”。
     */
    private void stopUsingItem(Player player) {
        player.clearActiveItem();
        syncStopUsingToClient(player);
    }

    /**
     * 只向该玩家自己发送一条 DATA_LIVING_ENTITY_FLAGS 的实体数据包，把 using-item 标志位清掉。
     * 客户端 LivingEntity.onSyncedDataUpdated 收到后会清空本地 useItem，不会触发吃完食物的音效/粒子。
     * 使用反射以保持对 Leaf/Paper 内部类零编译依赖。
     */
    private void syncStopUsingToClient(Player player) {
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            Class<?> accessorClass = Class.forName("net.minecraft.network.syncher.EntityDataAccessor");
            Class<?> livingClass = Class.forName("net.minecraft.world.entity.LivingEntity");
            java.lang.reflect.Field flagsField = livingClass.getDeclaredField("DATA_LIVING_ENTITY_FLAGS");
            flagsField.setAccessible(true);
            Object accessor = flagsField.get(null);
            Object entityData = handle.getClass().getMethod("getEntityData").invoke(handle);
            byte flags = (Byte) entityData.getClass().getMethod("get", accessorClass).invoke(entityData, accessor);
            byte cleared = (byte) (flags & ~1);
            Class<?> dataValueClass = Class.forName("net.minecraft.network.syncher.SynchedEntityData$DataValue");
            Object dataValue = dataValueClass.getMethod("create", accessorClass, Object.class)
                    .invoke(null, accessor, cleared);
            Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");
            int entityId = (Integer) handle.getClass().getMethod("getId").invoke(handle);
            Object packet = packetClass.getConstructor(int.class, java.util.List.class)
                    .newInstance(entityId, java.util.List.of(dataValue));
            Object connection = handle.getClass().getField("connection").get(handle);
            connection.getClass().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"))
                    .invoke(connection, packet);
        } catch (Throwable t) {
            if (!stopUsingSyncFailed) {
                stopUsingSyncFailed = true;
                plugin.getLogger().warning("无法通知客户端退出传送石的使用状态（背景可能仍显示传送石被使用）: " + t);
            }
        }
    }

    /**
     * 传送石长按右键完成使用：取消消耗并打开“传送石”标题下的已解锁普通传送石碑列表。
     * 正常情况下 tickWarpStoneUse 会在到达 CE consumable 的完成时间之前停止使用，
     * 这里作为兜底处理（同样受插件冷却控制）。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWarpStoneConsume(PlayerItemConsumeEvent event) {
        if (!isWarpStone(event.getItem())) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        warpStoneHoldStart.remove(player.getUniqueId());
        useWarpStone(player, System.currentTimeMillis());
    }

    private void useWarpStone(Player player, long now) {
        UUID uuid = player.getUniqueId();
        Long until = warpStoneCooldownUntil.get(uuid);
        if (until != null && until > now) {
            notifyWarpStoneCooldown(player, now);
            return;
        }
        MenuContext context = new MenuContext(player.getUniqueId(), WaystoneType.NORMAL, "", "", "", -1L);
        plugin.gui().openMenu(player, context, null, 0, null);
    }

    /**
     * 在玩家通过传送石列表**成功传送**后被调用：从此刻开始计算传送石物品的使用冷却。
     * 仅打开/关闭列表而不传送不会进入冷却。
     */
    public void startWarpStoneCooldown(UUID uuid) {
        double cooldownSeconds = plugin.config().warpStoneCooldownSeconds();
        if (cooldownSeconds > 0.0) {
            warpStoneCooldownUntil.put(uuid, System.currentTimeMillis() + (long) Math.ceil(cooldownSeconds * 1000.0));
        } else {
            warpStoneCooldownUntil.remove(uuid);
        }
    }

    private void notifyWarpStoneCooldown(Player player, long now) {
        Long until = warpStoneCooldownUntil.get(player.getUniqueId());
        if (until == null || until <= now) {
            return;
        }
        long seconds = (until - now + 999L) / 1000L;
        player.sendMessage(plugin.config().message("warp-stone-cooldown", "%seconds%", String.valueOf(seconds)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        warpStoneHoldStart.remove(uuid);
        Long until = warpStoneCooldownUntil.get(uuid);
        if (until == null || until <= System.currentTimeMillis()) {
            // 未过期的冷却保留，防止重登绕过传送石冷却
            warpStoneCooldownUntil.remove(uuid);
        }
        plugin.longPress().clear(uuid);
        plugin.gui().clearPlayer(uuid);
        plugin.teleport().clearPlayer(uuid);
    }
}
