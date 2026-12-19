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
import top.fmutren.waystone.config.PluginConfig.IconSpec;
import top.fmutren.waystone.config.PluginConfig.WaystoneDefinition;
import top.fmutren.waystone.data.Coord;
import top.fmutren.waystone.data.Waystone;
import top.fmutren.waystone.data.WaystoneType;

import java.util.ArrayList;
import java.util.Comparator;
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

    private record UnlockState(Waystone waystone, boolean newlyUnlocked) {
    }

    private record OpenResult(Waystone source, List<Waystone> list, boolean newlyUnlocked) {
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
                        : plugin.manager().findFamily(definition.family()))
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
                : plugin.manager().findFamily(context.family());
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
        Location playerLocation = player.getLocation();
        World playerWorld = playerLocation.getWorld();
        List<Waystone> sorted = new ArrayList<>(preloaded);
        if (plugin.config().hideSelfWaystone() && context.sourceWaystoneId() > 0) {
            sorted.removeIf(w -> w.id() == context.sourceWaystoneId());
        }
        sorted.sort(Comparator.comparingDouble((Waystone w) -> distanceSquared(w, playerLocation, playerWorld))
                .thenComparing(Waystone::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(Waystone::id));
        WaystoneMenuHolder holder = new WaystoneMenuHolder(context, requestId, sorted, query, Math.max(0, requestedPage));
        PluginConfig cfg = plugin.config();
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
                String haystack = (w.name() + " " + w.material() + " " + w.world() + " "
                        + w.x() + " " + w.y() + " " + w.z() + " " + w.ownerName()).toLowerCase(Locale.ROOT);
                if (haystack.contains(lower)) {
                    filtered.add(w);
                }
            }
        }
        holder.filtered = filtered;
        int totalPages = Math.max(1, (filtered.size() + contentSlots - 1) / contentSlots);
        holder.totalPages = totalPages;
        holder.page = Math.max(0, Math.min(holder.page, totalPages - 1));
        Inventory inventory = holder.getInventory();
        inventory.clear();
        holder.pageSlots.clear();

        ItemStack filler = filler(cfg);
        for (int i = bottom; i < totalSlots; i++) {
            inventory.setItem(i, filler);
        }
        int start = holder.page * contentSlots;
        for (int i = 0; i < contentSlots && start + i < filtered.size(); i++) {
            Waystone waystone = filtered.get(start + i);
            inventory.setItem(i, waystoneItem(waystone, player, cfg));
            holder.pageSlots.put(i, waystone);
        }
        if (holder.page > 0) {
            inventory.setItem(bottom, namedItem(Material.ARROW, cfg.buttonPrev()));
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
        inventory.setItem(bottom + 7, namedItem(Material.BARRIER, cfg.buttonClose()));
        if (holder.page + 1 < totalPages) {
            inventory.setItem(bottom + 8, namedItem(Material.ARROW, cfg.buttonNext()));
        }
    }

    private ItemStack waystoneItem(Waystone waystone, Player player, PluginConfig cfg) {
        WaystoneDefinition definition = cfg.waystone(waystone.material());
        IconSpec icon = definition != null ? definition.icon()
                : (waystone.type() == WaystoneType.FAMILY ? cfg.iconFamily() : cfg.iconNormal());
        ItemStack item = iconStack(icon, waystone.type());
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
                lore.add("§7族: §f" + waystone.family());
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
        if (slot == bottom) {
            if (menu.page > 0) {
                menu.page--;
                rebuild(menu, player);
            }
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
