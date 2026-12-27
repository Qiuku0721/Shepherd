package ll.shepherd;

import cn.epicmc.foundry.api.block.BlockIdentity;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.joml.Matrix4f;

/** Views are disposable. Identity comes from the region-owned ore index. */
final class OreDisplays implements Listener {
    private static final NamespacedKey TAG = new NamespacedKey("ll", "ore_display");
    private final Shepherd plugin;
    private final Supplier<Catalog> catalog;
    // Progress maps are touched only on the display entity's owning region.
    private final ConcurrentHashMap<BlockIdentity, java.util.Map<UUID, Integer>> progress = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BlockIdentity, ItemDisplay> views = new ConcurrentHashMap<>();

    OreDisplays(Shepherd plugin, Supplier<Catalog> catalog) {
        this.plugin = plugin;
        visibility = new OreVisibility(plugin, this);
        this.catalog = catalog;
    }

    BlockIdentity identify(Block b) {
        if (b.getType() != Material.BROWN_MUSHROOM_BLOCK) return null;
        return plugin.ores().inspect(b).identity();
    }

    final OreVisibility visibility;
    private final java.util.Set<OreVisibility.Area> scanning = ConcurrentHashMap.newKeySet();

    void cracks(BlockIdentity id, UUID player, int value) {
        var display = views.get(id);
        if (display == null) return;
        if (!Bukkit.isOwnedByCurrentRegion(display)) {
            // A teleport can move the player away before the next validation.
            if (value == 0) display.getScheduler().run(plugin, task -> cracks(id, player, 0), null);
            return;
        }
        if (!display.isValid()) return;
        var stages = progress.computeIfAbsent(id, ignored -> new java.util.HashMap<>());
        if (value == 0) stages.remove(player);
        else stages.put(player, value);
        int stage = stages.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        if (stages.isEmpty()) progress.remove(id);
        var stack = display.getItemStack();
        stack.editMeta(meta -> {
            var data = meta.getCustomModelDataComponent();
            data.setFloats(java.util.List.of((float) stage));
            meta.setCustomModelDataComponent(data);
        });
        display.setItemStack(stack);
    }

    private void scan(Chunk chunk) {
        var world = chunk.getWorld();
        int x = chunk.getX(), z = chunk.getZ();
        var key = new OreVisibility.Area(world.getUID(), x, z);
        if (!scanning.add(key)) return;
        Bukkit.getRegionScheduler().run(plugin, world, x, z, task -> {
            scanning.remove(key);
            if (!world.isChunkLoaded(x, z)) return;
            for (var ore : plugin.ores().query(world.getChunkAt(x,z), null, world.getMinHeight(), world.getMaxHeight()-1).ores()) {
                visibility.enqueue(world, ore.identity());
            }
        });
    }

    @EventHandler public void load(ChunkLoadEvent event) { scan(event.getChunk()); }

    // Includes spawn chunks restored before this plugin enabled.
    @EventHandler public void sent(PlayerChunkLoadEvent event) { scan(event.getChunk()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        if (!event.canBuild()) return;
        var block = event.getBlockPlaced();
        var id = identify(block);
        if (id != null) visibility.enqueue(block.getWorld(), id);
    }

    boolean show(Block block, BlockIdentity id) {
        var model = catalog.get().items().get(id.definitionId()).spec.model();
        var old = views.get(id);
        if (old != null) {
            if (!Bukkit.isOwnedByCurrentRegion(old) || !old.isValid()
                    || !old.getLocation().toBlockLocation().equals(block.getLocation())) hide(id);
            else if (!model.equals(old.getItemStack().getItemMeta().getItemModel())) setModel(old, model);
            return false;
        }
        var center = block.getLocation().add(.5, .5, .5);
        var display = block.getWorld().spawn(center, ItemDisplay.class, view -> {
            view.setPersistent(false);
            view.setViewRange(OreVisibility.RADIUS / 64f);
            view.setInvulnerable(true);
            view.setGravity(false);
            view.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            view.setTransformationMatrix(new Matrix4f().scaling(1.001f));
            view.setBrightness(new Display.Brightness(13, 13));
            view.getPersistentDataContainer().set(TAG, PersistentDataType.STRING, id.instanceId().toString());
            setModel(view, model);
        });
        if (display.isValid()) views.put(id, display);
        return true;
    }

    void hide(BlockIdentity id) {
        var display = views.get(id);
        if (display == null) return;
        forget(id, display);
        if (Bukkit.isOwnedByCurrentRegion(display)) display.remove();
        else display.getScheduler().run(plugin, task -> display.remove(), null);
    }

    private void forget(BlockIdentity id, ItemDisplay display) {
        if (views.remove(id, display)) progress.remove(id);
    }

    private static void setModel(ItemDisplay display, NamespacedKey model) {
        var stack = new ItemStack(Material.BROWN_MUSHROOM_BLOCK);
        stack.editMeta(meta -> meta.setItemModel(model));
        display.setItemStack(stack);
    }

    private void remove(Block block) {
        var id = identify(block);
        if (id == null) return;
        var display = views.get(id);
        if (display == null) return;
        // Verify the final event result even if a later listener vetoes destruction.
        display.getScheduler().run(plugin, task -> {
            if (Bukkit.isOwnedByCurrentRegion(block) && !id.equals(identify(block))) {
                forget(id, display);
                display.remove();
            }
        }, null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void broken(BlockBreakEvent e) { remove(e.getBlock()); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void exploded(BlockExplodeEvent e) { e.blockList().forEach(this::remove); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void exploded(EntityExplodeEvent e) { e.blockList().forEach(this::remove); }
}
