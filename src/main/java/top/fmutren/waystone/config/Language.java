package top.fmutren.waystone.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

/**
 * 语言文件（lang/*.yml）加载器：GUI 文字、按钮、铁砧提示与消息提示全部来自语言文件。
 * 默认语言为 zh_CN，插件会释放内置的 zh_CN.yml 与 en_US.yml 模板到 plugins/Waystone/lang/。
 * 读取顺序为：内置 zh_CN 作为兜底，再叠加所选语言文件的内容；缺失的键自动回退到内置中文。
 */
public final class Language {

    private static final String DEFAULT_CODE = "zh_CN";
    private static final List<String> BUNDLED_CODES = List.of("zh_CN", "en_US");

    private final String code;
    private final YamlConfiguration yaml;

    private Language(String code, YamlConfiguration yaml) {
        this.code = code;
        this.yaml = yaml;
    }

    public static Language load(JavaPlugin plugin, String requestedCode) {
        File langDir = new File(plugin.getDataFolder(), "lang");
        if (!langDir.isDirectory() && !langDir.mkdirs()) {
            plugin.getLogger().warning("无法创建语言文件目录: " + langDir.getAbsolutePath());
        }
        for (String bundled : BUNDLED_CODES) {
            File target = new File(langDir, bundled + ".yml");
            if (!target.isFile()) {
                try {
                    plugin.saveResource("lang/" + bundled + ".yml", false);
                } catch (Throwable t) {
                    plugin.getLogger().log(Level.WARNING, "无法释放默认语言文件 lang/" + bundled + ".yml", t);
                }
            }
        }

        String code = normalizeCode(requestedCode);
        File selectedFile = new File(langDir, code + ".yml");
        if (!selectedFile.isFile()) {
            plugin.getLogger().warning("找不到语言文件 lang/" + code + ".yml，已回退到默认语言 " + DEFAULT_CODE);
            code = DEFAULT_CODE;
            selectedFile = new File(langDir, DEFAULT_CODE + ".yml");
        }

        YamlConfiguration merged = readBundledDefault(plugin);
        YamlConfiguration selected = readFile(selectedFile, plugin);
        if (selected != null) {
            overlay(merged, selected);
        }
        return new Language(code, merged);
    }

    private static YamlConfiguration readBundledDefault(JavaPlugin plugin) {
        String path = "lang/" + DEFAULT_CODE + ".yml";
        try (InputStream in = plugin.getResource(path)) {
            if (in == null) {
                plugin.getLogger().severe("插件内缺少默认语言文件 " + path);
                return new YamlConfiguration();
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "读取内置语言文件 " + path + " 失败", t);
            return new YamlConfiguration();
        }
    }

    private static YamlConfiguration readFile(File file, JavaPlugin plugin) {
        if (!file.isFile()) {
            return null;
        }
        try {
            return parse(Files.readString(file.toPath(), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "读取语言文件失败: " + file.getAbsolutePath(), t);
            return null;
        }
    }

    private static YamlConfiguration parse(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return yaml;
    }

    private static void overlay(YamlConfiguration base, YamlConfiguration extra) {
        for (String key : extra.getKeys(true)) {
            if (extra.isConfigurationSection(key)) {
                continue;
            }
            Object value = extra.get(key);
            if (value != null) {
                base.set(key, value);
            }
        }
    }

    /**
     * 规范化语言代码，并兼容 zh / en 等常见简写。
     */
    private static String normalizeCode(String raw) {
        if (raw == null) {
            return DEFAULT_CODE;
        }
        String value = raw.trim().replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        value = value.trim();
        if (value.isEmpty()) {
            return DEFAULT_CODE;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("zh") || lower.equals("zh_cn") || lower.equals("zh-cn")) {
            return "zh_CN";
        }
        if (lower.equals("en") || lower.equals("en_us") || lower.equals("en-us")) {
            return "en_US";
        }
        if (!value.matches("[A-Za-z0-9_-]+")) {
            return DEFAULT_CODE;
        }
        return value;
    }

    private String text(String key) {
        return yaml.getString(key, key);
    }

    private List<String> lines(String key) {
        return List.copyOf(yaml.getStringList(key));
    }

    public String message(String key, String... replacements) {
        String msg = text("messages." + key);
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            msg = msg.replace(replacements[i], replacements[i + 1]);
        }
        return msg;
    }

    public String code() { return code; }

    public String titleNormal() { return text("gui.title-normal"); }
    public String titleFamily() { return text("gui.title-family"); }
    public String titleWarpStone() { return text("gui.title-warp-stone"); }
    public String titleSearch() { return text("gui.title-search"); }
    public String anvilTitle() { return text("gui.anvil-title"); }
    public String buttonPrev() { return text("gui.button-prev"); }
    public String buttonNext() { return text("gui.button-next"); }
    public String pageInfo() { return text("gui.page-info"); }
    public String buttonSearch() { return text("gui.button-search"); }
    public String buttonClear() { return text("gui.button-clear"); }
    public String buttonClose() { return text("gui.button-close"); }
    public String buttonRename() { return text("gui.button-rename"); }
    public String iconSlotName() { return text("gui.icon-slot-name"); }
    public List<String> iconSlotLore() { return lines("gui.icon-slot-lore"); }
    public String iconSlotHintOwner() { return text("gui.icon-slot-hint-owner"); }
    public String iconSlotHintOther() { return text("gui.icon-slot-hint-other"); }
    public String familySlotName() { return text("gui.family-slot-name"); }
    public List<String> familySlotLore() { return lines("gui.family-slot-lore"); }
    public String familySlotHintOwner() { return text("gui.family-slot-hint-owner"); }
    public String familySlotHintOther() { return text("gui.family-slot-hint-other"); }
    public String anvilTitleRename() { return text("gui.anvil-title-rename"); }
    public String anvilRenameInputName() { return text("gui.anvil-rename-input-name"); }
    public List<String> anvilRenameInputLore() { return lines("gui.anvil-rename-input-lore"); }
    public String anvilResultRename() { return text("gui.anvil-result-rename"); }
    public String anvilResultRenameEmpty() { return text("gui.anvil-result-rename-empty"); }
    public String anvilInputName() { return text("gui.anvil-input-name"); }
    public List<String> anvilInputLore() { return lines("gui.anvil-input-lore"); }
    public String anvilResultName() { return text("gui.anvil-result-name"); }
    public String anvilResultEmpty() { return text("gui.anvil-result-empty"); }
    public List<String> anvilResultLore() { return lines("gui.anvil-result-lore"); }
}
