package ll.shepherd;

import cn.epicmc.foundry.api.block.BlockIdentity;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

/** Bounded regional work for disposable ore models. No terrain loads or cross-region player reads. */
final class OreVisibility implements Listener {
    static final int RADIUS = 32;
    private static final int CHECKS = 32, CREATES = 8;
    private static final BlockFace[] SIDES = {BlockFace.UP, BlockFace.DOWN, BlockFace.EAST,
            BlockFace.WEST, BlockFace.NORTH, BlockFace.SOUTH};
    record Area(UUID world, int x, int z) {}
    private record Eye(UUID world, double x, double y, double z) {
        boolean near(BlockIdentity ore) {
            double dx = ore.x() + .5 - x, dy = ore.y() + .5 - y, dz = ore.z() + .5 - z;
            return world.equals(ore.world()) && dx*dx + dy*dy + dz*dz <= RADIUS * RADIUS;
        }
    }

    private final Shepherd plugin;
    private final OreDisplays displays;
    private final ConcurrentHashMap<UUID, Eye> eyes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Area, Batch> batches = new ConcurrentHashMap<>();

    OreVisibility(Shepherd plugin, OreDisplays displays) {
        this.plugin = plugin;
        this.displays = displays;
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        var player = event.getPlayer();
        var key = player.getUniqueId();
        player.getScheduler().runAtFixedRate(plugin, task -> {
            var at = player.getEyeLocation();
            eyes.put(key, new Eye(at.getWorld().getUID(), at.getX(), at.getY(), at.getZ()));
        }, null, 1, 4);
    }

    @EventHandler public void quit(PlayerQuitEvent event) { eyes.remove(event.getPlayer().getUniqueId()); }

    private boolean visible(Block block, BlockIdentity id) {
        boolean near = false;
        for (var eye : eyes.values()) {
            if (eye.near(id)) { near = true; break; }
        }
        if (!near) return false;
        var world = block.getWorld();
        for (var face : SIDES) {
            int x = id.x() + face.getModX(), y = id.y() + face.getModY(), z = id.z() + face.getModZ();
            if (y < world.getMinHeight() || y >= world.getMaxHeight()) return true;
            if ((x >> 4) != (id.x() >> 4) || (z >> 4) != (id.z() >> 4)) {
                if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4)
                        || !world.isChunkLoaded(x >> 4, z >> 4)) continue;
            }
            if (!world.getBlockAt(x, y, z).getBlockData().isOccluding()) return true;
        }
        return false;
    }

    // Only the owning region mutates the queue. A pass visits each ID at most once.
    private final class Batch {
        final ArrayDeque<BlockIdentity> queue = new ArrayDeque<>();
        final HashSet<BlockIdentity> known = new HashSet<>();
        int pause;
        void add(BlockIdentity id) {
            if (known.add(id)) {
                queue.addLast(id);
                pause = 0;
            }
        }
        void run(World world) {
            if (pause > 0) { pause--; return; }
            int created = 0, count = queue.size();
            for (int i = 0; i < Math.min(count, CHECKS) && created < CREATES; i++) {
                var id = queue.removeFirst();
                var block = world.getBlockAt(id.x(), id.y(), id.z());
                if (!id.equals(displays.identify(block))) {
                    displays.hide(id);
                    known.remove(id);
                    continue;
                }
                queue.addLast(id);
                if (!visible(block, id)) displays.hide(id);
                else if (displays.show(block, id)) created++;
            }
            if (count <= CHECKS && created < CREATES) pause = 4;
        }
    }

    void enqueue(World world, BlockIdentity id) {
        var key = new Area(id.world(), id.x() >> 4, id.z() >> 4);
        var batch = batches.computeIfAbsent(key, ignored -> {
            var work = new Batch();
            Bukkit.getRegionScheduler().runAtFixedRate(plugin, world, key.x(), key.z(), task -> {
                if (batches.get(key) != work || !world.isChunkLoaded(key.x(), key.z())) {
                    task.cancel();
                    retire(key, work);
                    return;
                }
                work.run(world);
                if (work.queue.isEmpty()) { task.cancel(); batches.remove(key, work); }
            }, 1, 1);
            return work;
        });
        batch.add(id);
    }

    private void retire(Area key, Batch work) {
        if (batches.remove(key, work)) work.known.forEach(displays::hide);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void unload(ChunkUnloadEvent event) {
        var key = new Area(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
        var batch = batches.get(key);
        if (batch != null) retire(key, batch);
    }
}
