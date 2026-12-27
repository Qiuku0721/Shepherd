import cn.epicmc.foundry.api.FoundryAPI;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

// Disposable OreProbe fixtures only. No server internals or cross-region entity access.
final class StressProbe implements Listener {
    private final JavaPlugin plugin;
    private static final int FAR = 2152;
    StressProbe(JavaPlugin plugin) { this.plugin = plugin; }
    private void log(String text) { plugin.getLogger().info("STRESS "+text); }

    Location home(Player p) {
        double x=switch(p.getName()) {case "DiggerA"->104.15;case "DiggerB"->104.85;default->104.5;};
        return new Location(p.getWorld(),x,200,104.5,0,0);
    }

    private String player(Player p) {
        var pick=p.getInventory().getItem(1);
        var speed=p.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        return " player="+p.getName()+" ownsHome="+Bukkit.isOwnedByCurrentRegion(p.getWorld(),6,6)
            +" ownsFar="+Bukkit.isOwnedByCurrentRegion(p.getWorld(),FAR>>4,6)
            +" modifier="+(speed.getModifier(new NamespacedKey("ll","ore_speed"))!=null)
            +" wear="+(pick!=null && pick.getItemMeta() instanceof Damageable d ? d.getDamage():0);
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) { log("quit"+player(e.getPlayer())); }

    private void inspect(Block b) {
        var views=b.getWorld().getNearbyEntitiesByType(ItemDisplay.class,b.getLocation().add(.5,.5,.5),.35);
        int stage=-1;
        for (var view:views) {
            var data=view.getItemStack().getItemMeta().getCustomModelDataComponent().getFloats();
            stage=data.isEmpty()?0:data.getFirst().intValue();
        }
        log("target x="+b.getX()+" id="+FoundryAPI.getBlockId(b.getLocation()).map(Object::toString).orElse("-")
            +" views="+views.size()+" stage="+stage);
    }

    private void platform(World w) {
        for(int x=FAR-2;x<=FAR+2;x++) for(int z=102;z<=109;z++) w.getBlockAt(x,199,z).setType(Material.STONE,false);
        w.getBlockAt(FAR,201,108).setType(Material.BEDROCK,false);
    }

    private void transfer(Player p, boolean away) {
        var dest=home(p);
        if(away) dest.setX(FAR+.5);
        p.teleportAsync(dest).thenAccept(ok->p.getScheduler().runDelayed(plugin,task->{
            log("arrived ok="+ok+player(p));
        },null,4));
    }

    boolean handle(String action) {
        if(action.equals("warm")) {
            var w=Bukkit.getWorld("world");
            w.getChunkAtAsync(FAR>>4,6).thenAccept(chunk->Bukkit.getRegionScheduler().execute(plugin,w,FAR>>4,6,()->{
                w.addPluginChunkTicket(FAR>>4,6,plugin);
                platform(w);
                log("warm ownsHome="+Bukkit.isOwnedByCurrentRegion(w,6,6)+" ownsFar="+Bukkit.isOwnedByCurrentRegion(w,FAR>>4,6));
            }));
            return true;
        }
        if(action.equals("away") || action.equals("home")) {
            var p=Bukkit.getPlayerExact("DiggerA");
            if(p!=null) p.getScheduler().run(plugin,task->transfer(p,action.equals("away")),null);
            return true;
        }
        if(action.equals("observe")) {
            var w=Bukkit.getWorld("world");
            for(int x:new int[]{104,FAR}) Bukkit.getRegionScheduler().execute(plugin,w,x>>4,6,()->{
                if(w.isChunkLoaded(x>>4,6)) inspect(w.getBlockAt(x,201,107));
            });
            for(var p:Bukkit.getOnlinePlayers()) p.getScheduler().run(plugin,t->log("status"+player(p)),null);
            return true;
        }
        return loadCommand(action);
    }

    boolean building(Block b) { return b.getZ()==134; }
    private int filled;
    private Player observer;
    private int peak, tick;
    private final int[] spawned = new int[5];

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void spawn(org.bukkit.event.entity.EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof ItemDisplay) || observer==null) return;
        var at=event.getLocation();
        if(at.getBlockZ()!=134 || !Bukkit.isOwnedByCurrentRegion(observer)) return;
        int now=observer.getTicksLived();
        if(now!=tick) { java.util.Arrays.fill(spawned,0); tick=now; }
        int column=(at.getBlockX()>>4)-4;
        if(column>=0 && column<5) peak=Math.max(peak,++spawned[column]);
    }

    private void transition(Player p,String action) {
        var w=p.getWorld();
        switch(action) {
            case "seal", "open" -> {
                Material material=action.equals("seal")?Material.STONE:Material.AIR;
                // Cover both broad faces and all four edges, including chunk boundaries.
                for(int x=71;x<=136;x++) for(int y=185;y<=218;y++) {
                    for(int z=133;z<=135;z++) {
                        if (z!=134 || x==71 || x==136 || y==185 || y==218)
                            w.getBlockAt(x,y,z).setType(material,false);
                    }
                }
            }
            case "window" -> w.getBlockAt(104,201,133).setType(Material.AIR,false);
            case "far", "back" -> {
                var to=home(p);
                if(action.equals("far")) to.setZ(94.5);
                w.getBlockAt(to.getBlockX(),199,to.getBlockZ()).setType(Material.STONE,false);
                p.teleportAsync(to);
            }
        }
        p.getScheduler().runDelayed(plugin,t->measure(p,action,2048),null,80);
    }

    private final java.util.concurrent.atomic.AtomicBoolean busy=new java.util.concurrent.atomic.AtomicBoolean();
    private boolean loadCommand(String action) {
        if (!action.matches("load(0|256|1024|2048)|seal|window|open|far|back|drain")) return false;
        var p=Bukkit.getPlayerExact("OreTester");
        if(p==null || !busy.compareAndSet(false,true)) throw new IllegalStateException("One benchmark at a time");
        p.getScheduler().run(plugin,t->{
            var world=p.getWorld();
            if (!Bukkit.isOwnedByCurrentRegion(world,4,8,8,8)) throw new IllegalStateException("Wall not owned");
            for (int x=4;x<=8;x++) if (!world.isChunkLoaded(x,8)) throw new IllegalStateException("Wall not loaded");
            observer=p;
            peak=0;
            if (!action.startsWith("load") && !action.equals("drain")) {
                transition(p,action);
                return;
            }
            // Use a coprime step to spread each batch across the same 64 by 32 wall.
            var item=FoundryAPI.getRegistryManager().getRegistry(cn.epicmc.foundry.api.registry.FoundryRegistries.ITEMS)
                    .get(new NamespacedKey("ll","malachite_ore")).orElseThrow().createItemStack(1);
            boolean drain=action.equals("drain");
            int goal=drain?0:Integer.parseInt(action.substring(4));
            if(goal==0 && !drain) {
                world.getBlockAt(104,201,108).setType(Material.AIR,false);
                for(int i=0;i<2048;i++) wall(world,i).setType(Material.BROWN_MUSHROOM_BLOCK,false);
            }
            long start=System.nanoTime();
            long[] peak={0};
            p.getScheduler().runAtFixedRate(plugin,task->{
                if(!Bukkit.isOwnedByCurrentRegion(world,4,8,8,8)) throw new IllegalStateException("Lost wall");
                long before=System.nanoTime();
                for(int n=0;n<32 && filled!=goal;n++) {
                    var block=wall(world,drain?--filled:filled++);
                    var event=new org.bukkit.event.block.BlockPlaceEvent(block,block.getState(),block.getRelative(0,-1,0),
                        drain?new org.bukkit.inventory.ItemStack(Material.BROWN_MUSHROOM_BLOCK):item.clone(),
                        p,true,org.bukkit.inventory.EquipmentSlot.HAND);
                    Bukkit.getPluginManager().callEvent(event);
                    if(event.isCancelled()) throw new IllegalStateException("Rejected fixture placement");
                }
                peak[0]=Math.max(peak[0],System.nanoTime()-before);
                if(filled==goal) {
                    task.cancel();
                    log("built "+action+" ms="+(System.nanoTime()-start)/1000000+" peakBatchUs="+peak[0]/1000);
                    p.getScheduler().runDelayed(plugin,later->measure(p,action,goal),null,60);
                }
            },null,1,1);
        },null);
        return true;
    }

    private Block wall(World w,int index) {
        int cell=(index*997)%2048;
        return w.getBlockAt(72+cell%64,186+cell/64,134);
    }

    private void measure(Player p,String action,int goal) {
        var w=p.getWorld();
        if(!Bukkit.isOwnedByCurrentRegion(w,4,8,8,8)) throw new IllegalStateException("Lost wall");
        int instances=0, views=0, tracked=0;
        var expected=new java.util.HashSet<org.bukkit.block.Block>();
        var eye=p.getEyeLocation();
        for(int i=0;i<goal;i++){
            var block=wall(w,i);
            if(action.equals("seal") || action.equals("far")) continue;
            if(action.equals("window") && (block.getX()!=104 || block.getY()!=201)) continue;
            if(eye.distanceSquared(block.getLocation().add(.5,.5,.5))<=1024) expected.add(block);
        }
        int desired=expected.size();
        for(int x=4;x<=8;x++){
            instances+=FoundryAPI.getLoadedBlocks(w.getUID(),x,8).size();
            for(var entity:w.getChunkAt(x,8).getEntities()) if(entity instanceof ItemDisplay display) {
                if(!expected.remove(display.getLocation().getBlock())) throw new IllegalStateException("Unexpected or duplicate view");
                views++;
                if(display.isTrackedBy(p)) tracked++;
            }
        }
        log("sample "+action+" instances="+instances+" views="+views+" tracked="+tracked+" desired="+desired+" peak="+peak);
        if(instances!=goal || !expected.isEmpty() || tracked!=desired || peak>8)
            throw new IllegalStateException("Count or batch mismatch");
        if(!action.startsWith("load") && !action.equals("drain")) {
            busy.set(false);
            return;
        }
        var os=(com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        long[] ns=new long[201];
        long cpu=os.getProcessCpuTime();
        int[] index={0};
        p.getScheduler().runAtFixedRate(plugin,t->{
            int i=index[0]++;
            ns[i]=System.nanoTime();
            if(i!=200) return;
            t.cancel();
            long[] gaps=new long[200];
            for(int j=0;j<200;j++) gaps[j]=ns[j+1]-ns[j];
            java.util.Arrays.sort(gaps);
            double elapsed=ns[200]-ns[0];
            var rt=Runtime.getRuntime();
            log(String.format(java.util.Locale.ROOT,
                "result %s meanMs=%.3f p95Ms=%.3f p99Ms=%.3f maxMs=%.3f over75=%d cpuCores=%.3f heapMiB=%d",
                action,elapsed/200e6,gaps[189]/1e6,gaps[197]/1e6,gaps[199]/1e6,
                java.util.Arrays.stream(gaps).filter(n->n>75000000).count(),
                (os.getProcessCpuTime()-cpu)/elapsed,(rt.totalMemory()-rt.freeMemory())/1048576));
            busy.set(false);
        },null,1,1);
    }
}
