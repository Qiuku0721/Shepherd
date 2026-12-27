package ll.shepherd;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;

/** Player-owned work only. Never load a chunk to refresh a stored item. */
final class ItemRefresh implements Listener {
    private final Shepherd plugin;
    private final Supplier<Catalog> catalog;
    private final ConcurrentHashMap<UUID, Scan> scans = new ConcurrentHashMap<>();

    ItemRefresh(Shepherd plugin, Supplier<Catalog> catalog) {
        this.plugin = plugin;
        this.catalog = catalog;
    }

    private static boolean owned(Inventory inventory) {
        var holder = inventory.getHolder(false);
        if (holder instanceof Container block) return Bukkit.isOwnedByCurrentRegion(block.getLocation());
        if (holder instanceof DoubleChest chest) {
            return chest.getLeftSide(false) instanceof Container left
                    && chest.getRightSide(false) instanceof Container right
                    && Bukkit.isOwnedByCurrentRegion(left.getLocation())
                    && Bukkit.isOwnedByCurrentRegion(right.getLocation());
        }
        return false;
    }

    private final class Scan {
        Catalog version;
        boolean dirty = true;
        int cursor;
        Inventory container;
        final Set<String> warned = new HashSet<>();

        private void warn(Player player, String reason) {
            if (warned.add(reason)) plugin.getLogger().warning("Preserving " + reason
                    + " for " + player.getUniqueId() + " without changing item data");
        }

        void tick(Player player) {
            var current = catalog.get();
            if (current == Catalog.EMPTY) return;
            if (version != current) {
                version = current;
                warned.clear();
                dirty = true;
                cursor = 0;
            }
            if (!dirty && cursor == 0) return;
            var inv = player.getInventory();
            var top = player.getOpenInventory().getTopInventory();
            if (cursor == 0) {
                dirty = false;
                container = owned(top) ? top : null;
            }
            if (container != null && (container != top || !owned(container))) container = null;
            int end = inv.getSize() + (container == null ? 0 : container.getSize());
            for (int left = current.rules().refreshSlots(); left > 0 && cursor < end; left--, cursor++) {
                var target = cursor < inv.getSize() ? inv : container;
                int slot = cursor < inv.getSize() ? cursor : cursor - inv.getSize();
                var stack = target.getItem(slot);
                var item = Mineral.resolve(current, stack);
                if (item == null) {
                    if (Mineral.taggedId(stack) != null) warn(player, "unknown mineral identity, carrier or schema");
                    continue;
                }
                if (stack.getAmount() > item.spec.stack()) {
                    warn(player, "oversized " + item.getId());
                    continue;
                }
                var updated = item.refreshed(stack);
                if (updated != stack) target.setItem(slot, updated);
            }
            if (cursor >= end) {
                cursor = 0;
                container = null;
            }
        }
    }

    @EventHandler public void join(PlayerJoinEvent e) {
        var player = e.getPlayer();
        var uuid = player.getUniqueId();
        var scan = new Scan();
        scans.put(uuid, scan);
        player.getScheduler().runAtFixedRate(plugin, task -> scan.tick(player),
                () -> scans.remove(uuid, scan), 1, 1);
    }

    private void mark(UUID id) {
        var scan = scans.get(id);
        if (scan != null) scan.dirty = true;
    }

    @EventHandler public void quit(PlayerQuitEvent e) { scans.remove(e.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void open(InventoryOpenEvent e) { mark(e.getPlayer().getUniqueId()); }
    @EventHandler public void close(InventoryCloseEvent e) { mark(e.getPlayer().getUniqueId()); }
    @EventHandler public void changed(PlayerInventorySlotChangeEvent e) {
        if (Mineral.taggedId(e.getNewItemStack()) != null) mark(e.getPlayer().getUniqueId());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void click(InventoryClickEvent e) { mark(e.getWhoClicked().getUniqueId()); }
}
