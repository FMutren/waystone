package top.fmutren.waystone.data;

import org.bukkit.Location;
import org.bukkit.World;

public record Coord(String world, int x, int y, int z) {

    public static Coord of(Location location) {
        return new Coord(location.getWorld().getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public Location toBlockLocation(World bukkitWorld) {
        return new Location(bukkitWorld, x, y, z);
    }

    public String display() {
        return world + " " + x + ", " + y + ", " + z;
    }
}
