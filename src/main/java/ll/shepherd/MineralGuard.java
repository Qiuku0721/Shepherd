package ll.shepherd;

import io.papermc.paper.event.player.PlayerPurchaseEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.block.Crafter;
import org.bukkit.inventory.MerchantInventory;
import java.util.Arrays;
import java.util.function.Supplier;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.ItemStack;

record MineralGuard(Supplier<Catalog> catalog) implements Listener {
    private static boolean protectedItem(ItemStack stack) {
        return Mineral.taggedId(stack) != null;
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
        if (Arrays.stream(event.getInventory().getMatrix()).anyMatch(MineralGuard::protectedItem))
            event.getInventory().setResult(null);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void craft(CraftItemEvent event) {
        if (Arrays.stream(event.getInventory().getMatrix()).anyMatch(MineralGuard::protectedItem))
            event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.HIGHEST, ignoreCancelled = true)
    public void automate(CrafterCraftEvent event) {
        if (event.getBlock().getState() instanceof Crafter crafter
                && Arrays.stream(crafter.getInventory().getContents()).anyMatch(MineralGuard::protectedItem))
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
