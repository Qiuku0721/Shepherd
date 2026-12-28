package ll.shepherd;

import java.util.*;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/** Each view belongs to one player. Only that player's entity thread touches its inventory. */
final class MineralMenu implements Listener {
    private static final int SIZE = 45, PREV = 45, RESET = 47, INFO = 49, CLOSE = 51, NEXT = 53;
    private final Shepherd plugin;
    private final Supplier<Catalog> catalog;

    MineralMenu(Shepherd plugin, Supplier<Catalog> catalog) {
        this.plugin = plugin;
        this.catalog = catalog;
    }

    void open(Player player, String query) {
        player.getScheduler().run(plugin, task -> {
            var snapshot = catalog.get();
            if (!player.isOnline() || !player.hasPermission("shepherd.menu")) return;
            if (snapshot == Catalog.EMPTY) {
                player.sendMessage(text("矿物配置更新中，请稍后重试。", YELLOW));
                return;
            }
            showResults(player, snapshot, query.strip().toLowerCase(Locale.ROOT));
        }, null);
    }

    private void showResults(Player player, Catalog snapshot, String key) {
        var items = snapshot.items().values().stream().filter(m -> m.spec.enabled())
                .filter(m -> key.isEmpty() || m.getId().toString().contains(key)
                        || PlainTextComponentSerializer.plainText().serialize(m.title()).toLowerCase(Locale.ROOT).contains(key))
                .sorted(Comparator.comparing((Mineral m) -> !m.isBlockItem()).thenComparing(m -> m.getId().toString()))
                .toList();
        new Page(player, snapshot, items, key, 0).show(player);
    }

    private static ItemStack button(Material type, String name, Component... lore) {
        var stack = new ItemStack(type);
        stack.editMeta(meta -> {
            meta.itemName(text(name, GOLD));
            meta.lore(List.of(lore));
        });
        return stack;
    }

    private static final class Page implements InventoryHolder {
        final UUID owner;
        final Catalog snapshot;
        final List<Mineral> items;
        final String query;
        final int page, pages;
        final Inventory inventory;

        Page(Player player, Catalog snapshot, List<Mineral> items, String query, int page) {
            owner = player.getUniqueId();
            this.snapshot = snapshot;
            this.items = items;
            this.query = query;
            this.page = page;
            pages = Math.max(1, Math.ceilDiv(items.size(), SIZE));
            inventory = Bukkit.createInventory(this, 54, text("矿物背包  ·  " + (page + 1) + " / " + pages, DARK_GRAY));
        }

        @Override public Inventory getInventory() { return inventory; }

        int amount(Mineral item) { return Math.min(item.spec.stack(), snapshot.rules().giveMax()); }

        void show(Player player) {
            int start = page * SIZE;
            for (int i = 0; i < SIZE && start + i < items.size(); i++) {
                var item = items.get(start + i);
                // Preview only: never copy a menu icon into the player's storage.
                var icon = new ItemStack(item.spec.carrier());
                icon.editMeta(meta -> {
                    meta.itemName(item.title());
                    meta.setItemModel(item.spec.model());
                    var lore = new ArrayList<Component>(item.description());
                    lore.add(text(item.getId().toString(), DARK_GRAY));
                    lore.add(text("左键 ×1   右键 ×" + amount(item), AQUA));
                    meta.lore(lore);
                });
                inventory.setItem(i, icon);
            }
            if (items.isEmpty()) inventory.setItem(22, button(Material.BARRIER, "没有匹配的矿物"));
            for (int i = SIZE; i < 54; i++) inventory.setItem(i, button(Material.GRAY_STAINED_GLASS_PANE, " "));
            if (page > 0) inventory.setItem(PREV, button(Material.ARROW, "← 上一页"));
            if (page + 1 < pages) inventory.setItem(NEXT, button(Material.ARROW, "下一页 →"));
            if (!query.isEmpty()) inventory.setItem(RESET, button(Material.CHEST, "显示全部矿物"));
            inventory.setItem(INFO, button(Material.BOOK, "矿物背包 · " + items.size() + " 项",
                    text(query.isEmpty() ? "全部矿物" : "搜索：" + query, WHITE),
                    text("左键取一个，右键取一组", AQUA), text("搜索：/shepherd menu 名称或 ID", GRAY)));
            inventory.setItem(CLOSE, button(Material.BARRIER, "关闭"));
            player.openInventory(inventory);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Page) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof Page view)) return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        var click = event.getClick();
        if (!(event.getWhoClicked() instanceof Player player) || !view.owner.equals(player.getUniqueId())
                || slot < 0 || slot >= 54 || (click != ClickType.LEFT && click != ClickType.RIGHT)) return;
        // Leave the click transaction before replacing the window or writing player storage.
        player.getScheduler().run(plugin, task -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder(false) != view) return;
            if (!player.hasPermission("shepherd.menu") || catalog.get() != view.snapshot) {
                player.closeInventory();
                player.sendMessage(text("权限或矿物配置已变更，请重新打开背包。", YELLOW));
                return;
            }
            if (slot == CLOSE) player.closeInventory();
            else if (slot == RESET && !view.query.isEmpty()) showResults(player, view.snapshot, "");
            else if ((slot == PREV && view.page > 0) || (slot == NEXT && view.page + 1 < view.pages)) {
                new Page(player, view.snapshot, view.items, view.query, view.page + (slot == NEXT ? 1 : -1)).show(player);
            } else if (slot < SIZE && view.page * SIZE + slot < view.items.size()) {
                var item = view.items.get(view.page * SIZE + slot);
                int count = click == ClickType.LEFT ? 1 : view.amount(item);
                player.sendActionBar(Shepherd.deliver(player, item, count)
                        ? text("已领取 ", GREEN).append(item.title()).append(text(" ×" + count))
                        : text("背包空间不足，未领取。", RED));
            }
        }, null);
    }
}
