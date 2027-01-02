package ll.shepherd;

import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import cn.epicmc.foundry.api.registry.Registry;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.World;
import org.bukkit.event.*;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import java.util.logging.Level;
import org.bukkit.NamespacedKey;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class Shepherd extends JavaPlugin implements Listener {
    private static final String SUPPORTED_FOUNDRY = "0.0.1.4-SNAPSHOT";
    private PackStore packStore;
    private PackDelivery delivery;
    final AtomicBoolean busy = new AtomicBoolean();
    private final AtomicLong jobs = new AtomicLong();
    private final Map<String, Rules.Range> bounds = new ConcurrentHashMap<>();
    private volatile Catalog live = Catalog.EMPTY;
    private volatile boolean switching;
    private volatile boolean stopped = true;
    private final MineralMenu menu = new MineralMenu(this, this::activeCatalog);
    private Catalog activeCatalog() { return stopped || switching ? Catalog.EMPTY : live; }
    private OreIndex index;
    private OreDisplays displays;
    volatile WorldRetrogen sweep;
    Catalog catalog() { return live; }
    public OreIndex ores() { return index; }
    private Path source, confirmed, pending;
    private MineralContent content;

    @Override
    public void onEnable() {
        try {
            verifyFoundry();
            content = MineralContent.load(getServer().getPluginManager().getPlugin("CraftEngine"));
            getLogger().info("CraftEngine mineral samples: " + content.samples().size());
            // Resolve the identity API before publishing any definitions on older SNAPSHOTs.
            index = new OreIndex(this, () -> stopped ? Catalog.EMPTY : live, FoundryAPI::getLoadedBlocks);
            displays = new OreDisplays(this, () -> live);
            var mining = new OreMining(this, displays, this::activeCatalog);

            saveDefaultConfig();
            var dir = getDataFolder().toPath();
            try (var files = new BufferedReader(new InputStreamReader(
                    Objects.requireNonNull(getResource("pack-defaults.txt")), StandardCharsets.UTF_8))) {
                for (String file : files.lines().toList()) {
                    String resource = "pack/" + file;
                    if (Files.notExists(dir.resolve(resource))) saveResource(resource, false);
                }
            }
            source = dir.resolve("config.yml");
            confirmed = dir.resolve("confirmed.yml");
            pending = dir.resolve("pending.yml");
            getServer().getWorlds().forEach(this::remember);
            if (Files.exists(pending)) {
                if (!Files.isRegularFile(confirmed)) throw new IOException("Unconfirmed pending.yml without confirmed.yml");
                // Recover only the last committed snapshot. Preserve the candidate for diagnosis.
                Files.move(pending, dir.resolve("interrupted-" + UUID.randomUUID() + ".yml"));
                getLogger().warning("Recovered confirmed.yml after interrupted reload");
            }
            stopped = false;
            if (Files.exists(confirmed)) {
                var restored = Catalog.parse(read(confirmed), Catalog.EMPTY, content);
                restored.rules().validate(bounds);
                publish(restored, Catalog.EMPTY, null);
                live = restored;
            } else {
                if (Files.readString(source).replace("\r\n", "\n").strip().equals("schema: 2\nnamespace: ll")) {
                    Files.copy(source, dir.resolve("config-p01.yml"));
                    saveResource("config.yml", true);
                    getLogger().info("Archived P01 defaults as config-p01.yml");
                }
                commit(prepare());
            }
            packStore = new PackStore(this);
            delivery = new PackDelivery(this, packStore);
            getServer().getPluginManager().registerEvents(delivery, this);
            getServer().getPluginManager().registerEvents(menu, this);
            getServer().getPluginManager().registerEvents(this, this);
            getServer().getPluginManager().registerEvents(new ItemRefresh(this, this::activeCatalog), this);
            getServer().getPluginManager().registerEvents(new MineralGuard(this::activeCatalog), this);
            getServer().getPluginManager().registerEvents(index, this);
            getServer().getPluginManager().registerEvents(displays, this);
            getServer().getPluginManager().registerEvents(displays.visibility, this);
            getServer().getPluginManager().registerEvents(mining, this);
            getLogger().info("Shepherd ready for namespace ll " + live.changes(Catalog.EMPTY));
        } catch (IOException | RuntimeException | LinkageError error) {
            getLogger().log(Level.SEVERE, "Shepherd startup rejected", error);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    private static <T> void checkOwner(Registry<T> registry, Map<NamespacedKey, ? extends T> ours) {
        for (var key : registry.keys()) {
            if (key.getNamespace().equals("ll") && registry.get(key).orElseThrow() != ours.get(key))
                throw new IllegalStateException("Namespace conflict " + key);
        }
        for (var key : ours.keySet()) {
            if (!registry.contains(key)) throw new IllegalStateException("Lost registration " + key);
        }
    }

    private void remember(World world) {
        index.bind(world);
        bounds.put(world.getName(), new Rules.Range(world.getMinHeight(), world.getMaxHeight() - 1));
    }

    @EventHandler public void worldLoad(WorldLoadEvent event) { remember(event.getWorld()); }
    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void worldUnload(WorldUnloadEvent event) {
        index.unbind(event.getWorld());
        bounds.remove(event.getWorld().getName());
    }

    private static String read(Path file) throws IOException {
        if (Files.size(file) > 512 * 1024) throw new IOException(file.getFileName() + " exceeds 512 KiB");
        return Files.readString(file);
    }

    private record Revision(long items, long blocks) {
        static Revision current() {
            var manager = FoundryAPI.getRegistryManager();
            return new Revision(manager.getRegistry(FoundryRegistries.ITEMS).revision(),
                    manager.getRegistry(FoundryRegistries.BLOCKS).revision());
        }
    }

    private record Candidate(Catalog before, Catalog next, Revision revision, String source, String saved, String diff) {}

    private void verifyOwner(Catalog previous) {
        var manager = FoundryAPI.getRegistryManager();
        checkOwner(manager.getRegistry(FoundryRegistries.ITEMS), previous.items());
        checkOwner(manager.getRegistry(FoundryRegistries.BLOCKS), previous.blocks());
    }

    private void publish(Catalog next, Catalog previous, Revision revision) {
        FoundryAPI.getRegistryManager().reload("ll", edit -> {
            verifyOwner(previous);
            if (revision != null && !revision.equals(Revision.current()))
                throw new ConcurrentModificationException("Registry changed during validation");
            edit.set(FoundryRegistries.ITEMS, next.items());
            edit.set(FoundryRegistries.BLOCKS, next.blocks());
        });
    }

    private Candidate prepare() throws IOException {
        var before = live;
        var revision = Revision.current();
        var text = read(source);
        var next = Catalog.parse(text, before, content);
        next.rules().validate(bounds);
        new PackAssets(source.resolveSibling("pack")).validate(next);
        verifyOwner(before);
        String saved = next.snapshot();
        if (saved.getBytes(StandardCharsets.UTF_8).length > 512 * 1024)
            throw new IOException("Snapshot exceeds 512 KiB");
        var restored = Catalog.parse(saved, Catalog.EMPTY, content);
        if (!next.rules().equals(restored.rules()) || !restored.items().keySet().equals(next.items().keySet())
                || next.items().entrySet().stream().anyMatch(e -> !e.getValue().spec.equals(restored.items().get(e.getKey()).spec))) {
            throw new IOException("Snapshot did not round-trip");
        }
        return new Candidate(before, next, revision, text, saved, next.changes(before));
    }

    private synchronized String commit(Candidate candidate) throws IOException {
        if (stopped || live != candidate.before()) throw new IllegalStateException("Stale reload");
        var next = candidate.next();
        // Only clean up a staging file that we successfully created.
        Files.createFile(pending);
        try {
            Files.writeString(pending, candidate.saved(), StandardOpenOption.TRUNCATE_EXISTING);
            var revision = candidate.revision();
            for (int attempt = 0; ; attempt++) {
                if (!candidate.source().equals(read(source))) throw new IOException("config.yml changed, retry");
                if (!candidate.saved().equals(read(pending))) throw new IOException("pending.yml changed, retry");
                next.rules().validate(bounds);
                switching = true;
                try {
                    publish(next, candidate.before(), revision);
                    break;
                } catch (ConcurrentModificationException conflict) {
                    if (attempt >= next.rules().retries()) throw conflict;
                    getLogger().info("Retrying registry conflict");
                    revision = Revision.current();
                }
            }
            try {
                Files.move(pending, confirmed, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException failure) {
                try {
                    publish(candidate.before(), next, null);
                } catch (RuntimeException rollback) {
                    stopped = true;
                    failure.addSuppressed(rollback);
                    getLogger().log(Level.SEVERE,"Rollback failed, writes suspended",failure);
                }
                throw failure;
            }
            live = next;
            return "Published " + candidate.diff();
        } finally {
            switching = false;
            if (!stopped) Files.deleteIfExists(pending);
        }
    }

    private void complete(CommandSender sender, long job, String message) {
        busy.set(false);
        reply(sender, "[Shepherd #" + job + "] " + message);
    }

    private void reload(CommandSender sender, boolean preview) {
        long job = jobs.incrementAndGet();
        getServer().getAsyncScheduler().runNow(this, task -> {
            try {
                var candidate = prepare();
                if (stopped) return;
                if (preview) {
                    complete(sender, job, "Preview " + candidate.diff());
                    return;
                }
                // Give editors doing multi-write saves a quiet window, then compare the exact bytes.
                getLogger().info("Validated candidate #" + job);
                getServer().getAsyncScheduler().runDelayed(this, commitTask -> {
                    String result;
                    try {
                        result = commit(candidate);
                    } catch (IOException | RuntimeException error) {
                        result = "config.yml: " + error.getMessage();
                    }
                    complete(sender, job, result);
                }, 200, TimeUnit.MILLISECONDS);
            } catch (IOException | RuntimeException error) {
                complete(sender, job, "config.yml: " + error.getMessage());
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return CommandSuggestions.complete(sender, args, activeCatalog(), bounds.keySet());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equals("pack")) return delivery.command(sender, args);
        if (args.length == 0 || !CommandSuggestions.COMMANDS.contains(args[0])) return false;
        if (!sender.hasPermission("shepherd." + args[0])) {
            sender.sendMessage("No permission");
        } else if (stopped || switching) {
            sender.sendMessage("Shepherd unavailable or busy");
        } else if (args[0].equals("menu")) {
            if (sender instanceof Player player) menu.open(player, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            else sender.sendMessage("请在游戏内打开矿物背包。");
        } else if (args[0].equals("give")) {
            give(sender, label, args);
        } else if (args[0].equals("retrogen")) {
            Retrogen.start(this, displays, sender, args);
        } else if (args.length != 1) {
            return false;
        } else if (busy.compareAndSet(false, true)) {
            reload(sender, args[0].equals("check"));
        } else sender.sendMessage("Shepherd busy");
        return true;
    }

    void reply(CommandSender sender, String message) {
        if (!isEnabled()) return;
        if (sender instanceof Player player) {
            player.getScheduler().run(this, task -> player.sendMessage(message), null);
        } else getServer().getGlobalRegionScheduler().execute(this, () -> sender.sendMessage(message));
    }

    private void give(CommandSender sender, String label, String[] args) {
        var snapshot = live;
        int limit = snapshot.rules().giveMax();
        if (args.length != 4 || !args[2].matches("ll:[a-z0-9_-]+")
                || !args[3].matches("[1-9][0-9]{0,3}") || Integer.parseInt(args[3]) > limit) {
            sender.sendMessage("/" + label + " give <player|@s|@p|@a> ll:<mineral> <1.." + limit + ">");
            return;
        }
        int count = Integer.parseInt(args[3]);
        var mineral = snapshot.items().get(NamespacedKey.fromString(args[2]));
        if (mineral == null || !mineral.spec.enabled()) {
            sender.sendMessage("Unknown or disabled " + args[2]);
            return;
        }
        List<Player> targets = switch (args[1]) {
            case "@a" -> List.copyOf(getServer().getOnlinePlayers());
            case "@s", "@p" -> sender instanceof Player player ? List.of(player) : List.of();
            default -> Optional.ofNullable(getServer().getPlayerExact(args[1])).stream().toList();
        };
        if (targets.isEmpty()) sender.sendMessage("Invalid or offline target " + args[1]);
        for (var target : targets) {
            var name = target.getName();
            if (target.getScheduler().run(this, task -> {
                if (stopped || live != snapshot || switching || !target.isOnline()) {
                    reply(sender, name + " unavailable, retry");
                    return;
                }
                boolean delivered = deliver(target, mineral, count);
                reply(sender, name + (delivered ? " received " + count + " " + mineral.getId() : " insufficient space"));
            }, () -> reply(sender, name + " offline")) == null) reply(sender, name + " offline");
        }
    }

    static boolean deliver(Player player, Mineral mineral, int count) {
        var inventory = player.getInventory();
        var slots = inventory.getStorageContents();
        var sample = Catalog.SERVICE.create(mineral.getId(), 1).orElse(null);
        if (sample == null) return false;
        int limit = Math.min(inventory.getMaxStackSize(), sample.getMaxStackSize());
        // Work on clones. A failed simulation must not touch any live slot.
        for (boolean empty : List.of(false, true)) {
            for (int i = 0; i < slots.length && count > 0; i++) {
                var stack = slots[i];
                if (empty ? stack != null && !stack.isEmpty() : !sample.isSimilar(stack)) continue;
                int amount = empty ? 0 : stack.getAmount();
                if (amount >= limit) continue;
                int add = Math.min(count, limit - amount);
                slots[i] = sample.asQuantity(amount + add);
                count -= add;
            }
        }
        if (count != 0) return false;
        inventory.setStorageContents(slots);
        return true;
    }
    private void verifyFoundry() {
        var foundry = getServer().getPluginManager().getPlugin("Foundry");
        if (foundry == null || !foundry.isEnabled()
                || !SUPPORTED_FOUNDRY.equals(foundry.getPluginMeta().getVersion())) {
            throw new IllegalStateException("Expected enabled Foundry " + SUPPORTED_FOUNDRY
                    + ", found " + (foundry == null ? "none" : foundry.getPluginMeta().getVersion()));
        }
        if (!FoundryAPI.isInitialized()
                || !FoundryAPI.getRegistryManager().hasRegistry(FoundryRegistries.ITEMS)
                || !FoundryAPI.getRegistryManager().hasRegistry(FoundryRegistries.BLOCKS)) {
            throw new IllegalStateException("Foundry item and block registries are required");
        }
    }


    @Override
    public synchronized void onDisable() {
        stopped = true;
        var running = sweep;
        if (running != null) running.cancel();
        if (packStore != null) packStore.close();
        if (index != null) index.stop();
        getServer().getGlobalRegionScheduler().cancelTasks(this);
        getServer().getAsyncScheduler().cancelTasks(this);
        getLogger().info("Shepherd stopped");
    }
}
