package top.fmutren.waystone.gui;

import org.bukkit.inventory.Inventory;
import top.fmutren.waystone.data.Waystone;

import java.util.List;

final class AnvilSession {

    final MenuContext context;
    final String previousQuery;
    final int previousPage;
    final List<Waystone> allItems;
    final AnvilMode mode;
    final long targetWaystoneId;
    String lastRenameText = "";
    boolean completed = false;
    Inventory topInventory;

    AnvilSession(MenuContext context, String previousQuery, int previousPage, List<Waystone> allItems,
                 AnvilMode mode, long targetWaystoneId) {
        this.context = context;
        this.previousQuery = previousQuery;
        this.previousPage = previousPage;
        this.allItems = allItems;
        this.mode = mode;
        this.targetWaystoneId = targetWaystoneId;
    }
}
