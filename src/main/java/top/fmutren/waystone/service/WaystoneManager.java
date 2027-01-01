package top.fmutren.waystone.service;

import top.fmutren.waystone.data.Coord;
import top.fmutren.waystone.data.Waystone;
import top.fmutren.waystone.data.WaystoneRepository;
import top.fmutren.waystone.data.WaystoneType;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class WaystoneManager {

    @FunctionalInterface
    private interface DbTask<T> {
        T run() throws Exception;
    }

    private final Logger logger;
    private final AtomicInteger threadCounter = new AtomicInteger();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Waystone-DB-" + threadCounter.incrementAndGet());
        t.setDaemon(true);
        return t;
    });
    private final ConcurrentHashMap<Long, Waystone> byId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Coord, Waystone> byCoord = new ConcurrentHashMap<>();
    private WaystoneRepository repository;

    public WaystoneManager(Logger logger) {
        this.logger = logger;
    }

    public void initialize(Path databaseFile) throws Exception {
        this.repository = new WaystoneRepository(databaseFile);
        List<Waystone> all = repository.findAll();
        for (Waystone w : all) {
            byId.put(w.id(), w);
            byCoord.put(w.coord(), w);
        }
        logger.info("已从数据库加载 " + all.size() + " 个传送石碑。");
    }

    public Waystone get(Coord coord) {
        return coord == null ? null : byCoord.get(coord);
    }

    public Waystone get(long id) {
        return byId.get(id);
    }

    public int cachedCount() {
        return byId.size();
    }

    private <T> CompletableFuture<T> submit(DbTask<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    future.complete(task.run());
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException e) {
            future.completeExceptionally(e);
        }
        return future;
    }

    public CompletableFuture<Waystone> createOrReplace(WaystoneType type,
                                                       String family,
                                                       String material,
                                                       Coord coord,
                                                       UUID ownerUuid,
                                                       String ownerName,
                                                       String name,
                                                       boolean unlockOwner) {
        return submit(() -> {
            long now = System.currentTimeMillis();
            Waystone old = byCoord.get(coord);
            Waystone created = repository.createOrReplace(type, family, material, coord,
                    ownerUuid, ownerName, name, now, unlockOwner);
            if (old != null && old.id() != created.id()) {
                byId.remove(old.id());
            }
            byCoord.put(coord, created);
            byId.put(created.id(), created);
            return created;
        });
    }

    public void removeWaystone(Waystone waystone) {
        if (waystone == null) {
            return;
        }
        byId.remove(waystone.id(), waystone);
        byCoord.remove(waystone.coord(), waystone);
        submit(() -> {
            if (repository != null) {
                repository.deleteById(waystone.id());
            }
            return null;
        }).exceptionally(ex -> {
            logger.log(Level.SEVERE, "删除传送石碑失败 id=" + waystone.id(), ex);
            return null;
        });
    }

    public CompletableFuture<Boolean> ensureUnlock(UUID playerUuid, long waystoneId) {
        return submit(() -> repository.ensureUnlock(playerUuid, waystoneId, System.currentTimeMillis()));
    }

    public CompletableFuture<Waystone> renameWaystone(long waystoneId, String newName) {
        return submit(() -> {
            Waystone existing = byId.get(waystoneId);
            if (existing == null) {
                return null;
            }
            repository.rename(waystoneId, newName);
            Waystone updated = new Waystone(existing.id(), existing.type(), existing.family(), existing.material(),
                    existing.coord(), existing.ownerUuid(), existing.ownerName(), newName, existing.createdAt(),
                    existing.icon(), existing.familyItem());
            byId.put(waystoneId, updated);
            Waystone cachedByCoord = byCoord.get(existing.coord());
            if (cachedByCoord != null && cachedByCoord.id() == waystoneId) {
                byCoord.put(existing.coord(), updated);
            }
            return updated;
        });
    }

    /**
     * 更新传送石碑的自定义图标（序列化后的 ItemStack）。传 null 或空数组会恢复为配置中的默认图标。
     */
    public CompletableFuture<Waystone> updateWaystoneIcon(long waystoneId, byte[] icon) {
        return submit(() -> {
            Waystone existing = byId.get(waystoneId);
            if (existing == null) {
                return null;
            }
            byte[] stored = (icon == null || icon.length == 0) ? null : icon.clone();
            repository.updateIcon(waystoneId, stored);
            Waystone updated = new Waystone(existing.id(), existing.type(), existing.family(), existing.material(),
                    existing.coord(), existing.ownerUuid(), existing.ownerName(), existing.name(), existing.createdAt(),
                    stored, existing.familyItem());
            byId.put(waystoneId, updated);
            Waystone cachedByCoord = byCoord.get(existing.coord());
            if (cachedByCoord != null && cachedByCoord.id() == waystoneId) {
                byCoord.put(existing.coord(), updated);
            }
            return updated;
        });
    }

    /**
     * 更新同族传送石碑的家族标识物品（序列化后的 ItemStack，NBT/components 决定家族归属）。
     * 传 null 或空数组会恢复为默认家族（该石碑方块对应的物品）。
     */
    public CompletableFuture<Waystone> updateWaystoneFamilyItem(long waystoneId, byte[] familyItem) {
        return submit(() -> {
            Waystone existing = byId.get(waystoneId);
            if (existing == null || existing.type() != WaystoneType.FAMILY) {
                return null;
            }
            byte[] stored = (familyItem == null || familyItem.length == 0) ? null : familyItem.clone();
            repository.updateFamilyItem(waystoneId, stored);
            Waystone updated = new Waystone(existing.id(), existing.type(), existing.family(), existing.material(),
                    existing.coord(), existing.ownerUuid(), existing.ownerName(), existing.name(), existing.createdAt(),
                    existing.icon(), stored);
            byId.put(waystoneId, updated);
            Waystone cachedByCoord = byCoord.get(existing.coord());
            if (cachedByCoord != null && cachedByCoord.id() == waystoneId) {
                byCoord.put(existing.coord(), updated);
            }
            return updated;
        });
    }

    public CompletableFuture<List<Waystone>> findUnlockedNormal(UUID playerUuid) {
        return submit(() -> repository.findUnlockedNormal(playerUuid));
    }

    /**
     * 加载全部同族传送石碑，由上层按家族标识物品（NBT/components）过滤出同一家族。
     */
    public CompletableFuture<List<Waystone>> findAllFamily() {
        return submit(repository::findAllFamily);
    }

    public CompletableFuture<List<Waystone>> findFamily(String family) {
        return submit(() -> repository.findFamily(family));
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        if (repository != null) {
            try {
                repository.close();
            } catch (Exception e) {
                logger.log(Level.WARNING, "关闭数据库连接时出错", e);
            }
        }
    }
}
