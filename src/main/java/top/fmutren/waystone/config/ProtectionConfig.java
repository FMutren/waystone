package top.fmutren.waystone.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ProtectionConfig {

    public enum Mode {
        OWNER,
        PERMISSION,
        EVERYONE;

        public static Mode parse(String s, Mode fallback) {
            if (s == null) {
                return fallback;
            }
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "owner", "owner-only", "only-owner" -> OWNER;
                case "permission", "perm" -> PERMISSION;
                case "everyone", "all", "public" -> EVERYONE;
                default -> fallback;
            };
        }
    }

    public record Rule(Mode mode, String permission) {
    }

    private final String bypassPermission;
    private final Mode placeMode;
    private final String placePermission;
    private final Rule defaultBreakRule;
    private final Map<String, Rule> materialRules;
    private final Map<String, Rule> worldRules;

    private ProtectionConfig(String bypassPermission,
                             Mode placeMode, String placePermission,
                             Rule defaultBreakRule,
                             Map<String, Rule> materialRules,
                             Map<String, Rule> worldRules) {
        this.bypassPermission = bypassPermission;
        this.placeMode = placeMode;
        this.placePermission = placePermission;
        this.defaultBreakRule = defaultBreakRule;
        this.materialRules = materialRules;
        this.worldRules = worldRules;
    }

    public static ProtectionConfig load(JavaPlugin plugin) {
        File file = new File(plugin.getDataFolder(), "protection.yml");
        if (!file.exists()) {
            plugin.saveResource("protection.yml", false);
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        String bypass = yml.getString("admin-bypass-permission", "waystone.admin.bypass");

        String placeModeRaw = yml.getString("place.mode", "everyone");
        Mode placeMode = Mode.parse(placeModeRaw, Mode.EVERYONE);
        if (placeMode == Mode.OWNER) {
            placeMode = Mode.PERMISSION;
        }
        String placePerm = yml.getString("place.permission", "waystone.place");

        ConfigurationSection br = yml.getConfigurationSection("break");
        Mode defaultMode = Mode.parse(br == null ? null : br.getString("default-mode", "owner"), Mode.OWNER);
        String defaultPerm = br == null ? "waystone.break.other" : br.getString("permission", "waystone.break.other");
        Rule defaultRule = new Rule(defaultMode, defaultPerm);

        Map<String, Rule> materials = new HashMap<>();
        Map<String, Rule> worlds = new HashMap<>();
        if (br != null) {
            ConfigurationSection sections = br.getConfigurationSection("materials");
            if (sections != null) {
                for (String key : sections.getKeys(false)) {
                    Rule r = parseRule(sections.get(key), defaultPerm);
                    if (r != null) {
                        materials.put(key.trim().toLowerCase(Locale.ROOT), r);
                    }
                }
            }
            sections = br.getConfigurationSection("worlds");
            if (sections != null) {
                for (String key : sections.getKeys(false)) {
                    Rule r = parseRule(sections.get(key), defaultPerm);
                    if (r != null) {
                        worlds.put(key.trim().toLowerCase(Locale.ROOT), r);
                    }
                }
            }
        }
        return new ProtectionConfig(bypass, placeMode, placePerm, defaultRule, materials, worlds);
    }

    private static Rule parseRule(Object raw, String defaultPerm) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            return new Rule(Mode.parse(s, Mode.OWNER), defaultPerm);
        }
        if (raw instanceof ConfigurationSection sec) {
            Mode mode = Mode.parse(sec.getString("mode", "owner"), Mode.OWNER);
            String perm = sec.getString("permission", defaultPerm);
            return new Rule(mode, perm);
        }
        return null;
    }

    public boolean canPlace(Player player) {
        if (player.hasPermission(bypassPermission)) {
            return true;
        }
        return switch (placeMode) {
            case EVERYONE -> true;
            case PERMISSION, OWNER -> player.hasPermission(placePermission);
        };
    }

    public boolean canBreak(Player player, java.util.UUID ownerUuid, String worldName, String material) {
        if (player.hasPermission(bypassPermission)) {
            return true;
        }
        Rule rule = resolveBreakRule(worldName, material);
        return switch (rule.mode()) {
            case OWNER -> ownerUuid != null && ownerUuid.equals(player.getUniqueId());
            case PERMISSION -> player.hasPermission(rule.permission() == null || rule.permission().isBlank()
                    ? defaultBreakRule.permission() : rule.permission());
            case EVERYONE -> true;
        };
    }

    private Rule resolveBreakRule(String worldName, String material) {
        if (worldName != null) {
            Rule r = worldRules.get(worldName.toLowerCase(Locale.ROOT));
            if (r != null) {
                return r;
            }
        }
        if (material != null) {
            Rule r = materialRules.get(material.toLowerCase(Locale.ROOT));
            if (r != null) {
                return r;
            }
        }
        return defaultBreakRule;
    }

    public Rule defaultBreakRule() { return defaultBreakRule; }
    public String bypassPermission() { return bypassPermission; }
}
