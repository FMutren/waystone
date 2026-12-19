package top.fmutren.waystone.data;

public enum WaystoneType {
    NORMAL,
    FAMILY;

    public static WaystoneType parse(String value, WaystoneType fallback) {
        if (value == null) {
            return fallback;
        }
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "normal", "普通" -> NORMAL;
            case "family", "同族" -> FAMILY;
            default -> fallback;
        };
    }
}
