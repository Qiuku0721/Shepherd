package ll.shepherd;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.command.CommandSender;

/** Async inventory -> global bounded dispatcher -> chunk-owning Folia regions. */
final class WorldRetrogen {
    private record Target(World world, UUID uid, Path path, World.Environment environment) {}
    private record Batch(Target target, RegionIndex index) {}
    private final Shepherd plugin;
    private final OreDisplays displays;
    private final CommandSender sender;
    private final Catalog snapshot;
    private final boolean apply;
    private final String scope;
    private final NamespacedKey filter;
    private final CompletableFuture<Deque<Batch>> inventory = new CompletableFuture<>();
    private final List<Request> active = new ArrayList<>();
    private volatile boolean cancelled;
    private volatile String status = "Retrogen indexing";
    private Deque<Batch> batches;
    private Target current;
    private Iterator<RegionIndex.Pos> positions = Collections.emptyIterator();
    private int window = 8, ticks;
    private boolean aborted;
    private long total, checked, missing, failed, chunks, decisions, blocks, previous;

    private WorldRetrogen(Shepherd plugin, OreDisplays displays, CommandSender sender, boolean apply, String scope, NamespacedKey filter) {
        this.plugin = plugin;
        this.displays = displays;
        this.sender = sender;
        this.apply = apply;
        this.scope = scope;
        this.filter = filter;
        snapshot = plugin.catalog();
    }

    static void start(Shepherd plugin, OreDisplays displays, CommandSender sender, boolean apply, String scope, NamespacedKey filter) {
        if (!plugin.busy.compareAndSet(false, true)) {
            sender.sendMessage("Shepherd busy");
            return;
        }
        var job = new WorldRetrogen(plugin, displays, sender, apply, scope, filter);
        plugin.sweep = job;
        try {
            plugin.getLogger().info(sender.getName() + " requested world retrogen " + (apply ? "apply " : "preview ") + scope);
            Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, job::tick, 1, 1);
        } catch (RuntimeException ex) {
            plugin.sweep = null;
            plugin.busy.set(false);
            throw ex;
        }
        sender.sendMessage("Retrogen indexing " + scope + " - /shepherd retrogen status | cancel");
    }

    void cancel() { cancelled = true; }
    String status() { return status; }

    private void discover() {
        var targets = new ArrayList<Target>();
        for (var world : Bukkit.getWorlds()) {
            if (!scope.equals("all") && !scope.equals(world.getName())) continue;
            if (snapshot.rules().hasGeneration(snapshot,world.getName(),filter)) targets.add(new Target(world, world.getUID(), world.getWorldPath(), world.getEnvironment()));
        }
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            try {
                var result = new ArrayDeque<Batch>();
                for (var target : targets) {
                    if (cancelled) return;
                    var index = new RegionIndex();
                    plugin.ores().includeLoaded(target.uid, index);
                    var path = target.path.resolve("region");
                    if (!Files.isDirectory(path)) {
                        if (target.environment == World.Environment.NETHER) path = target.path.resolve("DIM-1/region");
                        if (target.environment == World.Environment.THE_END) path = target.path.resolve("DIM1/region");
                    }
                    index.read(path, () -> cancelled);
                    result.add(new Batch(target, index));
                }
                inventory.complete(result);
            } catch (IOException | RuntimeException ex) {
                inventory.completeExceptionally(ex);
            }
        });
    }

    private void tick(ScheduledTask task) {
        try {
            ticks++;
            if (!cancelled && ticks == 1) discover();
            if (!cancelled && batches == null) {
                if (!inventory.isDone()) return;
                batches = inventory.join();
                if (batches.isEmpty()) {
                    finish(task, "No enabled ore generation rules for loaded world(s): " + scope + (filter == null ? "" : " ore=" + filter));
                    return;
                }
                for (var batch : batches) total += batch.index.size();
            }
            collect();
            if (!cancelled) dispatch();
            status = "Progress: " + summary();
            if (active.isEmpty() && (cancelled || (batches.isEmpty() && !positions.hasNext()))) {
                finish(task, summary());
            } else if (ticks % 600 == 0 && !cancelled) plugin.reply(sender, status);
        } catch (RuntimeException ex) {
            aborted = true;
            cancel();
            plugin.getLogger().log(Level.SEVERE, "Retrogen aborted", ex);
            if (active.isEmpty()) finish(task, summary());
        }
    }

    private void dispatch() {
        long now = System.nanoTime();
        // Additive increase, multiplicative decrease on slow global ticks or a backed-up load queue.
        if (previous != 0 && (now - previous > 80_000_000L || (!active.isEmpty() && ticks - active.getFirst().start > 20)))
            window = Math.max(2, window / 2);
        else if (ticks % 20 == 0) window = Math.min(32, window + 1);
        previous = now;
        if (!positions.hasNext()) {
            if (!active.isEmpty() || batches.isEmpty()) return;
            var batch = batches.removeFirst();
            current = batch.target;
            positions = batch.index.positions();
        }
        if (Bukkit.getWorld(current.uid) != current.world) throw new IllegalStateException("World unloaded: " + current.uid);
        int budget = Math.min(16, window - active.size());
        while (!cancelled && budget-- > 0 && positions.hasNext()) {
            var request = new Request(current.world, positions.next());
            active.add(request);
            request.load();
        }
    }

    private void collect() {
        for (var it = active.iterator(); it.hasNext();) {
            var request = it.next();
            if (!request.result.isDone()) {
                if ((cancelled || ticks - request.start > 1200) && request.claim.compareAndSet(false, true)) {
                    if (!cancelled) {
                        failed++;
                        plugin.getLogger().warning("Retrogen timed out: " + request.pos);
                        cancel();
                    }
                    it.remove();
                }
                continue;
            }
            it.remove();
            try {
                var delta = request.result.join();
                if (delta == null) missing++;
                else {
                    checked++;
                    if (delta.decisions() > 0) chunks++;
                    decisions += delta.decisions();
                    blocks += delta.blocks();
                }
            } catch (CancellationException ex) {
                if (!cancelled) failed++;
            } catch (CompletionException ex) {
                if (++failed <= 10) plugin.getLogger().log(Level.WARNING, "Retrogen failed: " + request.pos, ex.getCause());
            }
        }
    }

    private String summary() {
        return "Retrogen " + (apply ? "apply" : "preview") + " scope=" + scope + (filter == null ? "" : " ore=" + filter) + " candidates=" + total
                + " checked=" + checked + " missing=" + missing + " chunks=" + chunks + " decisions=" + decisions
                + " blocks=" + blocks + " failed=" + failed + " remaining=" + (total - checked - missing - failed)
                + " active=" + active.size() + " window=" + window + (aborted ? " aborted" : cancelled ? " cancelled" : "");
    }

    private void finish(ScheduledTask task, String message) {
        task.cancel();
        plugin.sweep = null;
        plugin.busy.set(false);
        if (sender instanceof org.bukkit.entity.Player) plugin.getLogger().info(message);
        plugin.reply(sender, message);
    }

    private final class Request {
        final World world;
        final RegionIndex.Pos pos;
        final int start = ticks;
        final AtomicBoolean claim = new AtomicBoolean();
        final CompletableFuture<OreIndex.Result> result = new CompletableFuture<>();

        Request(World world, RegionIndex.Pos pos) { this.world = world; this.pos = pos; }

        void load() {
            try {
                world.getChunkAtAsync(pos.x(), pos.z(), false, false).whenComplete((chunk, error) -> {
                    try {
                        if (error != null) result.completeExceptionally(error);
                        else if (chunk == null) result.complete(null); // protochunk or stale header
                        else if (Bukkit.isOwnedByCurrentRegion(world, pos.x(), pos.z())) process(chunk);
                        else if (!cancelled) Bukkit.getRegionScheduler().execute(plugin, world, pos.x(), pos.z(), () -> process(chunk));
                    } catch (RuntimeException ex) { result.completeExceptionally(ex); }
                });
            } catch (RuntimeException ex) { result.completeExceptionally(ex); }
        }

        void process(Chunk chunk) {
            if (!claim.compareAndSet(false, true)) return;
            try {
                if (cancelled || !plugin.isEnabled()) { result.cancel(false); return; }
                var delta = plugin.ores().retrogen(chunk, snapshot, apply, filter);
                if (apply && delta.blocks() > 0) displays.scan(chunk);
                result.complete(delta);
            } catch (RuntimeException ex) { result.completeExceptionally(ex); }
        }
    }
}
