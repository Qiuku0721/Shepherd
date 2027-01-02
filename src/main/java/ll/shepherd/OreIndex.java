package ll.shepherd;

import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.block.BlockIdentity;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.*;
import static ll.shepherd.OreLedger.*;

/** All reads and writes run on the loaded chunk's owning region. */
public final class OreIndex implements Listener {
    private final Shepherd plugin;
    private final Supplier<Catalog> catalog;
    private final FoundryAPI.ChunkBlockLookup lookup;
    private final Map<UUID,String> worlds=new ConcurrentHashMap<>();
    private record Area(UUID world,int x,int z) {}
    private final Map<Area,OreLedger> loaded = new ConcurrentHashMap<>();
    private final LongAdder decisions=new LongAdder(), generated=new LongAdder(), failures=new LongAdder();

    OreIndex(Shepherd plugin,Supplier<Catalog> catalog,FoundryAPI.ChunkBlockLookup lookup) {
        this.plugin=plugin;
        this.catalog=catalog;
        this.lookup=lookup;
    }

    void bind(World world) { worlds.put(world.getUID(),world.getName()); }
    void unbind(World world) {
        var uuid=world.getUID();
        worlds.remove(uuid);
        loaded.keySet().removeIf(k -> k.world().equals(uuid));
    }

    // Snapshot keys only; the mutable ledgers remain confined to their regions.
    void includeLoaded(UUID world, RegionIndex index) {
        for (var area : loaded.keySet())
            if (area.world().equals(world)) index.add(area.x(),area.z());
    }

    private static Area key(Chunk c) {
        return new Area(c.getWorld().getUID(),c.getX(),c.getZ());
    }

    private OreLedger ledger(Chunk c) {
        return loaded.computeIfAbsent(key(c), k -> {
            try { return OreLedger.read(c); }
            catch (IOException | RuntimeException ex) {
                failures.increment();
                plugin.getLogger().severe("Unreadable ore ledger "+k+" "+ex);
                var l=new OreLedger();
                l.corrupt=true;
                return l;
            }
        });
    }

    @EventHandler public void unload(ChunkUnloadEvent e) { loaded.remove(key(e.getChunk())); }

    @EventHandler(priority=EventPriority.HIGH)
    public void load(ChunkLoadEvent e) {
        var c=e.getChunk();
        var world=c.getWorld();
        if (!Bukkit.isOwnedByCurrentRegion(world,c.getX(),c.getZ()) || !c.isLoaded()) {
            if (e.isNewChunk()) {
                failures.increment();
                plugin.getLogger().warning("Skipped unavailable new chunk "+key(c));
            }
            return;
        }
        var l=ledger(c);
        if (l.corrupt) return;
        if (!e.isNewChunk() || l.phase!=Phase.UNTOUCHED) {
            audit(c,l);
            return;
        }
        var name=worlds.get(world.getUID());
        if (name==null) return;
        var snapshot=catalog.get();
        generate(c,l,name,snapshot,false,true,null);
    }

    record Result(int decisions,int blocks) {}

    Result retrogen(Chunk c, Catalog snapshot, boolean apply, NamespacedKey filter) {
        var world=c.getWorld();
        requireLoaded(world,c.getX(),c.getZ());
        var name=worlds.get(world.getUID());
        var l=ledger(c);
        if (name==null || snapshot!=catalog.get() || l.corrupt || l.phase==Phase.PLANNED
                || !l.removing.isEmpty() || l.entries.values().stream().anyMatch(Entry::isolated))
            throw new IllegalStateException("Unavailable or unsafe chunk "+key(c));
        return generate(c,l,name,snapshot,true,apply,filter);
    }

    private Result generate(Chunk c,OreLedger l,String name,Catalog snapshot,boolean retrofit,boolean apply, NamespacedKey filter) {
        // Plan separately: a preview must not update the live ledger or consume a decision.
        var additions=new OreLedger();
        var plan=new LinkedHashMap<Integer,Material>();
        var planner=new Veins();
        snapshot.rules().ores().forEach((id,ore) -> {
            var g=ore.generation().get(name);
            if ((filter == null || filter.equals(id)) && ore.allows(name,retrofit)
                    && snapshot.items().get(id).spec.enabled() && !l.versions.containsKey(id))
                planVeins(c,l,id,g,plan,additions,retrofit,planner);
        });
        int count=additions.versions.size();
        if (!apply || count==0) return new Result(count,plan.size());
        int placed=0;
        decisions.add(count);
        l.versions.putAll(additions.versions);
        l.entries.putAll(additions.entries);
        l.phase=Phase.PLANNED;
        if (!plan.isEmpty()) l.save(c);
        for (var row : plan.entrySet()) {
            var b=block(c,row.getKey());
            if (b.getType()==row.getValue() && FoundryAPI.getBlockIdentity(b.getLocation()).isEmpty()) {
                b.setType(Material.BROWN_MUSHROOM_BLOCK,false);
                if (b.getType()==Material.BROWN_MUSHROOM_BLOCK) {
                    placed++;
                    generated.increment();
                    continue;
                }
            }
            isolate(l,b);
        }
        l.phase=Phase.COMPLETE;
        l.save(c);
        return new Result(count,placed);
    }

    // Avoid exposed surfaces and never inspect a neighbour in another chunk.
    private static boolean buried(Chunk c,int p,Set<Material> rocks) {
        if (Veins.x(p)==0 || Veins.x(p)==15 || Veins.z(p)==0 || Veins.z(p)==15
                || Veins.y(p)<=c.getWorld().getMinHeight() || Veins.y(p)>=c.getWorld().getMaxHeight()-1) return false;
        for (int delta : new int[]{1,-1,16,-16,256,-256})
            if (!rocks.contains(block(c,p+delta).getType())) return false;
        return true;
    }

    private void planVeins(Chunk c,OreLedger l,NamespacedKey mineral,Rules.Generation g,
                           Map<Integer,Material> plan,OreLedger additions,boolean retrofit,Veins planner) {
        var world=c.getWorld();
        if (g.y().min()<world.getMinHeight() || g.y().max()>=world.getMaxHeight()) {
            failures.increment();
            plugin.getLogger().warning("Invalid generation height "+key(c));
            return;
        }
        var seed=world.getSeed() ^ world.getUID().getMostSignificantBits() ^ world.getUID().getLeastSignificantBits();
        seed ^= (long)c.getX()*341873128712L ^ (long)c.getZ()*132897987541L;
        var rng=planner.start(seed ^ (long)mineral.toString().hashCode()*31L ^ g.offset());
        additions.versions.put(mineral,g.version());
        if (rng.nextDouble()<g.chance()) {
            int veins=rng.nextInt(g.veins().min(),g.veins().max()+1);
            for (int i=0;i<veins;i++) {
                int size=rng.nextInt(g.size().min(),g.size().max()+1);
                planner.grow(g.y().min(),g.y().max(),g.peakY(),size,p -> {
                    if (plan.containsKey(p) || l.entries.containsKey(p)) return false;
                    var b=block(c,p);
                    var type=b.getType();
                    if (!g.replace().contains(type) || (retrofit && !buried(c,p,g.replace()))
                            || FoundryAPI.getBlockIdentity(b.getLocation()).isPresent())
                        return false;
                    plan.put(p,type);
                    additions.entries.put(p,new Entry(Material.BROWN_MUSHROOM_BLOCK,UUID.randomUUID(),mineral,false));
                    return true;
                });
            }
        }
    }

    private void isolate(OreLedger l,Block b) {
        int p=position(b);
        var entry=l.entries.get(p);
        if (entry.isolated()) return;
        failures.increment();
        l.entries.put(p,new Entry(entry.expected(),entry.natural(),entry.mineral(),true));
        plugin.getLogger().warning("Isolated ore "+b.getLocation()+" expected="+entry+" actual="+b.getType());
    }

    private void audit(Chunk c,OreLedger l) {
        boolean changed=l.phase==Phase.PLANNED;
        for (var row : l.entries.entrySet()) {
            var entry=row.getValue();
            if (entry.isolated() || l.removing.contains(row.getKey())) continue;
            var b=block(c,row.getKey());
            if (b.getType()!=entry.expected() || FoundryAPI.getBlockIdentity(b.getLocation()).isPresent()) {
                isolate(l,b);
                changed=true;
            }
        }
        if (changed) {
            if (l.phase==Phase.PLANNED) l.phase=Phase.COMPLETE;
            l.save(c);
        }
    }

    public enum Source { NATURAL, PLACED, VANILLA_PLACED, ORDINARY, ISOLATED }
    public record Status(Source source,BlockIdentity identity) {}
    public record Report(boolean complete,int version,int isolated,List<Status> ores) {}

    private static void requireLoaded(World world,int x,int z) {
        if (!Bukkit.isOwnedByCurrentRegion(world,x,z) || !world.isChunkLoaded(x,z))
            throw new IllegalStateException("Expected a loaded, owned chunk");
    }

    public Status inspect(Block b) {
        requireLoaded(b.getWorld(),b.getX()>>4,b.getZ()>>4);
        var c=b.getChunk();
        var l=ledger(c);
        var entry=l.entries.get(position(b));
        var found=FoundryAPI.getBlockIdentity(b.getLocation()).orElse(null);
        if (l.corrupt) return new Status(Source.ISOLATED,null);
        if (entry!=null) {
            if (l.removing.contains(position(b)) && entry.expected()!=b.getType()) return new Status(Source.ORDINARY,null);
            if (!entry.isolated() && (entry.expected()!=b.getType() || found!=null)) {
                isolate(l,b);
                l.save(c);
                return new Status(Source.ISOLATED,null);
            }
            if (entry.isolated() || l.phase==Phase.PLANNED) return new Status(Source.ISOLATED,null);
            if (entry.natural()==null) return new Status(Source.VANILLA_PLACED,null);
            if (!catalog.get().blocks().containsKey(entry.mineral())) return new Status(Source.ISOLATED,null);
            return new Status(Source.NATURAL,new BlockIdentity(b.getWorld().getUID(),b.getX(),b.getY(),b.getZ(),
                    entry.natural(),entry.mineral()));
        }
        if (found!=null && catalog.get().blocks().containsKey(found.definitionId()))
            return b.getType()==Material.BROWN_MUSHROOM_BLOCK ? new Status(Source.PLACED,found)
                    : new Status(Source.ISOLATED,null);
        return new Status(Source.ORDINARY,null);
    }

    public Report query(Chunk c,NamespacedKey mineral,int min,int max) {
        var w=c.getWorld();
        requireLoaded(w,c.getX(),c.getZ());
        var l=ledger(c);
        if (l.corrupt) return new Report(false,0,1,List.of());
        audit(c,l);
        var result=new ArrayList<Status>();
        int repairs=0;
        for (var row : l.entries.entrySet()) {
            int y=Veins.y(row.getKey());
            if (row.getValue().isolated()) repairs++;
            else if (row.getValue().natural()!=null && (mineral==null || mineral.equals(row.getValue().mineral())) && y>=min && y<=max) {
                var status=inspect(block(c,row.getKey()));
                if (status.source()==Source.NATURAL) result.add(status);
            }
        }
        for (var id : lookup.get(w.getUID(),c.getX(),c.getZ())) {
            if (!catalog.get().blocks().containsKey(id.definitionId()) || l.entries.containsKey(Veins.pos(id.x(),id.y(),id.z()))) continue;
            var status=inspect(w.getBlockAt(id.x(),id.y(),id.z()));
            if (status.source()==Source.ISOLATED) repairs++;
            else if (id.equals(status.identity()) && (mineral==null || mineral.equals(id.definitionId())) && id.y()>=min && id.y()<=max)
                result.add(status);
        }
        return new Report(l.phase==Phase.COMPLETE && (mineral==null || l.versions.containsKey(mineral)),
                mineral==null ? 0 : l.versions.getOrDefault(mineral,0),repairs,List.copyOf(result));
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void place(BlockPlaceEvent e) {
        if (!e.canBuild()) return;
        var b=e.getBlockPlaced();
        var c=b.getChunk();
        var l=ledger(c);
        if (l.corrupt) return;
        l.removing.remove(position(b));
        var type=b.getType();
        if (vanillaOre(type)) {
            l.entries.put(position(b),new Entry(type,null,null,false));
            l.save(c);
        } else if (l.entries.remove(position(b))!=null) l.save(c);
    }

    static boolean vanillaOre(Material type) {
        return type.name().endsWith("_ORE") || type==Material.ANCIENT_DEBRIS;
    }

    private boolean protectedBlock(Block b) {
        if (!Bukkit.isOwnedByCurrentRegion(b) || !b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)) return true;
        return inspect(b).source()!=Source.ORDINARY;
    }

    @EventHandler(ignoreCancelled=true) public void push(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(this::protectedBlock)) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled=true) public void pull(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(this::protectedBlock)) e.setCancelled(true);
    }

    private void verifyRemoval(Block b,Cancellable event) {
        if (!Bukkit.isOwnedByCurrentRegion(b) || !b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4)) return;
        var c=b.getChunk();
        var l=ledger(c);
        int p=position(b);
        var before=l.entries.get(p);
        if (before==null || before.isolated() || before.expected()!=b.getType()) return;
        var area=key(c);
        l.removing.add(p);
        Bukkit.getRegionScheduler().run(plugin,b.getLocation(),task -> {
            if (loaded.get(area)!=l || !b.getWorld().isChunkLoaded(area.x(),area.z())
                    || l.entries.get(p)!=before) return;
            l.removing.remove(p);
            if (event.isCancelled() || b.getType()==before.expected()) return;
            l.entries.remove(p);
            l.save(b.getChunk());
        });
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void broken(BlockBreakEvent e) { verifyRemoval(e.getBlock(),e); }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void blast(BlockExplodeEvent e) { e.blockList().forEach(b -> verifyRemoval(b,e)); }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void blast(EntityExplodeEvent e) { e.blockList().forEach(b -> verifyRemoval(b,e)); }

    void stop() {
        plugin.getLogger().info("Ore decisions="+decisions+" blocks="+generated+" anomalies="+failures);
        loaded.clear();
        worlds.clear();
    }
}
