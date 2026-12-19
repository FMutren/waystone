package top.fmutren.waystone.data;

import java.util.UUID;

public record Waystone(
        long id,
        WaystoneType type,
        String family,
        String material,
        Coord coord,
        UUID ownerUuid,
        String ownerName,
        String name,
        long createdAt
) {
    public String world() {
        return coord.world();
    }

    public int x() {
        return coord.x();
    }

    public int y() {
        return coord.y();
    }

    public int z() {
        return coord.z();
    }
}
