package top.fmutren.waystone.config;

import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;
import top.fmutren.waystone.data.WaystoneType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PluginConfig {

    private static final Map<String, String> DEFAULT_MESSAGES = Map.ofEntries(
            Map.entry("no-permission-command", "§c你没有权限使用该命令。"),
            Map.entry("place-denied", "§c你没有权限放置这种传送石碑。"),
            Map.entry("place-needs-space", "§c传送石碑需要两格高度，上方空间不足。"),
            Map.entry("break-denied", "§c你没有权限破坏这个传送石碑。"),
            Map.entry("cooldown", "§c传送冷却中，请 %seconds% 秒后再试。"),
            Map.entry("warp-stone-cooldown", "§c传送石冷却中，请 %seconds% 秒后再试。"),
            Map.entry("teleport-pending", "§c正在传送中，请稍候。"),
            Map.entry("teleport-success", "§a已传送到传送石碑：§f%name%"),
            Map.entry("teleport-failed", "§c传送失败。"),
            Map.entry("teleport-target-invalid", "§c目标传送石碑已失效，已从记录中清理。"),
            Map.entry("teleport-no-safe-location", "§c目标石碑附近没有安全落点。"),
            Map.entry("database-error", "§c数据库操作失败，请查看控制台日志。"),
            Map.entry("reloaded", "§aWaystone 配置已重新加载。"),
            Map.entry("usage", "§e用法: /waystone reload"),
            Map.entry("hold-hint", "§7长按右键使用传送石…"),
            Map.entry("renamed", "§a传送石碑已命名为：§f%name%"),
            Map.entry("rename-empty", "§c名称不能为空。"),
            Map.entry("rename-no-permission", "§c只有放置者才能命名这个传送石碑。")
    );

    public record IconSpec(Material material, String customItemId) {
        public static IconSpec of(Material material) {
            return new IconSpec(material, null);
        }

        public static IconSpec custom(String itemId) {
            return new IconSpec(null, itemId);
        }

        public boolean isCustom() {
            return customItemId != null;
        }
    }

    public record WaystoneDefinition(
            String blockId,
            WaystoneType type,
            String family,
            String name,
            IconSpec icon,
            String activeBlockId
    ) {
        public boolean hasActiveVariant() {
            return activeBlockId != null && !activeBlockId.isBlank();
        }
    }

    private final JavaPlugin plugin;
    private final int rows;
    private final int contentSlots;
    private final int bottomStart;
    private final double cooldownSeconds;
    private final double warpStoneCooldownSeconds;
    private final String databaseFile;
    private final String titleNormal;
    private final String titleFamily;
    private final String titleWarpStone;
    private final String titleSearch;
    private final String anvilTitle;
    private final String buttonPrev;
    private final String buttonNext;
    private final String pageInfo;
    private final String buttonSearch;
    private final String buttonSearchItem;
    private final String buttonClear;
    private final String buttonClose;
    private final Material fillerMaterial;
    private final String anvilInputName;
    private final List<String> anvilInputLore;
    private final String anvilResultName;
    private final String anvilResultEmpty;
    private final List<String> anvilResultLore;
    private final IconSpec iconNormal;
    private final IconSpec iconFamily;
    private final IconSpec searchButtonIcon;
    private final boolean hideSelf;
    private final long holdRightClickMillis;
    private final String warpStoneItem;
    private final String buttonRename;
    private final String anvilTitleRename;
    private final String anvilRenameInputName;
    private final List<String> anvilRenameInputLore;
    private final String anvilResultRename;
    private final String anvilResultRenameEmpty;
    private final Map<String, WaystoneDefinition> waystones;
    private final Map<String, WaystoneDefinition> waystoneLookup;

    private PluginConfig(JavaPlugin plugin) {
        this.plugin = plugin;
        var cfg = plugin.getConfig();
        int r = Math.max(3, Math.min(6, cfg.getInt("settings.rows", 6)));
        this.rows = r;
        this.contentSlots = r * 9 - 9;
        this.bottomStart = this.contentSlots;
        this.cooldownSeconds = Math.max(0.0, cfg.getDouble("settings.teleport-cooldown-seconds", 3.0));
        this.warpStoneCooldownSeconds = Math.max(0.0, cfg.getDouble("settings.warp-stone-cooldown-seconds", 300.0));
        this.databaseFile = sanitizeFileName(cfg.getString("settings.database-file", "waystone.db"));
        this.titleNormal = cfg.getString("gui.title-normal", "§8%name%");
        this.titleFamily = cfg.getString("gui.title-family", "§8%name%");
        this.titleWarpStone = cfg.getString("gui.title-warp-stone", "§8传送石");
        this.titleSearch = cfg.getString("gui.title-search", "§8传送石碑 · 搜索：%query%");
        this.anvilTitle = cfg.getString("gui.anvil-title", "§8搜索传送石碑");
        this.buttonPrev = cfg.getString("gui.button-prev", "§a上一页");
        this.buttonNext = cfg.getString("gui.button-next", "§a下一页");
        this.pageInfo = cfg.getString("gui.page-info", "§7第 §f%current% §7/ §f%total% §7页");
        this.buttonSearch = cfg.getString("gui.button-search", "§e搜索");
        this.buttonSearchItem = cfg.getString("gui.button-search-item", "waystones:search_icon");
        this.buttonClear = cfg.getString("gui.button-clear", "§c清除搜索");
        this.buttonClose = cfg.getString("gui.button-close", "§c关闭");
        this.fillerMaterial = materialOr(cfg.getString("gui.filler-material"), Material.GRAY_STAINED_GLASS_PANE);
        this.anvilInputName = cfg.getString("gui.anvil-input-name", "§e搜索关键字");
        this.anvilInputLore = List.copyOf(cfg.getStringList("gui.anvil-input-lore"));
        this.anvilResultName = cfg.getString("gui.anvil-result-name", "§a搜索：§f%query%");
        this.anvilResultEmpty = cfg.getString("gui.anvil-result-empty", "§a点击确认（清空搜索）");
        this.anvilResultLore = List.copyOf(cfg.getStringList("gui.anvil-result-lore"));
        this.iconNormal = iconOr(cfg.getString("icons.normal"), IconSpec.of(Material.LODESTONE));
        this.iconFamily = iconOr(cfg.getString("icons.family"), IconSpec.of(Material.ENDER_PEARL));
        this.searchButtonIcon = iconOr(buttonSearchItem, IconSpec.of(Material.LEAD));
        this.hideSelf = cfg.getBoolean("settings.hide-self-waystone", true);
        this.holdRightClickMillis = Math.max(200L, cfg.getLong("settings.hold-right-click-millis", 2000L));
        this.warpStoneItem = cfg.getString("settings.warp-stone-item", "waystones:warp_stone").trim().toLowerCase(Locale.ROOT);
        this.buttonRename = cfg.getString("gui.button-rename", "§e命名");
        this.anvilTitleRename = cfg.getString("gui.anvil-title-rename", "§8给传送石碑命名");
        this.anvilRenameInputName = cfg.getString("gui.anvil-rename-input-name", "§e输入新名称");
        this.anvilRenameInputLore = List.copyOf(cfg.getStringList("gui.anvil-rename-input-lore"));
        this.anvilResultRename = cfg.getString("gui.anvil-result-rename", "§a命名为：§f%query%");
        this.anvilResultRenameEmpty = cfg.getString("gui.anvil-result-rename-empty", "§c名称不能为空");

        Map<String, WaystoneDefinition> map = new LinkedHashMap<>();
        Map<String, WaystoneDefinition> lookup = new LinkedHashMap<>();
        var section = cfg.getConfigurationSection("waystones");
        if (section != null) {
            for (String rawKey : section.getKeys(false)) {
                var s = section.getConfigurationSection(rawKey);
                if (s == null) {
                    continue;
                }
                String blockId = rawKey.trim().toLowerCase(Locale.ROOT);
                WaystoneType type = WaystoneType.parse(s.getString("type", "normal"), WaystoneType.NORMAL);
                String family = s.getString("family", "");
                if (type == WaystoneType.FAMILY) {
                    family = (family == null || family.isBlank() ? blockId : family.trim().toLowerCase(Locale.ROOT));
                } else {
                    family = "";
                }
                String name = s.getString("name", type == WaystoneType.NORMAL ? "普通传送石碑" : "同族传送石碑");
                if (name == null || name.isBlank()) {
                    name = type == WaystoneType.NORMAL ? "普通传送石碑" : "同族传送石碑";
                }
                IconSpec icon = iconOr(s.getString("icon"), type == WaystoneType.NORMAL ? iconNormal : iconFamily);
                String activeBlockId = "";
                if (type == WaystoneType.NORMAL) {
                    String rawActive = s.getString("active-block", "");
                    if (rawActive == null || rawActive.isBlank()) {
                        activeBlockId = blockId + "_active";
                    } else if (rawActive.equalsIgnoreCase("none") || rawActive.equalsIgnoreCase("false")) {
                        activeBlockId = "";
                    } else {
                        activeBlockId = rawActive.trim().toLowerCase(Locale.ROOT);
                    }
                }
                WaystoneDefinition definition = new WaystoneDefinition(blockId, type, family, name, icon, activeBlockId);
                map.put(blockId, definition);
                lookup.put(blockId, definition);
                if (!activeBlockId.isBlank()) {
                    lookup.put(activeBlockId, definition);
                }
            }
        }
        this.waystones = Collections.unmodifiableMap(map);
        this.waystoneLookup = Collections.unmodifiableMap(lookup);
    }

    public static PluginConfig load(JavaPlugin plugin) {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        return new PluginConfig(plugin);
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.isBlank()) {
            return "waystone.db";
        }
        String cleaned = name.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        if (slash >= 0) {
            cleaned = cleaned.substring(slash + 1);
        }
        return cleaned.isBlank() ? "waystone.db" : cleaned;
    }

    public static Material materialOr(String name, Material fallback) {
        if (name == null) {
            return fallback;
        }
        Material m = Material.matchMaterial(name.trim().toUpperCase(Locale.ROOT));
        if (m == null || m.isAir()) {
            return fallback;
        }
        return m;
    }

    /**
     * 图标支持两种格式：
     * 1. 原版材质名（如 LODESTONE、OAK_LOG）；
     * 2. CraftEngine 自定义物品 ID（如 "myitems:oak_waystone_icon"）；
     *    以 "ce:" 前缀开头时，去掉前缀后作为 CraftEngine 物品 ID（支持只写 path）。
     */
    public static IconSpec iconOr(String name, IconSpec fallback) {
        if (name == null || name.isBlank()) {
            return fallback;
        }
        String trimmed = name.trim();
        if (trimmed.regionMatches(true, 0, "ce:", 0, 3) && trimmed.length() > 3) {
            return IconSpec.custom(trimmed.substring(3).trim());
        }
        if (trimmed.contains(":")) {
            return IconSpec.custom(trimmed);
        }
        Material m = Material.matchMaterial(trimmed.toUpperCase(Locale.ROOT));
        if (m != null && !m.isAir()) {
            return IconSpec.of(m);
        }
        // 不含冒号、又不是原版材质名时，按 CraftEngine 物品 path 尝试
        return IconSpec.custom(trimmed);
    }

    public String message(String key, String... replacements) {
        String msg = plugin.getConfig().getString("messages." + key, DEFAULT_MESSAGES.getOrDefault(key, key));
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            msg = msg.replace(replacements[i], replacements[i + 1]);
        }
        return msg;
    }

    public WaystoneDefinition waystone(String blockId) {
        if (blockId == null) {
            return null;
        }
        return waystoneLookup.get(blockId.toLowerCase(Locale.ROOT));
    }

    public int rows() { return rows; }
    public int contentSlots() { return contentSlots; }
    public int bottomStart() { return bottomStart; }
    public double cooldownSeconds() { return cooldownSeconds; }
    public double warpStoneCooldownSeconds() { return warpStoneCooldownSeconds; }
    public String databaseFile() { return databaseFile; }
    public String titleNormal() { return titleNormal; }
    public String titleFamily() { return titleFamily; }
    public String titleWarpStone() { return titleWarpStone; }
    public String titleSearch() { return titleSearch; }
    public String anvilTitle() { return anvilTitle; }
    public String buttonPrev() { return buttonPrev; }
    public String buttonNext() { return buttonNext; }
    public String pageInfo() { return pageInfo; }
    public String buttonSearch() { return buttonSearch; }
    public String buttonSearchItem() { return buttonSearchItem; }
    public IconSpec searchButtonIcon() { return searchButtonIcon; }
    public String buttonClear() { return buttonClear; }
    public String buttonClose() { return buttonClose; }
    public Material fillerMaterial() { return fillerMaterial; }
    public String anvilInputName() { return anvilInputName; }
    public List<String> anvilInputLore() { return anvilInputLore; }
    public String anvilResultName() { return anvilResultName; }
    public String anvilResultEmpty() { return anvilResultEmpty; }
    public List<String> anvilResultLore() { return anvilResultLore; }
    public IconSpec iconNormal() { return iconNormal; }
    public IconSpec iconFamily() { return iconFamily; }
    public boolean hideSelfWaystone() { return hideSelf; }
    public long holdRightClickMillis() { return holdRightClickMillis; }
    public String warpStoneItem() { return warpStoneItem; }
    public String buttonRename() { return buttonRename; }
    public String anvilTitleRename() { return anvilTitleRename; }
    public String anvilRenameInputName() { return anvilRenameInputName; }
    public List<String> anvilRenameInputLore() { return anvilRenameInputLore; }
    public String anvilResultRename() { return anvilResultRename; }
    public String anvilResultRenameEmpty() { return anvilResultRenameEmpty; }
    public Map<String, WaystoneDefinition> waystones() { return waystones; }
}
