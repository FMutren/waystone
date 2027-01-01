package top.fmutren.waystone.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * SQLite 持久层。所有方法都是同步的，调用方必须保证在数据库线程执行（初始化阶段除外）。
 */
public final class WaystoneRepository implements AutoCloseable {

    private static final String COLUMNS =
            "id, type, family, material, world, x, y, z, owner_uuid, owner_name, name, created_at, icon, family_item";

    private final Connection connection;
    private final Object lock = new Object();

    public WaystoneRepository(Path databaseFile) throws SQLException, ClassNotFoundException {
        Class.forName("org.sqlite.JDBC");
        if (databaseFile.getParent() != null) {
            try {
                Files.createDirectories(databaseFile.getParent());
            } catch (IOException e) {
                throw new SQLException("无法创建数据库目录: " + databaseFile.getParent(), e);
            }
        }
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.toAbsolutePath());
        initSchema();
    }

    private void initSchema() throws SQLException {
        synchronized (lock) {
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA foreign_keys = ON");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS ws_waystones (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            type TEXT NOT NULL,
                            family TEXT NOT NULL DEFAULT '',
                            material TEXT NOT NULL,
                            world TEXT NOT NULL,
                            x INTEGER NOT NULL,
                            y INTEGER NOT NULL,
                            z INTEGER NOT NULL,
                            owner_uuid TEXT NOT NULL,
                            owner_name TEXT NOT NULL DEFAULT '',
                            name TEXT NOT NULL,
                            created_at INTEGER NOT NULL,
                            icon BLOB,
                            family_item BLOB,
                            UNIQUE (world, x, y, z)
                        )
                        """);
                st.execute("""
                        CREATE TABLE IF NOT EXISTS ws_unlocks (
                            player_uuid TEXT NOT NULL,
                            waystone_id INTEGER NOT NULL,
                            unlocked_at INTEGER NOT NULL,
                            PRIMARY KEY (player_uuid, waystone_id),
                            FOREIGN KEY (waystone_id) REFERENCES ws_waystones(id) ON DELETE CASCADE
                        )
                        """);
                st.execute("CREATE INDEX IF NOT EXISTS idx_ws_waystones_family ON ws_waystones(type, family)");
                st.execute("CREATE INDEX IF NOT EXISTS idx_ws_unlocks_player ON ws_unlocks(player_uuid)");
            }
            // 旧版本数据库升级：为已有的 ws_waystones 表补充自定义图标与家族标识物品列（序列化后的 ItemStack）
            if (!hasColumn("ws_waystones", "icon")) {
                try (Statement st = connection.createStatement()) {
                    st.execute("ALTER TABLE ws_waystones ADD COLUMN icon BLOB");
                }
            }
            if (!hasColumn("ws_waystones", "family_item")) {
                try (Statement st = connection.createStatement()) {
                    st.execute("ALTER TABLE ws_waystones ADD COLUMN family_item BLOB");
                }
            }
        }
    }

    private boolean hasColumn(String table, String column) throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) {
                if (column.equalsIgnoreCase(rs.getString("name"))) {
                    return true;
                }
            }
        }
        return false;
    }

    public List<Waystone> findAll() throws SQLException {
        synchronized (lock) {
            List<Waystone> result = new ArrayList<>();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("SELECT " + COLUMNS + " FROM ws_waystones")) {
                while (rs.next()) {
                    result.add(readRow(rs));
                }
            }
            return result;
        }
    }

    public Waystone createOrReplace(WaystoneType type,
                                    String family,
                                    String material,
                                    Coord coord,
                                    UUID ownerUuid,
                                    String ownerName,
                                    String name,
                                    long createdAt,
                                    boolean unlockOwner) throws SQLException {
        synchronized (lock) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                String deleteUnlocksForCoord = "DELETE FROM ws_unlocks WHERE waystone_id IN "
                        + "(SELECT id FROM ws_waystones WHERE world = ? AND x = ? AND y = ? AND z = ?)";
                try (PreparedStatement ps = connection.prepareStatement(deleteUnlocksForCoord)) {
                    ps.setString(1, coord.world());
                    ps.setInt(2, coord.x());
                    ps.setInt(3, coord.y());
                    ps.setInt(4, coord.z());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM ws_waystones WHERE world = ? AND x = ? AND y = ? AND z = ?")) {
                    ps.setString(1, coord.world());
                    ps.setInt(2, coord.x());
                    ps.setInt(3, coord.y());
                    ps.setInt(4, coord.z());
                    ps.executeUpdate();
                }
                long id;
                String insertSql = "INSERT INTO ws_waystones (type, family, material, world, x, y, z, owner_uuid, owner_name, name, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
                try (PreparedStatement ps = connection.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, type.name().toLowerCase(java.util.Locale.ROOT));
                    ps.setString(2, family == null ? "" : family);
                    ps.setString(3, material);
                    ps.setString(4, coord.world());
                    ps.setInt(5, coord.x());
                    ps.setInt(6, coord.y());
                    ps.setInt(7, coord.z());
                    ps.setString(8, ownerUuid.toString());
                    ps.setString(9, ownerName == null ? "" : ownerName);
                    ps.setString(10, name);
                    ps.setLong(11, createdAt);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (keys.next()) {
                            id = keys.getLong(1);
                        } else {
                            id = lastInsertId();
                        }
                    }
                }
                if (unlockOwner) {
                    insertUnlock(ownerUuid, id, createdAt);
                }
                connection.commit();
                return new Waystone(id, type, family == null ? "" : family, material, coord,
                        ownerUuid, ownerName == null ? "" : ownerName, name, createdAt, null, null);
            } catch (SQLException e) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // 保留原始异常
                }
                throw e;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        }
    }

    private long lastInsertId() throws SQLException {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT last_insert_rowid()")) {
            return rs.next() ? rs.getLong(1) : -1L;
        }
    }

    private boolean insertUnlock(UUID playerUuid, long waystoneId, long unlockedAt) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT OR IGNORE INTO ws_unlocks (player_uuid, waystone_id, unlocked_at) VALUES (?, ?, ?)")) {
            ps.setString(1, playerUuid.toString());
            ps.setLong(2, waystoneId);
            ps.setLong(3, unlockedAt);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean ensureUnlock(UUID playerUuid, long waystoneId, long unlockedAt) throws SQLException {
        synchronized (lock) {
            return insertUnlock(playerUuid, waystoneId, unlockedAt);
        }
    }

    public void rename(long waystoneId, String name) throws SQLException {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE ws_waystones SET name = ? WHERE id = ?")) {
                ps.setString(1, name);
                ps.setLong(2, waystoneId);
                ps.executeUpdate();
            }
        }
    }

    public void updateIcon(long waystoneId, byte[] icon) throws SQLException {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE ws_waystones SET icon = ? WHERE id = ?")) {
                if (icon == null || icon.length == 0) {
                    ps.setNull(1, java.sql.Types.BLOB);
                } else {
                    ps.setBytes(1, icon);
                }
                ps.setLong(2, waystoneId);
                ps.executeUpdate();
            }
        }
    }

    public void updateFamilyItem(long waystoneId, byte[] familyItem) throws SQLException {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE ws_waystones SET family_item = ? WHERE id = ?")) {
                if (familyItem == null || familyItem.length == 0) {
                    ps.setNull(1, java.sql.Types.BLOB);
                } else {
                    ps.setBytes(1, familyItem);
                }
                ps.setLong(2, waystoneId);
                ps.executeUpdate();
            }
        }
    }

    public void deleteById(long waystoneId) throws SQLException {
        synchronized (lock) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM ws_unlocks WHERE waystone_id = ?")) {
                    ps.setLong(1, waystoneId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = connection.prepareStatement("DELETE FROM ws_waystones WHERE id = ?")) {
                    ps.setLong(1, waystoneId);
                    ps.executeUpdate();
                }
                connection.commit();
            } catch (SQLException e) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // 保留原始异常
                }
                throw e;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        }
    }

    public List<Waystone> findUnlockedNormal(UUID playerUuid) throws SQLException {
        synchronized (lock) {
            String sql = "SELECT w.id, w.type, w.family, w.material, w.world, w.x, w.y, w.z, "
                    + "w.owner_uuid, w.owner_name, w.name, w.created_at, w.icon, w.family_item "
                    + "FROM ws_waystones w INNER JOIN ws_unlocks u ON w.id = u.waystone_id "
                    + "WHERE u.player_uuid = ? AND w.type = 'normal' ORDER BY w.created_at, w.id";
            List<Waystone> result = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, playerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        result.add(readRow(rs));
                    }
                }
            }
            return result;
        }
    }

    public List<Waystone> findFamily(String family) throws SQLException {
        synchronized (lock) {
            String sql = "SELECT " + COLUMNS + " FROM ws_waystones WHERE type = 'family' AND family = ? ORDER BY created_at, id";
            List<Waystone> result = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, family);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        result.add(readRow(rs));
                    }
                }
            }
            return result;
        }
    }

    /**
     * 加载全部同族传送石碑（所有 family），由上层按家族标识物品（NBT/components）过滤。
     */
    public List<Waystone> findAllFamily() throws SQLException {
        synchronized (lock) {
            String sql = "SELECT " + COLUMNS + " FROM ws_waystones WHERE type = 'family' ORDER BY created_at, id";
            List<Waystone> result = new ArrayList<>();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                while (rs.next()) {
                    result.add(readRow(rs));
                }
            }
            return result;
        }
    }

    private Waystone readRow(ResultSet rs) throws SQLException {
        long id = rs.getLong("id");
        WaystoneType type = WaystoneType.parse(rs.getString("type"), WaystoneType.NORMAL);
        String family = rs.getString("family");
        String material = rs.getString("material");
        String world = rs.getString("world");
        int x = rs.getInt("x");
        int y = rs.getInt("y");
        int z = rs.getInt("z");
        UUID owner = UUID.fromString(rs.getString("owner_uuid"));
        String ownerName = rs.getString("owner_name");
        String name = rs.getString("name");
        long createdAt = rs.getLong("created_at");
        byte[] icon = rs.getBytes("icon");
        byte[] familyItem = rs.getBytes("family_item");
        return new Waystone(id, type, family == null ? "" : family, material,
                new Coord(world, x, y, z), owner, ownerName == null ? "" : ownerName, name, createdAt, icon, familyItem);
    }

    @Override
    public void close() throws SQLException {
        synchronized (lock) {
            if (!connection.isClosed()) {
                connection.close();
            }
        }
    }
}
