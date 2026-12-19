package top.fmutren.waystone.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import top.fmutren.waystone.data.Waystone;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class WaystoneMenuHolder implements InventoryHolder {

    final MenuContext context;
    final long requestId;
    final List<Waystone> allItems;
    final String query;
    int page;
    List<Waystone> filtered = List.of();
    int totalPages = 1;
    final Map<Integer, Waystone> pageSlots = new HashMap<>();
    private Inventory inventory;

    WaystoneMenuHolder(MenuContext context, long requestId, List<Waystone> allItems, String query, int page) {
        this.context = context;
        this.requestId = requestId;
        this.allItems = allItems;
        this.query = query;
        this.page = page;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }
}
