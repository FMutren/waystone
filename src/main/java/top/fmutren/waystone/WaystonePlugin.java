package top.fmutren.waystone;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import top.fmutren.waystone.config.PluginConfig;
import top.fmutren.waystone.gui.GuiService;
import top.fmutren.waystone.service.BarrierService;
import top.fmutren.waystone.service.EffectsService;
import top.fmutren.waystone.service.LongPressService;
import top.fmutren.waystone.service.ProtectionService;
import top.fmutren.waystone.service.TeleportService;
import top.fmutren.waystone.service.WaystoneManager;
import top.fmutren.waystone.listener.BlockListener;
import top.fmutren.waystone.command.WaystoneCommand;

import java.util.logging.Level;

public final class WaystonePlugin extends JavaPlugin {

    private PluginConfig config;
    private WaystoneManager manager;
    private ProtectionService protection;
    private BarrierService barrier;
    private EffectsService effects;
    private LongPressService longPress;
    private GuiService gui;
    private TeleportService teleport;
    private BlockListener blockListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new java.io.File(getDataFolder(), "protection.yml").exists()) {
            saveResource("protection.yml", false);
        }
        this.config = PluginConfig.load(this);
        this.protection = new ProtectionService(this);
        this.manager = new WaystoneManager(getLogger());
        try {
            this.manager.initialize(getDataFolder().toPath().resolve(config.databaseFile()));
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "初始化传送石碑数据库失败，插件将被禁用。", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.gui = new GuiService(this);
        this.teleport = new TeleportService(this);
        this.barrier = new BarrierService(this);
        this.effects = new EffectsService();
        this.longPress = new LongPressService(this);

        this.blockListener = new BlockListener(this);
        getServer().getPluginManager().registerEvents(blockListener, this);
        getServer().getScheduler().runTaskTimer(this, blockListener::tickWarpStoneUse, 1L, 1L);
        getServer().getPluginManager().registerEvents(gui, this);
        PluginCommand command = getCommand("waystone");
        if (command != null) {
            command.setExecutor(new WaystoneCommand(this));
        }
        getLogger().info("Waystone 已启用，已配置 " + config.waystones().size() + " 种传送石碑方块。");
        if (config.waystones().isEmpty()) {
            getLogger().warning("config.yml 的 waystones 节点为空：请在配置中加入 CraftEngine 自定义方块 ID 后才能识别传送石碑。");
        }
    }

    @Override
    public void onDisable() {
        if (this.manager != null) {
            this.manager.shutdown();
        }
    }

    public void reloadAll() {
        this.config = PluginConfig.load(this);
        this.protection.reload();
    }

    public PluginConfig config() {
        return config;
    }

    public WaystoneManager manager() {
        return manager;
    }

    public ProtectionService protection() {
        return protection;
    }

    public BarrierService barrier() {
        return barrier;
    }

    public EffectsService effects() {
        return effects;
    }

    public LongPressService longPress() {
        return longPress;
    }

    public BlockListener blockListener() {
        return blockListener;
    }

    public GuiService gui() {
        return gui;
    }

    public TeleportService teleport() {
        return teleport;
    }
}
