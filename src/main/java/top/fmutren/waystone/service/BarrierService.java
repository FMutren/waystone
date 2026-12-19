package top.fmutren.waystone.service;

import net.momirealms.craftengine.bukkit.api.CraftEngineBlocks;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import top.fmutren.waystone.WaystonePlugin;

/**
 * 传送石碑视觉上为两格高，但 CraftEngine 方块本身只占一格。
 * 为了让上方一格同样拥有碰撞，在石碑正上方放置一个屏障方块（不可见、不可推动、抗爆炸），
 * 插件负责随石碑的放置/破坏/爆炸同步屏障。
 */
public final class BarrierService {

    private final WaystonePlugin plugin;

    public BarrierService(WaystonePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 检查石碑上方是否能放屏障：应为空气；若已有屏障则视为可以（避免重复放置事件误取消）。
     */
    public boolean hasHeadroom(Location baseLocation) {
        Block above = baseLocation.getBlock().getRelative(BlockFace.UP);
        Material type = above.getType();
        return type.isAir() || type == Material.BARRIER;
    }

    /**
     * 确保基石方块正上方有屏障。只会在上方是空气时补放，不会覆盖玩家放置的其他方块。
     */
    public void ensureUpperBarrier(Location baseLocation) {
        Block base = baseLocation.getBlock();
        if (CraftEngineBlocks.getCustomBlockState(base) == null) {
            return;
        }
        Block above = base.getRelative(BlockFace.UP);
        if (above.getType() == Material.BARRIER) {
            return;
        }
        if (above.getType().isAir()) {
            above.setType(Material.BARRIER, false);
        }
    }

    /**
     * 移除基石方块正上方的屏障（仅当该方块当前是屏障时）。
     */
    public void removeUpperBarrier(Location baseLocation) {
        Block above = baseLocation.getBlock().getRelative(BlockFace.UP);
        if (above.getType() == Material.BARRIER) {
            above.setType(Material.AIR, false);
        }
    }
}
