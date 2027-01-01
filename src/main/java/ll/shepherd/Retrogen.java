package ll.shepherd;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;

/** One bounded, explicit maintenance job. Only the global scheduler advances the cursor. */
final class Retrogen {
    private final Shepherd plugin;
    private final OreDisplays displays;
    private final CommandSender sender;
    private final World world;
    private final Catalog snapshot;
    private final boolean apply;
    private final int left, top, width;
    private int cursor, processed, decisions, blocks, unloaded, failed, waiting;
    private CompletableFuture<OreIndex.Result> pending;
    private AtomicBoolean claimed;

    private Retrogen(Shepherd plugin, OreDisplays displays, CommandSender sender, World world,
                     boolean apply, int x, int z, int radius) {
        this.plugin = plugin;
        this.displays = displays;
        this.sender = sender;
        this.world = world;
        this.snapshot = plugin.catalog();
        this.apply = apply;
        left = x - radius;
        top = z - radius;
        width = radius * 2 + 1;
    }

    static void start(Shepherd plugin, OreDisplays displays, CommandSender sender, String[] args) {
        if (args.length == 2 && (args[1].equals("status") || args[1].equals("cancel"))) {
            var job = plugin.sweep;
            if (job == null) sender.sendMessage("No world retrogen running");
            else if (args[1].equals("cancel")) {
                job.cancel();
                sender.sendMessage("Retrogen cancellation requested");
            } else sender.sendMessage(job.status());
            return;
        }
        if ((args.length == 3 || args.length == 5) && (args[1].equals("preview") || args[1].equals("apply"))) {
            NamespacedKey filter = null;
            if (args.length == 5) {
                if (!args[3].equals("--ore") || !args[4].matches("ll:[a-z0-9_-]+")) {
                    sender.sendMessage("Expected --ore ll:<registered ore block>");
                    return;
                }
                filter = NamespacedKey.fromString(args[4]);
                if (!plugin.catalog().rules().ores().containsKey(filter)) {
                    sender.sendMessage("Unknown ore block: " + filter);
                    return;
                }
            }
            WorldRetrogen.start(plugin, displays, sender, args[1].equals("apply"), args[2], filter);
            return;
        }
        if (args.length != 6 || !(args[1].equals("preview") || args[1].equals("apply"))
                || !args[3].matches("-?[0-9]{1,7}") || !args[4].matches("-?[0-9]{1,7}")
                || !args[5].matches("[0-8]")) {
            sender.sendMessage("/shepherd retrogen <preview|apply> <world|all> [--ore ll:<ore>] or /shepherd retrogen <status|cancel>");
            sender.sendMessage("/shepherd retrogen <preview|apply> <world> <chunkX> <chunkZ> <radius 0..8>");
            return;
        }
        int x = Integer.parseInt(args[3]), z = Integer.parseInt(args[4]), radius = Integer.parseInt(args[5]);
        var world = Bukkit.getWorld(args[2]);
        if (world == null || Math.max(Math.abs(x), Math.abs(z)) + radius >= 1875000) {
            sender.sendMessage("Invalid world or chunk range");
            return;
        }
        if (!plugin.busy.compareAndSet(false, true)) {
            sender.sendMessage("Shepherd busy");
            return;
        }
        try {
            var job = new Retrogen(plugin, displays, sender, world, args[1].equals("apply"), x, z, radius);
            if (!job.snapshot.rules().hasGeneration(job.snapshot,world.getName(),null)) {
                sender.sendMessage("No enabled ore generation rules for " + world.getName() + "; check ores.<id>.worlds");
                plugin.busy.set(false);
                return;
            }
            plugin.getLogger().info(sender.getName() + " requested " + String.join(" ", args));
            Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, job::tick, 1, 1);
        } catch (RuntimeException ex) {
            plugin.busy.set(false);
            throw ex;
        }
    }

    private void tick(ScheduledTask task) {
        try {
            if (pending != null) {
                // A retiring region can discard a queued task. Never abandon an active writer.
                if (!pending.isDone()) {
                    if (++waiting < 200 || !claimed.compareAndSet(false, true)) return;
                    pending.complete(null);
                }
                if (pending.isCompletedExceptionally()) failed++;
                else {
                    var result = pending.join();
                    if (result == null) unloaded++;
                    else {
                        if (result.decisions() > 0) processed++;
                        decisions += result.decisions();
                        blocks += result.blocks();
                    }
                }
                pending = null;
            }
            if (cursor == width * width || Bukkit.getWorld(world.getUID()) != world) {
                finish(task);
                return;
            }
            int x = left + cursor % width, z = top + cursor / width;
            cursor++;
            if (!world.isChunkLoaded(x, z)) {
                unloaded++;
                return;
            }
            waiting = 0;
            var result = pending = new CompletableFuture<>();
            var gate = claimed = new AtomicBoolean();
            Bukkit.getRegionScheduler().execute(plugin, world, x, z, () -> {
                if (!gate.compareAndSet(false, true)) return;
                try {
                    if (!world.isChunkLoaded(x, z)) {
                        result.complete(null);
                        return;
                    }
                    var chunk = world.getChunkAt(x, z);
                    var delta = plugin.ores().retrogen(chunk, snapshot, apply, null);
                    if (apply && delta.blocks() > 0) displays.scan(chunk);
                    result.complete(delta);
                } catch (RuntimeException ex) {
                    result.completeExceptionally(ex);
                    plugin.getLogger().log(Level.WARNING, "Retrogen failed at " + x + "," + z, ex);
                }
            });
        } catch (RuntimeException ex) {
            failed++;
            plugin.getLogger().log(Level.WARNING, "Retrogen stopped", ex);
            finish(task);
        }
    }

    private void finish(ScheduledTask task) {
        task.cancel();
        plugin.busy.set(false);
        plugin.reply(sender, "Retrogen " + (apply ? "apply" : "preview") + " world=" + world.getName()
                + " chunks=" + processed + " decisions=" + decisions + " blocks=" + blocks
                + " unloaded=" + unloaded + " failed=" + failed + " remaining=" + (width * width - cursor));
    }
}
