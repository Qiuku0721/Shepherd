import ll.shepherd.*;
import org.bukkit.block.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.inventory.*;
import java.util.*;
import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import static ll.shepherd.OreIndex.Source.*;
import org.bukkit.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.event.*;
import org.bukkit.event.world.*;

final class WorldProbe implements Listener {
    final OreProbe plugin;
    final AtomicInteger loads=new AtomicInteger(), unloads=new AtomicInteger();
    WorldProbe(OreProbe plugin) { this.plugin=plugin; }
    @EventHandler public void load(ChunkLoadEvent e) {
        if(e.getChunk().getX()<=-400 && e.isNewChunk()) loads.incrementAndGet();
    }
    @EventHandler public void unload(ChunkUnloadEvent e) {
        if(e.getChunk().getX()<=-400) unloads.incrementAndGet();
    }
    boolean handle(String action) {
        if(!action.startsWith("gen")) return false;
        int n=switch(action) {case "genbulk" -> 144; case "genstop","gencheck" -> 400; default -> 1;};
        var world=Bukkit.getWorld(action.startsWith("gennet")?"world_nether":"world");
        int start=switch(action){case "gennetnew" -> -501;case "genold" -> -400;case "genzero" -> -401;case "genoff" -> -420;case "genstop","gencheck" -> -600;default -> -500;};
        var done=new AtomicInteger();
        var complete=new AtomicInteger();
        var blocks=new AtomicInteger();
        var repairs=new AtomicInteger();
        var fingerprint=new AtomicInteger();
        var index=Shepherd.getPlugin(Shepherd.class).ores();
        if(action.equals("genlegacy") || action.equals("genlegacycheck")) {
            world.getChunkAtAsync(-840,-400,true).thenAccept(c -> {
                var key=new NamespacedKey("ll","malachite_ore");
                var uuid=new UUID(572,113);
                if(action.equals("genlegacy")) {
                    // Reproduce the v1 binary format in a disposable chunk before restart.
                    var bytes=new java.io.ByteArrayOutputStream();
                    try(var out=new java.io.DataOutputStream(bytes)) {
                        out.writeInt(1);
                        out.writeUTF(key.toString());
                        out.writeByte(2);
                        out.writeInt(17);
                        out.writeInt(1);
                        out.writeInt(180<<8);
                        out.writeBoolean(false);
                        out.writeBoolean(true);
                        out.writeLong(uuid.getMostSignificantBits());
                        out.writeLong(uuid.getLeastSignificantBits());
                    } catch(java.io.IOException e) {throw new AssertionError(e);}
                    c.getBlock(0,180,0).setType(Material.BROWN_MUSHROOM_BLOCK,false);
                    c.getPersistentDataContainer().set(new NamespacedKey("shepherd","ores"),
                            org.bukkit.persistence.PersistentDataType.BYTE_ARRAY,bytes.toByteArray());
                } else {
                    var r=index.query(c,key,-64,319);
                    check(r.complete() && r.version()==17 && r.ores().size()==1);
                    check(r.ores().getFirst().identity().instanceId().equals(uuid));
                    check(!index.query(c,new NamespacedKey("ll","testgem_ore"),-64,319).complete());
                }
                plugin.getLogger().info("LEGACY OK "+action);
            }).exceptionally(ex->{ex.printStackTrace();return null;});
            return true;
        }
        if (action.equals("genpresets") || action.equals("gennetpresets")) {
            boolean nether = action.equals("gennetpresets");
            var ranges = nether ? Map.of("sulfur_ore", new int[]{16,112}) : Map.of(
                    "malachite_ore", new int[]{-32,96}, "hematite_ore", new int[]{-48,80},
                    "magnetite_ore", new int[]{-60,32}, "lignite_ore", new int[]{16,160},
                    "bauxite_ore", new int[]{32,144}, "galena_ore", new int[]{-48,32},
                    "scheelite_ore", new int[]{-60,0});
            world.getChunkAtAsync(-910,-400,true).thenAccept(c -> {
                for (var row : ranges.entrySet()) {
                    var key = new NamespacedKey("ll",row.getKey());
                    var result = index.query(c,key,world.getMinHeight(),world.getMaxHeight()-1);
                    check(result.complete() && result.version()==1 && result.isolated()==0);
                    for (var ore : result.ores())
                        check(ore.identity().y()>=row.getValue()[0] && ore.identity().y()<=row.getValue()[1]);
                }
                var other = new NamespacedKey("ll",nether ? "hematite_ore" : "sulfur_ore");
                check(!index.query(c,other,world.getMinHeight(),world.getMaxHeight()-1).complete());
                plugin.getLogger().info("PRESETS OK "+action+" decisions="+ranges.size());
            }).exceptionally(ex -> { ex.printStackTrace(); return null; });
            return true;
        }
        if(action.equals("genmulti")) {
            world.getChunkAtAsync(-800,-400,true).thenAccept(c -> {
                var ids=new ArrayList<String>();
                for(String name:List.of("malachite_ore","testgem_ore")) {
                    var key=new NamespacedKey("ll",name);
                    var r=index.query(c,key,-64,319);
                    check(r.complete() && r.isolated()==0 && !r.ores().isEmpty());
                    check(r.version()==(name.equals("testgem_ore")?7:3));
                    for(var status:r.ores()) {
                        var id=status.identity();
                        check(status.source()==NATURAL && id.definitionId().equals(key));
                        check(index.inspect(world.getBlockAt(id.x(),id.y(),id.z())).equals(status));
                        ids.add(name+"="+id.instanceId());
                    }
                }
                plugin.getLogger().info("MULTI OK "+ids);
            }).exceptionally(ex->{ex.printStackTrace();return null;});
            return true;
        }
        if(action.equals("genrestore")) {
            world.getChunkAtAsync(-700,-400,false).thenAccept(c -> {
                var r=index.query(c,new NamespacedKey("ll","malachite_ore"),-64,319);
                check(r.complete() && r.isolated()==1);
                var placed=r.ores().stream().filter(a->a.source()==PLACED).findFirst().orElseThrow().identity();
                var b=world.getBlockAt(placed.x(),placed.y(),placed.z());
                check(index.inspect(b.getRelative(BlockFace.UP)).source()==VANILLA_PLACED);
                check(index.inspect(b.getRelative(BlockFace.DOWN)).source()==ORDINARY);
                check(index.inspect(b.getRelative(0,-2,0)).source()==ORDINARY);
                plugin.getLogger().info("P03 restored mixed repairs=1 placed="+placed);
            }).exceptionally(ex->{ex.printStackTrace();return null;});
            return true;
        }
        if(action.equals("genmix")) {
            var player=Bukkit.getPlayerExact("ProbeBot");
            player.getScheduler().run(plugin,t->{
                player.setGameMode(GameMode.CREATIVE);
                player.teleportAsync(new Location(world,-11192,150,-6392)).thenAccept(ok ->
                    player.getScheduler().runDelayed(plugin,t2->mix(index,player),null,12));
            },null);
            return true;
        }
        var missing=new AtomicInteger();
        for(int i=0;i<n;i++) {
            int x=start-i%12,z=-400-i/12;
            world.getChunkAtAsync(x,z,!action.equals("gencheck")).thenAccept(c -> {
                if(c==null) missing.incrementAndGet();
                else {
                if ((action.equals("genold") || action.equals("genzero"))
                        && plugin.getDataFolder().toPath().resolveSibling("pin-old").toFile().exists())
                    c.addPluginChunkTicket(plugin);
                var r=index.query(c,new NamespacedKey("ll","malachite_ore"),-64,320);
                if(r.complete()) complete.incrementAndGet();
                repairs.addAndGet(r.isolated());
                blocks.addAndGet(r.ores().size());
                fingerprint.addAndGet(Objects.hash(x,z,r.ores().stream().map(a->a.identity().toString()).toList()));
                for(var ore:r.ores()) {
                    var id=ore.identity();
                    if(ore.source()!=OreIndex.Source.NATURAL || id.y()!=(action.startsWith("gennet")?30:-30) || id.x()>>4!=x || id.z()>>4!=z
                        || r.version()!=3 || world.getBlockAt(id.x(),id.y(),id.z()).getType()!=Material.BROWN_MUSHROOM_BLOCK)
                        throw new AssertionError(ore);
                }
                }
                int count=done.incrementAndGet();
                if(count==n || count%25==0 || count==5) plugin.getLogger().info("P03 "+action+" done="+count+
                    " complete="+complete+" blocks="+blocks+" repairs="+repairs+" hash="+fingerprint+
                    " absent="+missing+" loads="+loads+" unloads="+unloads);
            }).exceptionally(ex->{ex.printStackTrace();return null;});
        }
        return true;
    }

    void check(boolean value) { if(!value) throw new AssertionError("source invariant"); }
    void mix(OreIndex index,org.bukkit.entity.Player p) {
        var c=p.getLocation().getChunk();
        var key=new NamespacedKey("ll","malachite_ore");
        var r=index.query(c,key,-30,-30);
        check(r.complete() && r.ores().size()>=2 && index.query(c,key,-29,319).ores().isEmpty());
        var id=r.ores().getFirst().identity();
        var b=p.getWorld().getBlockAt(id.x(),id.y(),id.z());
        var plain=b.getRelative(0,1,0);
        var placed=b.getRelative(0,2,0);
        var vanilla=b.getRelative(0,3,0);
        plain.setType(Material.BROWN_MUSHROOM_BLOCK,false);
        var item=FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS).get(key).orElseThrow();
        for(var target:List.of(placed,vanilla)) {
            var state=target.getState();
            var stack=target==placed?item.createItemStack(1):new ItemStack(Material.IRON_ORE);
            target.setType(stack.getType(),false);
            check(new BlockPlaceEvent(target,state,target.getRelative(BlockFace.DOWN),stack,p,true,EquipmentSlot.HAND).callEvent());
        }
        check(index.inspect(plain).source()==ORDINARY && index.inspect(placed).source()==PLACED
            && index.inspect(vanilla).source()==VANILLA_PLACED && index.inspect(b).source()==NATURAL);
        for(var target:List.of(placed,vanilla,b,plain)) {
            check(new BlockPistonExtendEvent(plain,List.of(target),BlockFace.UP).callEvent()==(target==plain));
            check(new BlockPistonRetractEvent(plain,List.of(target),BlockFace.UP).callEvent()==(target==plain));
        }
        var cancel=new EntityExplodeEvent(p,b.getLocation(),new ArrayList<>(List.of(b,vanilla,placed)),0,ExplosionResult.DESTROY);
        cancel.setCancelled(true);
        cancel.callEvent();
        check(index.inspect(placed).source()==PLACED && index.inspect(vanilla).source()==VANILLA_PLACED
            && index.inspect(b).source()==NATURAL);
        var blast=new EntityExplodeEvent(p,b.getLocation(),new ArrayList<>(List.of(vanilla,b)),0,ExplosionResult.DESTROY);
        check(blast.callEvent());
        b.setType(Material.AIR,false);
        p.getScheduler().runDelayed(plugin,t->{
            check(index.inspect(b).source()==ORDINARY && index.inspect(vanilla).source()==VANILLA_PLACED);
            var other=r.ores().getLast().identity();
            var edited=p.getWorld().getBlockAt(other.x(),other.y(),other.z());
            edited.setType(Material.STONE,false);
            check(index.inspect(edited).source()==ISOLATED);
            edited.setType(Material.BROWN_MUSHROOM_BLOCK,false);
            var result=index.query(c,key,-64,319);
            check(result.isolated()==1 && result.ores().size()==r.ores().size()-1 && index.inspect(edited).source()==ISOLATED);
            plugin.getLogger().info("P03 mixed OK "+id+" placed="+index.inspect(placed).identity());
        },null,4);
    }
}
