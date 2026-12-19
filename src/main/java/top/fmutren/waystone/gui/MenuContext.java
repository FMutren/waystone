package top.fmutren.waystone.gui;

import top.fmutren.waystone.data.WaystoneType;

import java.util.UUID;

public record MenuContext(
        UUID playerUuid,
        WaystoneType type,
        String material,
        String family,
        String displayName,
        long sourceWaystoneId
) {
}
