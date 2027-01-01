package top.fmutren.waystone.config;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import top.fmutren.waystone.data.WaystoneType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PluginConfig {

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

    /**
     * 一个维度分区的配置：dimensionId 为 Bukkit/CraftEngine 的维度键（如 minecraft:overworld），
     * label 为界面中显示的维度名称（配置里的 id），icon 为分区标识方块。
     */
    public record DimensionSection(String dimensionId, String label, IconSpec icon) {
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

    private final int rows;
    private final int contentSlots;
    private final int bottomStart;
    private final double cooldownSeconds;
    private final double warpStoneCooldownSeconds;
    private final String databaseFile;
    private final Language language;
    private final String buttonSearchItem;
    private final Material fillerMaterial;
    private final IconSpec iconNormal;
    private final IconSpec iconFamily;
    private final IconSpec searchButtonIcon;
    private final boolean dimensionSectionsEnabled;
    private final List<DimensionSection> dimensionSections;
    private final boolean hideSelf;
    private final long holdRightClickMillis;
    private final String warpStoneItem;
    private final Map<String, WaystoneDefinition> waystones;
    private final Map<String, WaystoneDefinition> waystoneLookup;

    private PluginConfig(JavaPlugin plugin) {
        var cfg = plugin.getConfig();
        int r = Math.max(3, Math.min(6, cfg.getInt("settings.rows", 6)));
        this.rows = r;
        this.contentSlots = r * 9 - 9;
        this.bottomStart = this.contentSlots;
        this.cooldownSeconds = Math.max(0.0, cfg.getDouble("settings.teleport-cooldown-seconds", 3.0));
        this.warpStoneCooldownSeconds = Math.max(0.0, cfg.getDouble("settings.warp-stone-cooldown-seconds", 300.0));
        this.databaseFile = sanitizeFileName(cfg.getString("settings.database-file", "waystone.db"));
        this.language = Language.load(plugin, cfg.getString("settings.language", "zh_CN"));
        this.buttonSearchItem = cfg.getString("gui.button-search-item", "waystones:search_icon");
        this.fillerMaterial = materialOr(cfg.getString("gui.filler-material"), Material.GRAY_STAINED_GLASS_PANE);
        this.iconNormal = iconOr(cfg.getString("icons.normal"), IconSpec.of(Material.LODESTONE));
        this.iconFamily = iconOr(cfg.getString("icons.family"), IconSpec.of(Material.ENDER_PEARL));
        this.searchButtonIcon = iconOr(buttonSearchItem, IconSpec.of(Material.LEAD));
        this.dimensionSectionsEnabled = cfg.getBoolean("gui.dimension-sections-enabled", true);
        this.dimensionSections = parseDimensionSections(cfg);
        this.hideSelf = cfg.getBoolean("settings.hide-self-waystone", true);
        this.holdRightClickMillis = Math.max(200L, cfg.getLong("settings.hold-right-click-millis", 2000L));
        this.warpStoneItem = cfg.getString("settings.warp-stone-item", "waystones:warp_stone").trim().toLowerCase(Locale.ROOT);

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

    private static List<DimensionSection> defaultDimensionSections() {
        return List.of(
                new DimensionSection("minecraft:overworld", "主世界", IconSpec.of(Material.GRASS_BLOCK)),
                new DimensionSection("minecraft:the_nether", "下界", IconSpec.of(Material.NETHERRACK)),
                new DimensionSection("minecraft:the_end", "末地", IconSpec.of(Material.END_STONE))
        );
    }

    /**
     * 解析维度分区列表。支持两种写法：
     * <pre>
     * - "minecraft:overworld": {id: "主世界", item: "minecraft:grass_block"}
     * - {dimension: "minecraft:overworld", id: "主世界", item: "minecraft:grass_block"}
     * </pre>
     * id 为界面显示的维度名称，item 为标识方块（原版物品 ID 或 CraftEngine 物品 ID）。
     * 未配置或列表为空时回退到原版三个维度（主世界草方块、下界下界岩、末地末地石）。
     */
    private static List<DimensionSection> parseDimensionSections(FileConfiguration cfg) {
        List<DimensionSection> result = new ArrayList<>();
        List<?> raw = cfg.getList("gui.dimension-sections");
        if (raw != null) {
            for (Object entry : raw) {
                if (entry == null) {
                    continue;
                }
                Object dimension = child(entry, "dimension");
                if (dimension == null) {
                    dimension = child(entry, "key");
                }
                if (dimension != null) {
                    addDimensionSection(result, String.valueOf(dimension), entry);
                    continue;
                }
                for (String key : nodeKeys(entry)) {
                    if (key.equalsIgnoreCase("dimension") || key.equalsIgnoreCase("key")
                            || key.equalsIgnoreCase("id") || key.equalsIgnoreCase("item")) {
                        continue;
                    }
                    Object properties = child(entry, key);
                    if (properties instanceof Map<?, ?> || properties instanceof ConfigurationSection) {
                        addDimensionSection(result, key, properties);
                    }
                }
            }
        }
        return result.isEmpty() ? defaultDimensionSections() : List.copyOf(result);
    }

    private static void addDimensionSection(List<DimensionSection> result, String rawDimension, Object properties) {
        String dimensionId = normalizeDimensionId(rawDimension);
        if (dimensionId.isEmpty()) {
            return;
        }
        for (DimensionSection existing : result) {
            if (existing.dimensionId().equals(dimensionId)) {
                return;
            }
        }
        String label = stringValue(child(properties, "id"));
        if (label == null || label.isBlank()) {
            label = defaultDimensionLabel(dimensionId);
        }
        String item = stringValue(child(properties, "item"));
        IconSpec fallbackIcon = defaultDimensionIcon(dimensionId);
        IconSpec icon = iconOr(item, fallbackIcon);
        result.add(new DimensionSection(dimensionId, label, icon));
    }

    private static Object child(Object container, String key) {
        if (container instanceof ConfigurationSection section) {
            return section.get(key);
        }
        if (container instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null && String.valueOf(entry.getKey()).equalsIgnoreCase(key)) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    private static List<String> nodeKeys(Object container) {
        if (container instanceof ConfigurationSection section) {
            return new ArrayList<>(section.getKeys(false));
        }
        if (container instanceof Map<?, ?> map) {
            List<String> keys = new ArrayList<>();
            for (Object key : map.keySet()) {
                if (key != null) {
                    keys.add(String.valueOf(key));
                }
            }
            return keys;
        }
        return List.of();
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 统一维度键格式并兼容常见简写/笔误，例如 over_world、nether、end。
     */
    public static String normalizeDimensionId(String raw) {
        if (raw == null) {
            return "";
        }
        String id = raw.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) {
            return id;
        }
        if (!id.contains(":")) {
            id = "minecraft:" + id;
        }
        return switch (id) {
            case "minecraft:over_world", "minecraft:the_overworld", "minecraft:normal" -> "minecraft:overworld";
            case "minecraft:nether" -> "minecraft:the_nether";
            case "minecraft:end" -> "minecraft:the_end";
            default -> id;
        };
    }

    private static String defaultDimensionLabel(String dimensionId) {
        return switch (dimensionId) {
            case "minecraft:overworld" -> "主世界";
            case "minecraft:the_nether" -> "下界";
            case "minecraft:the_end" -> "末地";
            default -> dimensionId;
        };
    }

    private static IconSpec defaultDimensionIcon(String dimensionId) {
        return switch (dimensionId) {
            case "minecraft:the_nether" -> IconSpec.of(Material.NETHERRACK);
            case "minecraft:the_end" -> IconSpec.of(Material.END_STONE);
            default -> IconSpec.of(Material.GRASS_BLOCK);
        };
    }

    /**
     * 获取维度分区配置；配置中没有该维度时返回一个默认分区（名称取默认名称或维度键，图标取维度默认方块）。
     */
    public DimensionSection dimensionSectionOrDefault(String dimensionId) {
        String normalized = normalizeDimensionId(dimensionId);
        if (normalized.isEmpty()) {
            normalized = "minecraft:overworld";
        }
        for (DimensionSection section : dimensionSections) {
            if (section.dimensionId().equals(normalized)) {
                return section;
            }
        }
        return new DimensionSection(normalized, defaultDimensionLabel(normalized), defaultDimensionIcon(normalized));
    }

    /**
     * 图标支持原版物品 ID（如 minecraft:grass_block、LODESTONE）以及 CraftEngine 自定义物品 ID
     * （如 "myitems:oak_waystone_icon"、ce:waystones:search_icon）。
     * 以 "ce:" 前缀开头时强制按 CraftEngine 物品解析；"minecraft:" 前缀优先按原版物品解析。
     */
    public static IconSpec iconOr(String name, IconSpec fallback) {
        if (name == null || name.isBlank()) {
            return fallback;
        }
        String trimmed = name.trim();
        if (trimmed.regionMatches(true, 0, "ce:", 0, 3) && trimmed.length() > 3) {
            return IconSpec.custom(trimmed.substring(3).trim());
        }
        if (trimmed.regionMatches(true, 0, "minecraft:", 0, 10) && trimmed.length() > 10) {
            String path = trimmed.substring(10).trim();
            Material m = Material.matchMaterial(path.toUpperCase(Locale.ROOT));
            if (m != null && !m.isAir()) {
                return IconSpec.of(m);
            }
            return fallback;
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
        return language.message(key, replacements);
    }

    public Language language() {
        return language;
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
    public String titleNormal() { return language.titleNormal(); }
    public String titleFamily() { return language.titleFamily(); }
    public String titleWarpStone() { return language.titleWarpStone(); }
    public String titleSearch() { return language.titleSearch(); }
    public String anvilTitle() { return language.anvilTitle(); }
    public String buttonPrev() { return language.buttonPrev(); }
    public String buttonNext() { return language.buttonNext(); }
    public String pageInfo() { return language.pageInfo(); }
    public String buttonSearch() { return language.buttonSearch(); }
    public String buttonSearchItem() { return buttonSearchItem; }
    public IconSpec searchButtonIcon() { return searchButtonIcon; }
    public String buttonClear() { return language.buttonClear(); }
    public String buttonClose() { return language.buttonClose(); }
    public Material fillerMaterial() { return fillerMaterial; }
    public String anvilInputName() { return language.anvilInputName(); }
    public List<String> anvilInputLore() { return language.anvilInputLore(); }
    public String anvilResultName() { return language.anvilResultName(); }
    public String anvilResultEmpty() { return language.anvilResultEmpty(); }
    public List<String> anvilResultLore() { return language.anvilResultLore(); }
    public IconSpec iconNormal() { return iconNormal; }
    public IconSpec iconFamily() { return iconFamily; }
    public boolean dimensionSectionsEnabled() { return dimensionSectionsEnabled; }
    public List<DimensionSection> dimensionSections() { return dimensionSections; }
    public boolean hideSelfWaystone() { return hideSelf; }
    public long holdRightClickMillis() { return holdRightClickMillis; }
    public String warpStoneItem() { return warpStoneItem; }
    public String buttonRename() { return language.buttonRename(); }
    public String iconSlotName() { return language.iconSlotName(); }
    public List<String> iconSlotLore() { return language.iconSlotLore(); }
    public String iconSlotHintOwner() { return language.iconSlotHintOwner(); }
    public String iconSlotHintOther() { return language.iconSlotHintOther(); }
    public String familySlotName() { return language.familySlotName(); }
    public List<String> familySlotLore() { return language.familySlotLore(); }
    public String familySlotHintOwner() { return language.familySlotHintOwner(); }
    public String familySlotHintOther() { return language.familySlotHintOther(); }
    public String anvilTitleRename() { return language.anvilTitleRename(); }
    public String anvilRenameInputName() { return language.anvilRenameInputName(); }
    public List<String> anvilRenameInputLore() { return language.anvilRenameInputLore(); }
    public String anvilResultRename() { return language.anvilResultRename(); }
    public String anvilResultRenameEmpty() { return language.anvilResultRenameEmpty(); }
    public Map<String, WaystoneDefinition> waystones() { return waystones; }
}
