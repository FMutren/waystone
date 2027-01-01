package top.fmutren.waystone.gui;

import net.momirealms.craftengine.bukkit.api.CraftEngineBlocks;
import net.momirealms.craftengine.bukkit.api.CraftEngineItems;
import net.momirealms.craftengine.bukkit.item.BukkitItemDefinition;
import net.momirealms.craftengine.core.block.ImmutableBlockState;
import net.momirealms.craftengine.core.util.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import top.fmutren.waystone.WaystonePlugin;
import top.fmutren.waystone.config.PluginConfig;
import top.fmutren.waystone.config.PluginConfig.DimensionSection;
import top.fmutren.waystone.config.PluginConfig.IconSpec;
import top.fmutren.waystone.config.PluginConfig.WaystoneDefinition;
import top.fmutren.waystone.data.Coord;
import top.fmutren.waystone.data.Waystone;
import top.fmutren.waystone.data.WaystoneType;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

public final class GuiService implements Listener {

    /**
     * 底栏槽位：家族 0（仅同族石碑）、页码 1、清除搜索 2、命名 3、搜索 4、图标 5、
     * 上一页 6、关闭 7、下一页 8。
     */
    private static final int FAMILY_SLOT_OFFSET = 0;
    private static final int ICON_SLOT_OFFSET = 5;
    private static final int PREV_SLOT_OFFSET = 6;
    private static final int MAX_STORED_ITEM_BYTES = 256 * 1024;

    private record UnlockState(Waystone waystone, boolean newlyUnlocked) {
    }

    private record OpenResult(Waystone source, List<Waystone> list, boolean newlyUnlocked) {
    }

    private record DimensionGroup(DimensionSection section, List<Waystone> items) {
    }

    /**
     * 分区模式下内容区的单行：header 非空表示维度标识行（第一格标识方块，后 8 格玻璃板隔断），
     * 否则 items 为该行最多 9 个石碑。
     */
    private record RowData(DimensionSection header, List<Waystone> items) {
        static RowData headerRow(DimensionSection section) {
            return new RowData(section, List.of());
        }

        static RowData itemRow(List<Waystone> items) {
            return new RowData(null, List.copyOf(items));
        }
    }

    private final WaystonePlugin plugin;
    private final AtomicLong requestSequence = new AtomicLong();
    private final Map<UUID, Long> activeRequests = new ConcurrentHashMap<>();
    private final Map<UUID, AnvilSession> anvilSessions = new ConcurrentHashMap<>();
    private final Set<String> warnedIcons = ConcurrentHashMap.newKeySet();
    private final NamespacedKey placeholderKey;

    public GuiService(WaystonePlugin plugin) {
        this.plugin = plugin;
        this.placeholderKey = new NamespacedKey(plugin, "anvil_placeholder");
    }

    public void clearPlayer(UUID uuid) {
        activeRequests.remove(uuid);
        anvilSessions.remove(uuid);
    }

    public void openFromBlock(Player player, WaystoneDefinition definition, String blockId, Location blockLocation) {
        plugin.barrier().ensureUpperBarrier(blockLocation);
        Coord coord = Coord.of(blockLocation);
        String baseBlockId = definition.blockId();
        Waystone existing = plugin.manager().get(coord);
        boolean matches = existing != null
                && existing.type() == definition.type()
                && existing.material().equalsIgnoreCase(baseBlockId)
                && (definition.type() != WaystoneType.FAMILY || existing.family().equalsIgnoreCase(definition.family()));
        boolean createdRecord = !matches;
        CompletableFuture<Waystone> waystoneFuture;
        if (matches) {
            waystoneFuture = CompletableFuture.completedFuture(existing);
        } else {
            waystoneFuture = plugin.manager().createOrReplace(definition.type(), definition.family(), baseBlockId, coord,
                    player.getUniqueId(), player.getName(), definition.name(),
                    definition.type() == WaystoneType.NORMAL);
        }
        CompletableFuture<UnlockState> unlockFuture;
        if (definition.type() == WaystoneType.NORMAL) {
            if (createdRecord) {
                unlockFuture = waystoneFuture.thenApply(w -> new UnlockState(w, true));
            } else {
                unlockFuture = waystoneFuture.thenCompose(w ->
                        plugin.manager().ensureUnlock(player.getUniqueId(), w.id())
                                .thenApply(inserted -> new UnlockState(w, inserted)));
            }
        } else {
            unlockFuture = waystoneFuture.thenApply(w -> new UnlockState(w, false));
        }
        unlockFuture.thenCompose(state -> (definition.type() == WaystoneType.NORMAL
                        ? plugin.manager().findUnlockedNormal(player.getUniqueId())
                        : plugin.manager().findAllFamily())
                        .thenApply(list -> new OpenResult(state.waystone(), list, state.newlyUnlocked())))
                .whenComplete((openResult, error) -> {
                    if (error != null) {
                        plugin.getLogger().log(Level.SEVERE, "读取传送石碑列表失败", error);
                        runMain(() -> {
                            if (player.isOnline()) {
                                player.sendMessage(plugin.config().message("database-error"));
                            }
                        });
                        return;
                    }
                    runMain(() -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        boolean activatedNow = false;
                        if (definition.type() == WaystoneType.NORMAL && definition.hasActiveVariant()) {
                            activatedNow = activateBlock(blockLocation, definition);
                        }
                        if (openResult.newlyUnlocked() || activatedNow) {
                            plugin.effects().unlock(player, blockLocation);
                        }
                        MenuContext context = new MenuContext(player.getUniqueId(), definition.type(), baseBlockId,
                                definition.type() == WaystoneType.FAMILY ? definition.family() : "",
                                definition.name(), openResult.source().id());
                        openMenu(player, context, null, 0, openResult.list());
                    });
                });
    }

    /**
     * 把普通传送石碑的未激活方块替换为已激活方块（彩色符文）；已经激活或没有激活版本时返回 false。
     */
    private boolean activateBlock(Location location, WaystoneDefinition definition) {
        if (!definition.hasActiveVariant()) {
            return false;
        }
        Block block = location.getBlock();
        ImmutableBlockState state = CraftEngineBlocks.getCustomBlockState(block);
        if (state == null) {
            return false;
        }
        String actual = state.owner().value().id().namespace() + ":" + state.owner().value().id().value();
        if (!actual.equalsIgnoreCase(definition.blockId())) {
            return false;
        }
        return CraftEngineBlocks.place(location, Key.of(definition.activeBlockId()), false);
    }

    private void runMain(Runnable runnable) {
        plugin.getServer().getScheduler().runTask(plugin, runnable);
    }

    public void openMenu(Player player, MenuContext context, String query, int requestedPage, List<Waystone> preloaded) {
        String normalized = normalizeQuery(query);
        long requestId = requestSequence.incrementAndGet();
        activeRequests.put(context.playerUuid(), requestId);
        if (preloaded != null) {
            showMenu(player, context, normalized, requestedPage, preloaded, requestId);
            return;
        }
        CompletableFuture<List<Waystone>> future = context.type() == WaystoneType.NORMAL
                ? plugin.manager().findUnlockedNormal(context.playerUuid())
                : plugin.manager().findAllFamily();
        future.whenComplete((list, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "刷新传送石碑列表失败", error);
                runMain(() -> {
                    if (Objects.equals(activeRequests.get(context.playerUuid()), requestId)) {
                        activeRequests.remove(context.playerUuid(), requestId);
                        if (player.isOnline()) {
                            player.sendMessage(plugin.config().message("database-error"));
                        }
                    }
                });
                return;
            }
            runMain(() -> {
                if (!player.isOnline() || !Objects.equals(activeRequests.get(context.playerUuid()), requestId)) {
                    return;
                }
                showMenu(player, context, normalized, requestedPage, list, requestId);
            });
        });
    }

    private void showMenu(Player player, MenuContext context, String query, int requestedPage,
                          List<Waystone> preloaded, long requestId) {
        PluginConfig cfg = plugin.config();
        Location playerLocation = player.getLocation();
        World playerWorld = playerLocation.getWorld();
        List<Waystone> sorted = new ArrayList<>(preloaded);
        // 同族界面只展示与当前石碑家族标识物品完全一致（NBT/components 相同）的石碑。
        if (context.type() == WaystoneType.FAMILY) {
            Waystone source = plugin.manager().get(context.sourceWaystoneId());
            if (source == null || source.type() != WaystoneType.FAMILY) {
                sorted.clear();
            } else {
                String key = familyKey(source, cfg);
                sorted.removeIf(w -> w.type() != WaystoneType.FAMILY || !key.equals(familyKey(w, cfg)));
            }
        }
        if (cfg.hideSelfWaystone() && context.sourceWaystoneId() > 0) {
            sorted.removeIf(w -> w.id() == context.sourceWaystoneId());
        }
        sorted.sort(Comparator.comparingDouble((Waystone w) -> distanceSquared(w, playerLocation, playerWorld))
                .thenComparing(Waystone::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(Waystone::id));
        WaystoneMenuHolder holder = new WaystoneMenuHolder(context, requestId, sorted, query, Math.max(0, requestedPage));
        Inventory inventory = Bukkit.getServer().createInventory(holder, cfg.rows() * 9, titleFor(holder, cfg));
        holder.setInventory(inventory);
        rebuild(holder, player);
        player.openInventory(inventory);
    }

    private double distanceSquared(Waystone waystone, Location location, World world) {
        if (world == null || !world.getName().equals(waystone.world())) {
            return Double.MAX_VALUE;
        }
        double dx = location.getX() - (waystone.x() + 0.5);
        double dy = location.getY() - (waystone.y() + 0.5);
        double dz = location.getZ() - (waystone.z() + 0.5);
        return dx * dx + dy * dy + dz * dz;
    }

    private String titleFor(WaystoneMenuHolder holder, PluginConfig cfg) {
        if (holder.query != null) {
            return cfg.titleSearch().replace("%query%", holder.query);
        }
        if (holder.context.sourceWaystoneId() <= 0) {
            return cfg.titleWarpStone();
        }
        // 标题直接使用当前交互石碑自身的名称：未改名时是配置中的名称（如“铜制共享石碑”），
        // 改名后是自定义名称；不再加“同族传送石碑 · / 普通传送石碑”之类前缀。
        Waystone source = plugin.manager().get(holder.context.sourceWaystoneId());
        String name = source != null && source.name() != null && !source.name().isBlank()
                ? source.name()
                : holder.context.displayName();
        if (name == null || name.isBlank()) {
            name = holder.context.type() == WaystoneType.FAMILY ? "共享传送石碑" : "传送石碑";
        }
        if (holder.context.type() == WaystoneType.FAMILY) {
            return cfg.titleFamily().replace("%name%", name).replace("%family%", name);
        }
        return cfg.titleNormal().replace("%name%", name).replace("%family%", name);
    }

    private String normalizeQuery(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("§.", "").trim();
        if (s.isEmpty()) {
            return null;
        }
        if (s.length() > 50) {
            s = s.substring(0, 50);
        }
        return s;
    }

    private boolean canRename(Player player, MenuContext context) {
        Waystone source = plugin.manager().get(context.sourceWaystoneId());
        return source != null && source.ownerUuid().equals(player.getUniqueId());
    }

    private void rebuild(WaystoneMenuHolder holder, Player player) {
        PluginConfig cfg = plugin.config();
        int totalSlots = cfg.rows() * 9;
        int contentRows = Math.max(1, cfg.rows() - 1);
        int contentSlots = cfg.contentSlots();
        int bottom = cfg.bottomStart();
        String query = holder.query;
        List<Waystone> filtered;
        if (query == null) {
            filtered = holder.allItems;
        } else {
            String lower = query.toLowerCase(Locale.ROOT);
            filtered = new ArrayList<>();
            for (Waystone w : holder.allItems) {
                String dimensionLabel = cfg.dimensionSectionOrDefault(dimensionKeyOf(w)).label();
                String haystack = (w.name() + " " + w.material() + " " + w.world() + " "
                        + w.x() + " " + w.y() + " " + w.z() + " " + w.ownerName() + " " + dimensionLabel)
                        .toLowerCase(Locale.ROOT);
                if (haystack.contains(lower)) {
                    filtered.add(w);
                }
            }
        }
        holder.filtered = filtered;
        Inventory inventory = holder.getInventory();
        inventory.clear();
        holder.pageSlots.clear();

        ItemStack filler = filler(cfg);
        int totalPages;
        if (cfg.dimensionSectionsEnabled()) {
            List<List<RowData>> pages = buildSectionPages(player, filtered, cfg);
            totalPages = Math.max(1, pages.size());
            holder.totalPages = totalPages;
            holder.page = Math.max(0, Math.min(holder.page, totalPages - 1));
            if (!pages.isEmpty()) {
                List<RowData> rows = pages.get(holder.page);
                for (int rowIndex = 0; rowIndex < rows.size() && rowIndex < contentRows; rowIndex++) {
                    RowData row = rows.get(rowIndex);
                    int base = rowIndex * 9;
                    if (row.header() != null) {
                        inventory.setItem(base, sectionHeaderItem(row.header()));
                        for (int column = 1; column < 9; column++) {
                            inventory.setItem(base + column, filler);
                        }
                    } else {
                        List<Waystone> rowItems = row.items();
                        for (int column = 0; column < rowItems.size() && column < 9; column++) {
                            Waystone waystone = rowItems.get(column);
                            inventory.setItem(base + column, waystoneItem(waystone, player, cfg));
                            holder.pageSlots.put(base + column, waystone);
                        }
                    }
                }
            }
        } else {
            totalPages = Math.max(1, (filtered.size() + contentSlots - 1) / contentSlots);
            holder.totalPages = totalPages;
            holder.page = Math.max(0, Math.min(holder.page, totalPages - 1));
            int start = holder.page * contentSlots;
            for (int i = 0; i < contentSlots && start + i < filtered.size(); i++) {
                Waystone waystone = filtered.get(start + i);
                inventory.setItem(i, waystoneItem(waystone, player, cfg));
                holder.pageSlots.put(i, waystone);
            }
        }

        for (int i = bottom; i < totalSlots; i++) {
            inventory.setItem(i, filler);
        }
        Waystone source = holder.context.sourceWaystoneId() > 0
                ? plugin.manager().get(holder.context.sourceWaystoneId())
                : null;
        if (source != null && holder.context.type() == WaystoneType.FAMILY) {
            inventory.setItem(bottom + FAMILY_SLOT_OFFSET, familySlotItem(source, player, cfg));
        }
        if (holder.page > 0) {
            inventory.setItem(bottom + PREV_SLOT_OFFSET, namedItem(Material.ARROW, cfg.buttonPrev()));
        }
        inventory.setItem(bottom + 1, namedItem(Material.PAPER,
                cfg.pageInfo().replace("%current%", String.valueOf(holder.page + 1))
                        .replace("%total%", String.valueOf(totalPages))));
        if (query != null) {
            inventory.setItem(bottom + 2, namedItem(Material.BOOK, cfg.buttonClear()));
        }
        if (canRename(player, holder.context)) {
            inventory.setItem(bottom + 3, namedItem(Material.NAME_TAG, cfg.buttonRename()));
        }
        inventory.setItem(bottom + 4, searchItem(cfg));
        if (source != null) {
            inventory.setItem(bottom + ICON_SLOT_OFFSET, iconSlotItem(source, player, cfg));
        }
        inventory.setItem(bottom + 7, namedItem(Material.BARRIER, cfg.buttonClose()));
        if (holder.page + 1 < totalPages) {
            inventory.setItem(bottom + 8, namedItem(Material.ARROW, cfg.buttonNext()));
        }
    }

    /**
     * 按维度把石碑分组并调整分区顺序：玩家当前维度（若有石碑）置顶，其余按配置列表顺序，
     * 未在配置中出现的维度按实际出现顺序追加。每个维度内部仍按距离、名称、ID 排序。
     */
    private List<DimensionGroup> buildDimensionGroups(Player player, List<Waystone> items, PluginConfig cfg) {
        Location playerLocation = player.getLocation();
        World playerWorld = playerLocation.getWorld();
        Comparator<Waystone> comparator = Comparator
                .comparingDouble((Waystone w) -> distanceSquared(w, playerLocation, playerWorld))
                .thenComparing(Waystone::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(Waystone::id);

        Map<String, List<Waystone>> byDimension = new LinkedHashMap<>();
        for (Waystone waystone : items) {
            byDimension.computeIfAbsent(dimensionKeyOf(waystone), key -> new ArrayList<>()).add(waystone);
        }
        for (List<Waystone> list : byDimension.values()) {
            list.sort(comparator);
        }

        Map<String, DimensionSection> ordered = new LinkedHashMap<>();
        String currentDimension = currentDimensionKey(player);
        if (!currentDimension.isEmpty() && byDimension.containsKey(currentDimension)) {
            ordered.put(currentDimension, cfg.dimensionSectionOrDefault(currentDimension));
        }
        for (DimensionSection section : cfg.dimensionSections()) {
            if (byDimension.containsKey(section.dimensionId()) && !ordered.containsKey(section.dimensionId())) {
                ordered.put(section.dimensionId(), section);
            }
        }
        for (String key : byDimension.keySet()) {
            ordered.computeIfAbsent(key, cfg::dimensionSectionOrDefault);
        }

        List<DimensionGroup> groups = new ArrayList<>();
        for (Map.Entry<String, DimensionSection> entry : ordered.entrySet()) {
            List<Waystone> list = byDimension.get(entry.getKey());
            if (list != null && !list.isEmpty()) {
                groups.add(new DimensionGroup(entry.getValue(), list));
            }
        }
        return groups;
    }

    /**
     * 分区模式的分页。每个分区由一行标识（第一格标识方块、后 8 格玻璃板隔断）和若干行石碑组成；
     * 一页内容区放不下下一个完整分区时换页，避免在页尾留下孤立的标识行。
     * 若单个维度的石碑超过一页容量，会在后续页重复该维度的标识行继续展示。
     */
    private List<List<RowData>> buildSectionPages(Player player, List<Waystone> items, PluginConfig cfg) {
        int contentRows = Math.max(1, cfg.rows() - 1);
        int maxItemsPerFreshPage = Math.max(1, (contentRows - 1) * 9);
        List<DimensionGroup> groups = buildDimensionGroups(player, items, cfg);
        List<List<RowData>> pages = new ArrayList<>();
        List<RowData> current = new ArrayList<>();
        for (DimensionGroup group : groups) {
            List<Waystone> list = group.items();
            int index = 0;
            while (index < list.size()) {
                int remaining = list.size() - index;
                int availableRows = contentRows - current.size();
                int availableItems = Math.max(0, (availableRows - 1) * 9);
                if (availableRows >= 2 && remaining <= availableItems) {
                    current.add(RowData.headerRow(group.section()));
                    addItemRows(current, list, index, remaining);
                    index = list.size();
                    if (current.size() >= contentRows) {
                        pages.add(List.copyOf(current));
                        current.clear();
                    }
                    continue;
                }
                if (current.isEmpty()) {
                    int take = Math.min(remaining, maxItemsPerFreshPage);
                    current.add(RowData.headerRow(group.section()));
                    addItemRows(current, list, index, take);
                    index += take;
                    if (current.size() >= contentRows) {
                        pages.add(List.copyOf(current));
                        current.clear();
                    }
                    continue;
                }
                pages.add(List.copyOf(current));
                current.clear();
            }
        }
        if (!current.isEmpty()) {
            pages.add(List.copyOf(current));
        }
        return pages;
    }

    private void addItemRows(List<RowData> rows, List<Waystone> items, int from, int count) {
        for (int start = 0; start < count; start += 9) {
            int end = Math.min(count, start + 9);
            rows.add(RowData.itemRow(items.subList(from + start, from + end)));
        }
    }

    private String dimensionKeyOf(Waystone waystone) {
        World world = Bukkit.getWorld(waystone.world());
        if (world != null) {
            return PluginConfig.normalizeDimensionId(world.getKey().toString());
        }
        return PluginConfig.normalizeDimensionId(waystone.world());
    }

    private String currentDimensionKey(Player player) {
        World world = player.getWorld();
        return world == null ? "" : PluginConfig.normalizeDimensionId(world.getKey().toString());
    }

    private ItemStack sectionHeaderItem(DimensionSection section) {
        ItemStack item = iconStack(section.icon(), Material.GRASS_BLOCK);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String label = section.label();
            meta.setDisplayName(label == null || label.isBlank() ? " " : "§f" + label);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack waystoneItem(Waystone waystone, Player player, PluginConfig cfg) {
        ItemStack item = baseIconFor(waystone, cfg);
        item.setAmount(1);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            item = new ItemStack(Material.LODESTONE);
            meta = item.getItemMeta();
        }
        if (meta != null) {
            meta.setDisplayName("§f" + waystone.name());
            List<String> lore = new ArrayList<>();
            lore.add("§7世界: §f" + waystone.world());
            lore.add("§7坐标: §f" + waystone.x() + ", " + waystone.y() + ", " + waystone.z());
            if (waystone.type() == WaystoneType.FAMILY) {
                lore.add("§7族: §f" + familyLabel(waystone, cfg));
            }
            Location location = player.getLocation();
            double ds = distanceSquared(waystone, location, location.getWorld());
            String distance = ds == Double.MAX_VALUE ? "跨世界" : String.format(Locale.ROOT, "%.1f 格", Math.sqrt(ds));
            lore.add("§7距离: §f" + distance);
            if (!waystone.ownerName().isBlank()) {
                lore.add("§7放置者: §f" + waystone.ownerName());
            }
            lore.add("§8#" + waystone.id());
            lore.add("§e点击传送");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * 取传送石碑当前使用的图标：优先使用放置者设置的自定义图标（序列化后的 ItemStack），
     * 没有自定义图标或数据损坏时回退到配置中的默认图标。
     */
    private ItemStack baseIconFor(Waystone waystone, PluginConfig cfg) {
        if (waystone.hasCustomIcon()) {
            try {
                ItemStack stored = ItemStack.deserializeBytes(waystone.icon());
                if (stored != null && !stored.getType().isAir()) {
                    return stored.clone();
                }
            } catch (Throwable t) {
                if (warnedIcons.add("stored:" + waystone.id())) {
                    plugin.getLogger().log(Level.WARNING,
                            "反序列化传送石碑自定义图标失败 id=" + waystone.id() + "，回退到默认图标", t);
                }
            }
        }
        WaystoneDefinition definition = cfg.waystone(waystone.material());
        IconSpec icon = definition != null ? definition.icon()
                : (waystone.type() == WaystoneType.FAMILY ? cfg.iconFamily() : cfg.iconNormal());
        return iconStack(icon, waystone.type());
    }

    /**
     * 底部图标槽：显示当前石碑正在使用的图标；所有玩家可见，但只有放置者可以点击替换。
     */
    private ItemStack iconSlotItem(Waystone source, Player player, PluginConfig cfg) {
        ItemStack item = baseIconFor(source, cfg);
        item.setAmount(1);
        ItemMeta meta = item.getItemMeta();
        String displayName = cfg.iconSlotName().replace("%name%", source.name());
        if (meta == null) {
            return namedItem(item.getType(), displayName);
        }
        meta.setDisplayName(displayName);
        List<String> lore = new ArrayList<>();
        for (String line : cfg.iconSlotLore()) {
            lore.add(line.replace("%name%", source.name()));
        }
        boolean owner = source.ownerUuid().equals(player.getUniqueId());
        lore.add(owner ? cfg.iconSlotHintOwner() : cfg.iconSlotHintOther());
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private void handleIconSlotClick(InventoryClickEvent event, WaystoneMenuHolder menu, Player player) {
        long sourceId = menu.context.sourceWaystoneId();
        if (sourceId <= 0) {
            return;
        }
        Waystone source = plugin.manager().get(sourceId);
        if (source == null) {
            return;
        }
        PluginConfig cfg = plugin.config();
        if (!source.ownerUuid().equals(player.getUniqueId())) {
            player.sendMessage(cfg.message("icon-no-permission"));
            return;
        }
        // 优先使用光标上的物品；光标为空时回退到主手物品。替换图标不会消耗该物品。
        ItemStack candidate = editableItem(event, player);
        if (candidate == null) {
            player.sendMessage(cfg.message("icon-empty-hand"));
            return;
        }
        byte[] iconBytes;
        try {
            iconBytes = normalizedItemBytes(candidate);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "序列化传送石碑图标失败", t);
            player.sendMessage(cfg.message("icon-invalid"));
            return;
        }
        if (iconBytes == null || iconBytes.length == 0 || iconBytes.length > MAX_STORED_ITEM_BYTES) {
            player.sendMessage(cfg.message("icon-invalid"));
            return;
        }
        plugin.manager().updateWaystoneIcon(sourceId, iconBytes).whenComplete((updated, error) -> runMain(() -> {
            if (!player.isOnline()) {
                return;
            }
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "更新传送石碑图标失败 id=" + sourceId, error);
                player.sendMessage(plugin.config().message("database-error"));
                return;
            }
            if (updated == null) {
                return;
            }
            player.sendMessage(plugin.config().message("icon-updated"));
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    openMenu(player, menu.context, menu.query, menu.page, null);
                }
            }, 2L);
        }));
    }

    /**
     * 取本次点击可用的物品：优先光标上的物品，光标为空时使用主手物品。
     * 替换图标 / 家族都不会消耗该物品。
     */
    private ItemStack editableItem(InventoryClickEvent event, Player player) {
        ItemStack candidate = event.getCursor();
        if (candidate == null || candidate.getType().isAir()) {
            candidate = player.getInventory().getItemInMainHand();
        }
        if (candidate == null || candidate.getType().isAir()) {
            return null;
        }
        return candidate;
    }

    /**
     * 底部左侧家族槽（仅同族传送石碑）：显示当前家族标识物品。
     * 所有玩家可见，但只有放置者可以用主手物品点击更换家族。
     */
    private ItemStack familySlotItem(Waystone source, Player player, PluginConfig cfg) {
        ItemStack item = effectiveFamilyItem(source, cfg);
        if (item == null || item.getType().isAir()) {
            item = iconStack(cfg.iconFamily(), WaystoneType.FAMILY);
        }
        item = item.clone();
        item.setAmount(1);
        ItemMeta meta = item.getItemMeta();
        String label = familyLabel(source, cfg);
        String displayName = cfg.familySlotName()
                .replace("%family%", label)
                .replace("%name%", source.name());
        if (meta == null) {
            return namedItem(item.getType(), displayName);
        }
        meta.setDisplayName(displayName);
        List<String> lore = new ArrayList<>();
        for (String line : cfg.familySlotLore()) {
            lore.add(line.replace("%family%", label).replace("%name%", source.name()));
        }
        boolean owner = source.ownerUuid().equals(player.getUniqueId());
        lore.add(owner ? cfg.familySlotHintOwner() : cfg.familySlotHintOther());
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * 同族传送石碑更换家族：使用主手（或光标）物品的完整 NBT/components 作为新的家族标识；
     * 家族是否相同由 {@link #familyKey} 对规范化后的物品序列化结果比较决定。
     */
    private void handleFamilySlotClick(InventoryClickEvent event, WaystoneMenuHolder menu, Player player) {
        if (menu.context.type() != WaystoneType.FAMILY) {
            return;
        }
        long sourceId = menu.context.sourceWaystoneId();
        if (sourceId <= 0) {
            return;
        }
        Waystone source = plugin.manager().get(sourceId);
        if (source == null || source.type() != WaystoneType.FAMILY) {
            return;
        }
        PluginConfig cfg = plugin.config();
        if (!source.ownerUuid().equals(player.getUniqueId())) {
            player.sendMessage(cfg.message("family-no-permission"));
            return;
        }
        ItemStack candidate = editableItem(event, player);
        if (candidate == null) {
            player.sendMessage(cfg.message("family-empty-hand"));
            return;
        }
        byte[] familyBytes;
        try {
            familyBytes = normalizedItemBytes(candidate);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "序列化传送石碑家族标识物品失败", t);
            player.sendMessage(cfg.message("family-invalid"));
            return;
        }
        if (familyBytes == null || familyBytes.length == 0 || familyBytes.length > MAX_STORED_ITEM_BYTES) {
            player.sendMessage(cfg.message("family-invalid"));
            return;
        }
        plugin.manager().updateWaystoneFamilyItem(sourceId, familyBytes).whenComplete((updated, error) -> runMain(() -> {
            if (!player.isOnline()) {
                return;
            }
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "更新传送石碑家族失败 id=" + sourceId, error);
                player.sendMessage(plugin.config().message("database-error"));
                return;
            }
            if (updated == null) {
                return;
            }
            player.sendMessage(plugin.config().message("family-updated"));
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    openMenu(player, menu.context, menu.query, menu.page, null);
                }
            }, 2L);
        }));
    }

    /**
     * 取该同族石碑当前有效的家族标识物品：有自定义记录时用记录的 ItemStack，
     * 否则默认使用该石碑方块对应的 CraftEngine 物品（找不到时回退到配置的默认图标）。
     */
    private ItemStack effectiveFamilyItem(Waystone waystone, PluginConfig cfg) {
        if (waystone.hasCustomFamilyItem()) {
            try {
                ItemStack stored = ItemStack.deserializeBytes(waystone.familyItem());
                if (stored != null && !stored.getType().isAir()) {
                    return stored.clone();
                }
            } catch (Throwable t) {
                if (warnedIcons.add("family-stored:" + waystone.id())) {
                    plugin.getLogger().log(Level.WARNING,
                            "反序列化传送石碑家族标识物品失败 id=" + waystone.id() + "，回退到默认家族物品", t);
                }
            }
        }
        return defaultFamilyItem(waystone, cfg);
    }

    /**
     * 默认家族标识物品：优先取该同族石碑方块对应的 CraftEngine 物品；
     * 找不到时尝试配置中的默认图标（仅当该图标能实际生成时）。返回 null 表示没有可用的默认物品，
     * 分组时会退回旧版 family 字符串作为兜底。
     */
    private ItemStack defaultFamilyItem(Waystone waystone, PluginConfig cfg) {
        try {
            BukkitItemDefinition definition = CraftEngineItems.byId(waystone.material());
            if (definition != null) {
                ItemStack stack = definition.buildBukkitItem();
                if (stack != null && !stack.getType().isAir()) {
                    return stack.clone();
                }
            } else if (warnedIcons.add("family-default:" + waystone.material())) {
                plugin.getLogger().warning("找不到 CraftEngine 物品 " + waystone.material()
                        + " 作为默认家族标识，尝试回退到图标配置。");
            }
        } catch (Throwable t) {
            if (warnedIcons.add("family-default-error:" + waystone.material())) {
                plugin.getLogger().log(Level.WARNING, "生成默认家族标识物品失败: " + waystone.material(), t);
            }
        }
        WaystoneDefinition definition = cfg.waystone(waystone.material());
        IconSpec icon = definition != null ? definition.icon() : cfg.iconFamily();
        if (icon != null) {
            if (icon.isCustom()) {
                try {
                    BukkitItemDefinition fallback = CraftEngineItems.byId(icon.customItemId());
                    if (fallback != null) {
                        ItemStack stack = fallback.buildBukkitItem();
                        if (stack != null && !stack.getType().isAir()) {
                            return stack.clone();
                        }
                    }
                } catch (Throwable t) {
                    if (warnedIcons.add("family-default-icon-error:" + waystone.material())) {
                        plugin.getLogger().log(Level.WARNING,
                                "生成默认家族标识的图标物品失败: " + waystone.material(), t);
                    }
                }
                return null;
            }
            Material material = icon.material();
            if (material != null && !material.isAir()) {
                return new ItemStack(material);
            }
        }
        return null;
    }

    private String familyLabel(Waystone waystone, PluginConfig cfg) {
        if (waystone.hasCustomFamilyItem()) {
            String label = itemLabel(effectiveFamilyItem(waystone, cfg));
            if (label != null && !label.isBlank()) {
                return label;
            }
        }
        String family = waystone.family();
        return (family == null || family.isBlank()) ? waystone.material() : family;
    }

    private String itemLabel(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return "";
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String name = meta.getDisplayName();
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        try {
            Key customId = CraftEngineItems.getCustomItemId(item);
            if (customId != null) {
                return customId.namespace() + ":" + customId.value();
            }
        } catch (Throwable ignored) {
            // 不是 CraftEngine 自定义物品时忽略
        }
        return item.getType().name().toLowerCase(Locale.ROOT);
    }

    /**
     * 计算同族石碑的家族 key：
     * - 有自定义家族标识物品时："item:" + SHA-256(规范化 ItemStack 序列化字节)；
     * - 没有自定义记录时，用该方块默认物品（或默认图标物品）的序列化字节计算同样的 key；
     * - 默认物品也无法生成时退回旧版配置 family 字符串作为兜底。
     * 只规范化堆叠数量为 1，其余 NBT/components（名称、lore、附魔、CE 自定义数据等）全部参与比较。
     */
    private String familyKey(Waystone waystone, PluginConfig cfg) {
        if (waystone == null || waystone.type() != WaystoneType.FAMILY) {
            return "";
        }
        if (waystone.hasCustomFamilyItem()) {
            return "item:" + sha256(waystone.familyItem());
        }
        try {
            ItemStack defaultItem = defaultFamilyItem(waystone, cfg);
            if (defaultItem != null && !defaultItem.getType().isAir()) {
                byte[] bytes = normalizedItemBytes(defaultItem);
                if (bytes != null && bytes.length > 0) {
                    return "item:" + sha256(bytes);
                }
            }
        } catch (Throwable t) {
            if (warnedIcons.add("family-key-error:" + waystone.material())) {
                plugin.getLogger().log(Level.WARNING, "计算默认家族标识失败: " + waystone.material(), t);
            }
        }
        String legacy = waystone.family();
        if (legacy == null || legacy.isBlank()) {
            legacy = waystone.material();
        }
        return "legacy:" + legacy.trim().toLowerCase(Locale.ROOT);
    }
    private byte[] normalizedItemBytes(ItemStack item) {
        ItemStack normalized = item.clone();
        normalized.setAmount(1);
        return normalized.serializeAsBytes();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private ItemStack iconStack(IconSpec icon, WaystoneType type) {
        return iconStack(icon, type == WaystoneType.FAMILY ? Material.ENDER_PEARL : Material.LODESTONE);
    }

    private ItemStack iconStack(IconSpec icon, Material fallbackMaterial) {
        if (icon != null && icon.isCustom()) {
            String itemId = icon.customItemId();
            try {
                BukkitItemDefinition definition = CraftEngineItems.byId(itemId);
                if (definition != null) {
                    ItemStack stack = definition.buildBukkitItem();
                    if (stack != null && !stack.getType().isAir()) {
                        return stack.clone();
                    }
                } else if (warnedIcons.add(itemId)) {
                    plugin.getLogger().warning("找不到 CraftEngine 图标物品: " + itemId + "，已回退到默认图标。");
                }
            } catch (Throwable t) {
                if (warnedIcons.add(itemId)) {
                    plugin.getLogger().log(Level.WARNING, "生成 CraftEngine 图标物品失败: " + itemId, t);
                }
            }
        }
        Material material = icon != null && !icon.isCustom() ? icon.material() : null;
        if (material == null || material.isAir()) {
            material = (fallbackMaterial == null || fallbackMaterial.isAir()) ? Material.LODESTONE : fallbackMaterial;
        }
        return new ItemStack(material);
    }

    private ItemStack searchItem(PluginConfig cfg) {
        return searchItem(cfg, cfg.buttonSearch(), null);
    }

    private ItemStack searchItem(PluginConfig cfg, String name, List<String> lore) {
        ItemStack item = iconStack(cfg.searchButtonIcon(), Material.LEAD);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return namedItem(Material.LEAD, name, lore);
        }
        meta.setDisplayName(name == null ? " " : name);
        if (lore != null && !lore.isEmpty()) {
            meta.setLore(new ArrayList<>(lore));
        }
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack filler(PluginConfig cfg) {
        return namedItem(cfg.fillerMaterial(), " ");
    }

    private ItemStack namedItem(Material material, String name) {
        Material actual = (material == null || material.isAir()) ? Material.STONE : material;
        ItemStack item = new ItemStack(actual);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name == null ? " " : name);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack namedItem(Material material, String name, List<String> lore) {
        Material actual = (material == null || material.isAir()) ? Material.PAPER : material;
        ItemStack item = new ItemStack(actual);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name == null ? " " : name);
            if (lore != null && !lore.isEmpty()) {
                meta.setLore(new ArrayList<>(lore));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private void openSearchAnvil(Player player, WaystoneMenuHolder menu) {
        openAnvil(player, menu, AnvilMode.SEARCH, -1);
    }

    private void openRenameAnvil(Player player, WaystoneMenuHolder menu) {
        if (!canRename(player, menu.context)) {
            return;
        }
        openAnvil(player, menu, AnvilMode.RENAME, menu.context.sourceWaystoneId());
    }

    private void openAnvil(Player player, WaystoneMenuHolder menu, AnvilMode mode, long targetWaystoneId) {
        PluginConfig cfg = plugin.config();
        AnvilSession session = new AnvilSession(menu.context, menu.query, menu.page, menu.allItems, mode, targetWaystoneId);
        UUID uuid = player.getUniqueId();
        anvilSessions.put(uuid, session);
        InventoryView view;
        try {
            // 必须使用真实的铁砧菜单，createInventory(ANVIL) 返回的是 CraftInventoryCustom，不能转成 AnvilInventory
            view = player.openAnvil(player.getLocation(), true);
        } catch (Throwable t) {
            anvilSessions.remove(uuid, session);
            plugin.getLogger().log(Level.SEVERE, "打开铁砧界面失败", t);
            return;
        }
        if (view == null) {
            anvilSessions.remove(uuid, session);
            return;
        }
        Inventory top = view.getTopInventory();
        session.topInventory = top;
        String title = mode == AnvilMode.RENAME ? cfg.anvilTitleRename() : cfg.anvilTitle();
        try {
            view.setTitle(title);
        } catch (Throwable ignored) {
            // 部分实现不支持修改真实铁砧菜单标题
        }
        if (mode == AnvilMode.RENAME) {
            Waystone source = plugin.manager().get(targetWaystoneId);
            List<String> lore = new ArrayList<>(cfg.anvilRenameInputLore());
            lore.add("§7当前名称: §f" + (source == null ? "" : source.name()));
            top.setItem(0, placeholder(namedItem(Material.NAME_TAG, cfg.anvilRenameInputName(), lore)));
            top.setItem(2, placeholder(namedItem(Material.PAPER, cfg.anvilResultRenameEmpty(), cfg.anvilResultLore())));
        } else {
            top.setItem(0, placeholder(searchItem(cfg, cfg.anvilInputName(), cfg.anvilInputLore())));
            top.setItem(2, placeholder(namedItem(Material.PAPER, cfg.anvilResultEmpty(), cfg.anvilResultLore())));
        }
    }

    private ItemStack placeholder(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(placeholderKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    private boolean isPlaceholder(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(placeholderKey, PersistentDataType.BYTE);
    }

    private void clearAnvilInventory(Inventory top) {
        if (top == null || top.getType() != InventoryType.ANVIL) {
            return;
        }
        try {
            for (int i = 0; i < top.getSize(); i++) {
                top.setItem(i, null);
            }
        } catch (Throwable ignored) {
            // 菜单已经关闭或实现不支持直接清槽，后续 cleanupPlaceholders 会兜底
        }
    }

    /**
     * 真实铁砧菜单关闭时会把输入槽的占位物品还回玩家（或掉落并被自动拾取）。
     * 占位物品都带 PDC 标记，这里只清除带标记的物品，不影响玩家自己的真实物品。
     */
    private void cleanupPlaceholders(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        boolean changed = false;
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isPlaceholder(contents[i])) {
                player.getInventory().setItem(i, null);
                changed = true;
            }
        }
        if (isPlaceholder(player.getItemOnCursor())) {
            player.setItemOnCursor(null);
            changed = true;
        }
        if (changed) {
            player.updateInventory();
        }
        for (Entity entity : player.getWorld().getNearbyEntities(player.getLocation(), 4.0, 4.0, 4.0)) {
            if (entity instanceof Item dropped && isPlaceholder(dropped.getItemStack())) {
                dropped.remove();
            }
        }
    }

    private AnvilSession sessionFor(Player player, Inventory top) {
        if (player == null || top == null) {
            return null;
        }
        if (top.getType() != InventoryType.ANVIL) {
            return null;
        }
        return anvilSessions.get(player.getUniqueId());
    }

    private boolean isOurView(InventoryView view) {
        if (view == null) {
            return false;
        }
        if (view.getTopInventory().getHolder() instanceof WaystoneMenuHolder) {
            return true;
        }
        if (view.getPlayer() instanceof Player player) {
            return sessionFor(player, view.getTopInventory()) != null;
        }
        return false;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof WaystoneMenuHolder menu) {
            handleMenuClick(event, menu);
            return;
        }
        if (event.getWhoClicked() instanceof Player player) {
            AnvilSession session = sessionFor(player, event.getView().getTopInventory());
            if (session != null) {
                handleAnvilClick(event, session);
            }
        }
    }

    private void handleMenuClick(InventoryClickEvent event, WaystoneMenuHolder menu) {
        event.setCancelled(true);
        Inventory top = event.getView().getTopInventory();
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        ClickType clickType = event.getClick();
        if (clickType != ClickType.LEFT && clickType != ClickType.RIGHT) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        PluginConfig cfg = plugin.config();
        int bottom = cfg.bottomStart();
        if (slot == bottom + PREV_SLOT_OFFSET) {
            if (menu.page > 0) {
                menu.page--;
                rebuild(menu, player);
            }
            return;
        }
        if (slot == bottom + FAMILY_SLOT_OFFSET) {
            handleFamilySlotClick(event, menu, player);
            return;
        }
        if (slot == bottom + 8) {
            if (menu.page + 1 < menu.totalPages) {
                menu.page++;
                rebuild(menu, player);
            }
            return;
        }
        if (slot == bottom + 4) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    openSearchAnvil(player, menu);
                }
            });
            return;
        }
        if (slot == bottom + ICON_SLOT_OFFSET) {
            handleIconSlotClick(event, menu, player);
            return;
        }
        if (slot == bottom + 3) {
            if (canRename(player, menu.context)) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) {
                        openRenameAnvil(player, menu);
                    }
                });
            }
            return;
        }
        if (slot == bottom + 2) {
            if (menu.query != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) {
                        openMenu(player, menu.context, null, 0, menu.allItems);
                    }
                });
            }
            return;
        }
        if (slot == bottom + 7) {
            plugin.getServer().getScheduler().runTask(plugin, () -> player.closeInventory());
            return;
        }
        Waystone target = menu.pageSlots.get(slot);
        if (target == null) {
            return;
        }
        // 只有从传送石物品打开的列表传送成功后才进入传送石冷却；
        // 打开列表本身、或从传送石碑方块打开的列表传送都不计入传送石冷却。
        Runnable onSuccess = menu.context.sourceWaystoneId() <= 0
                ? () -> plugin.blockListener().startWarpStoneCooldown(player.getUniqueId())
                : null;
        if (plugin.teleport().request(player, target, onSuccess)) {
            plugin.getServer().getScheduler().runTask(plugin, () -> player.closeInventory());
        }
    }

    private void handleAnvilClick(InventoryClickEvent event, AnvilSession anvil) {
        event.setCancelled(true);
        Inventory top = event.getView().getTopInventory();
        if (event.getRawSlot() != 2) {
            return;
        }
        ClickType clickType = event.getClick();
        if (clickType != ClickType.LEFT && clickType != ClickType.SHIFT_LEFT) {
            return;
        }
        if (anvil.completed) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        String text = null;
        if (top instanceof AnvilInventory anvilInventory) {
            text = anvilInventory.getRenameText();
        }
        if (text == null) {
            text = anvil.lastRenameText;
        }
        String newQuery = normalizeQuery(text);
        anvil.completed = true;
        Inventory anvilTop = event.getView().getTopInventory();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                clearAnvilInventory(anvilTop);
                player.closeInventory();
            }
        });
        PluginConfig cfg = plugin.config();
        if (anvil.mode == AnvilMode.SEARCH) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    openMenu(player, anvil.context, newQuery, 0, anvil.allItems);
                }
            }, 2L);
            return;
        }
        // RENAME
        if (newQuery == null) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    player.sendMessage(cfg.message("rename-empty"));
                    openMenu(player, anvil.context, anvil.previousQuery, anvil.previousPage, anvil.allItems);
                }
            }, 2L);
            return;
        }
        Waystone source = plugin.manager().get(anvil.targetWaystoneId);
        if (source == null || !source.ownerUuid().equals(player.getUniqueId())) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    player.sendMessage(cfg.message("rename-no-permission"));
                    openMenu(player, anvil.context, anvil.previousQuery, anvil.previousPage, anvil.allItems);
                }
            }, 2L);
            return;
        }
        plugin.manager().renameWaystone(anvil.targetWaystoneId, newQuery).whenComplete((updated, error) -> runMain(() -> {
            if (!player.isOnline()) {
                return;
            }
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "重命名传送石碑失败", error);
                player.sendMessage(plugin.config().message("database-error"));
            } else if (updated != null) {
                player.sendMessage(plugin.config().message("renamed", "%name%", updated.name()));
            }
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    openMenu(player, anvil.context, anvil.previousQuery, anvil.previousPage, null);
                }
            }, 2L);
        }));
    }

    @EventHandler
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        AnvilSession anvil = sessionFor(player, event.getView().getTopInventory());
        if (anvil == null) {
            return;
        }
        String text = event.getInventory().getRenameText();
        if (text == null) {
            text = "";
        }
        anvil.lastRenameText = text;
        PluginConfig cfg = plugin.config();
        String clean = text.replaceAll("§.", "").trim();
        String name;
        if (anvil.mode == AnvilMode.RENAME) {
            name = clean.isEmpty()
                    ? cfg.anvilResultRenameEmpty()
                    : cfg.anvilResultRename().replace("%query%", clean);
        } else {
            name = clean.isEmpty()
                    ? cfg.anvilResultEmpty()
                    : cfg.anvilResultName().replace("%query%", clean);
        }
        ItemStack result = placeholder(namedItem(Material.PAPER, name, cfg.anvilResultLore()));
        event.setResult(result);
        try {
            event.getInventory().setRepairCost(0);
            event.getInventory().setBypassCost(true);
        } catch (RuntimeException ignored) {
            // 某些实现可能不支持，点击事件已全部取消，不会真的消耗经验。
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof WaystoneMenuHolder menu) {
            activeRequests.remove(menu.context.playerUuid(), menu.requestId);
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        AnvilSession anvil = sessionFor(player, event.getView().getTopInventory());
        if (anvil == null) {
            return;
        }
        clearAnvilInventory(event.getView().getTopInventory());
        anvilSessions.remove(player.getUniqueId(), anvil);
        plugin.getServer().getScheduler().runTask(plugin, () -> cleanupPlaceholders(player));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> cleanupPlaceholders(player), 3L);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> cleanupPlaceholders(player), 10L);
        if (anvil.completed) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                openMenu(player, anvil.context, anvil.previousQuery, anvil.previousPage, anvil.allItems);
            }
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (isOurView(event.getView())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCreative(InventoryCreativeEvent event) {
        if (isOurView(event.getView())) {
            event.setCancelled(true);
        }
    }
}
