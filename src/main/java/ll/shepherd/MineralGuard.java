package ll.shepherd;

import io.papermc.paper.event.player.PlayerPurchaseEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.block.Crafter;
import org.bukkit.inventory.MerchantInventory;
import java.util.function.Supplier;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.Keyed;
import org.bukkit.inventory.Recipe;

record MineralGuard(Supplier<Catalog> catalog) implements Listener {
    private static boolean protectedItem(ItemStack stack) {
        return Mineral.taggedId(stack) != null;
    }

    private boolean blocked(Recipe recipe, ItemStack[] inputs) {
        var current = catalog.get();
        for (var stack : inputs) {
            if (!protectedItem(stack)) continue;
            var item = Mineral.resolve(current, stack);
            if (!(recipe instanceof Keyed keyed) || item == null || !item.permits(keyed.getKey(), stack))
                return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        var stack = event.getItemInHand();
        if (!protectedItem(stack)) return;
        var item = Mineral.resolve(catalog.get(),stack);
        if (item == null || !item.spec.enabled() || !item.isBlockItem())
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST)
    public void prepare(PrepareItemCraftEvent event) {
        if (blocked(event.getRecipe(), event.getInventory().getMatrix()))
            event.getInventory().setResult(null);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void craft(CraftItemEvent event) {
        if (blocked(event.getRecipe(), event.getInventory().getMatrix()))
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void automate(CrafterCraftEvent event) {
        if (event.getBlock().getState() instanceof Crafter crafter
                && blocked(event.getRecipe(), crafter.getInventory().getContents()))
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void result(InventoryClickEvent event) {
        if (event.getRawSlot() == 2 && event.getView().getTopInventory() instanceof MerchantInventory inventory
                && (protectedItem(inventory.getItem(0)) || protectedItem(inventory.getItem(1))))
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void trade(PlayerPurchaseEvent event) {
        if (event.getPlayer().getOpenInventory().getTopInventory() instanceof MerchantInventory inventory
                && (protectedItem(inventory.getItem(0)) || protectedItem(inventory.getItem(1))))
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void burn(FurnaceBurnEvent event) {
        if (protectedItem(event.getFuel())) event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void smelt(FurnaceSmeltEvent event) {
        if (protectedItem(event.getSource())) event.setCancelled(true);
    }
}
