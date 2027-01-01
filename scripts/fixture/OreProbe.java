import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.item.AbstractItem;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.attribute.Attribute;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

// Disposable world only. The test stand occupies chunk 6,6 at Y 199..202.
public final class OreProbe extends JavaPlugin implements Listener {
    private final WorldProbe generation=new WorldProbe(this);
    private final CompatProbe compat = new CompatProbe(this);
    private final StressProbe stress = new StressProbe(this);
    private org.bukkit.permissions.PermissionAttachment menuPermission;
    private volatile boolean measureXp;
    private volatile String mode = "normal";
    private static final Material M = Material.BROWN_MUSHROOM_BLOCK;
    @Override public void onEnable() {
        var root = getServer().getPluginCommand("shepherd");
        if (root == null || !root.getPlugin().getName().equals("Shepherd")
                || getServer().getPluginCommand("ll") != null || getServer().getPluginCommand("shepherd:ll") != null)
            throw new AssertionError("Expected /shepherd and no /ll in the isolated fixture");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(generation,this);
        getServer().getPluginManager().registerEvents(stress, this);
        getServer().getPluginManager().registerEvents(compat, this);
    }
    private void log(String message) { getLogger().info("PROBE " + message); }
    private String state(Block b) {
        return b.getX()+","+b.getY()+","+b.getZ()+" "+b.getBlockData().getAsString()
            +" uuid="+FoundryAPI.getBlockId(b.getLocation()).map(Object::toString).orElse("-");
    }
    private String displays(Block b) {
        var center=b.getLocation().add(.5,.5,.5);
        var views=b.getWorld().getNearbyEntitiesByType(ItemDisplay.class,center,.4);
        return " views="+views.size()+" model="+views.stream()
            .map(d->String.valueOf(d.getItemStack().getItemMeta().getItemModel())).toList();
    }
    private String tool(Player p) {
        var item = p.getInventory().getItemInMainHand();
        return " speed="+p.getAttribute(Attribute.BLOCK_BREAK_SPEED).getValue()+" tick="+p.getTicksLived()+" hand="+item.getType()+" count="+item.getAmount()
                +" wear="+(item.getItemMeta() instanceof Damageable d ? d.getDamage() : 0);
    }
    private void later(Player p, Block b, String event) {
        var at = b.getLocation();
        p.getScheduler().runDelayed(this, t -> {
            if (Bukkit.isOwnedByCurrentRegion(at)) log(event+" "+state(at.getBlock())+tool(p)+displays(at.getBlock()));
        }, null, 3);
    }
    @EventHandler public void join(PlayerJoinEvent e) {
        var p=e.getPlayer();
        var world=p.getWorld();
        var spawn=stress.home(p);
        getServer().getRegionScheduler().execute(this,spawn,()->{
            for(int x=100;x<=109;x++) for(int z=101;z<=110;z++)
                world.getBlockAt(x,199,z).setType(Material.STONE,false);
            world.getBlockAt(104,201,108).setType(Material.BEDROCK,false);
            var control=world.getBlockAt(101,201,107);
            control.setType(Material.AIR);
            for (var face : new org.bukkit.block.BlockFace[]{org.bukkit.block.BlockFace.DOWN,
                    org.bukkit.block.BlockFace.SOUTH,org.bukkit.block.BlockFace.WEST})
                control.getRelative(face).setType(Material.AIR);
            control.setType(M);
            log("vanilla-before "+state(control));
            for (var face : new org.bukkit.block.BlockFace[]{org.bukkit.block.BlockFace.DOWN,
                    org.bukkit.block.BlockFace.SOUTH,org.bukkit.block.BlockFace.WEST})
                control.getRelative(face).setType(M);
            log("vanilla-neighbors "+state(control));
            log("loaded "+state(world.getBlockAt(104,201,107)));
            p.getScheduler().run(this,t->p.teleportAsync(spawn).thenAccept(ok->{
                if(ok) p.getScheduler().runDelayed(this,t2->{
                    p.setGameMode(GameMode.SURVIVAL);
                    p.setPlayerTime(6000,false);
                    var inv=p.getInventory();
                    var ore=FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS)
                        .get(new NamespacedKey("ll","malachite_ore")).orElseThrow();
                    inv.setItem(0,ore.createItemStack(16));
                    inv.setItem(1,new ItemStack(Material.STONE_PICKAXE));
                    inv.setItem(2,new ItemStack(M,16));
                    inv.setItem(3,new ItemStack(Material.IRON_AXE));
                    inv.setItem(4,new ItemStack(Material.WOODEN_PICKAXE));
                    inv.setItem(5,new ItemStack(Material.GOLDEN_PICKAXE));
                    inv.setItem(6,new ItemStack(Material.IRON_PICKAXE));
                    inv.setItem(7,new ItemStack(Material.DIAMOND_PICKAXE));
                    var fast = new ItemStack(Material.STONE_PICKAXE);
                    fast.addEnchantment(org.bukkit.enchantments.Enchantment.EFFICIENCY, 2);
                    inv.setItem(8,fast);
                    inv.setHeldItemSlot(0);
                    log("ready "+state(world.getBlockAt(104,201,107))+tool(p)+displays(world.getBlockAt(104,201,107))+" player="+p.getName());
                },null,15);
            }),null);
        });
    }
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args) {
        if (!(sender instanceof ConsoleCommandSender) || args.length!=1) return true;
        if(generation.handle(args[0]) || stress.handle(args[0]) || compat.handle(args[0])) return true;
        if (args[0].equals("tabon")) {
            var player = getServer().getPlayerExact("ProbeBot");
            if (player != null) player.getScheduler().run(this, task -> {
                var permissions = player.addAttachment(this);
                for (String key : java.util.List.of("menu","give","check","reload","retrogen","pack.admin"))
                    permissions.setPermission("shepherd." + key, true);
                log("tab permissions ready");
            }, null);
            return true;
        }
        if (args[0].startsWith("menu")) {
            var player = getServer().getPlayerExact("ProbeBot");
            if (player != null) player.getScheduler().run(this, task -> {
                if (args[0].equals("menuon")) {
                    player.getInventory().clear();
                    menuPermission = player.addAttachment(this,"shepherd.menu",true);
                } else if (args[0].equals("menuoff")) menuPermission.remove();
                else if (args[0].equals("menufull")) {
                    for (int i=0; i<36; i++) if (player.getInventory().getItem(i)==null)
                        player.getInventory().setItem(i,new ItemStack(Material.STONE,64));
                }
                var ore = FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS)
                        .get(new NamespacedKey("ll","malachite_ore")).orElseThrow().createItemStack(1);
                int count = java.util.Arrays.stream(player.getInventory().getStorageContents())
                        .filter(ore::isSimilar).mapToInt(ItemStack::getAmount).sum();
                log(args[0]+" allowed="+player.hasPermission("shepherd.menu")+" ore="+count+" top="
                        +player.getOpenInventory().getTopInventory().getSize()+" cursor="+player.getItemOnCursor().getAmount());
            },null);
            return true;
        }
        mode=args[0];
        if(mode.equals("copper")) measureXp=true;
        for(var p:getServer().getOnlinePlayers()) p.getScheduler().run(this,t->{
            var at=stress.home(p);
            if(!Bukkit.isOwnedByCurrentRegion(at)) return;
            int slot=switch(mode) {case "ore","deny"->0;case "vanilla"->2;case "axe"->3;
                case "wood"->4;case "gold"->5;case "iron","silk"->6;case "diamond"->7;case "eff"->8;default->1;};
            if(mode.equals("copper") || mode.equals("deep"))
                p.getWorld().getBlockAt(104,201,107).setType(mode.equals("deep")
                    ? Material.DEEPSLATE_COPPER_ORE : Material.COPPER_ORE,false);
            if(mode.equals("packneighbor")) {
                var b=p.getWorld().getBlockAt(104,201,107);
                b.getRelative(org.bukkit.block.BlockFace.EAST).setType(M);
                later(p,b,"adjacent");
            }
            if(mode.equals("packcombat")) p.damage(0.5, p);
            if(mode.equals("packother")) p.addResourcePack(new java.util.UUID(1,1),"http://127.0.0.1:25982/other.zip",null,"fixture",false);
            if(mode.equals("packinspect")) {
                var item=p.getInventory().getItem(0);
                if(!((AbstractItem)FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS)
                        .get(new NamespacedKey("ll","malachite_ore")).orElseThrow()).matches(item)) throw new AssertionError("lost ID");
                log("packinspect amount="+item.getAmount()+" model="+item.getItemMeta().getItemModel()+" "+state(p.getWorld().getBlockAt(104,201,107)));
            }
            if(mode.equals("packgem") || mode.equals("packcoal") || mode.equals("packdrop")) {
                slot=5;
                var item=FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS)
                        .get(new NamespacedKey("ll",mode.equals("packcoal")?"lignite":"malachite")).orElseThrow().createItemStack(1);
                p.getInventory().setItem(slot,item);
                if(mode.equals("packdrop")) {
                    var drop=p.getWorld().dropItem(at.clone().add(0,1,2),item);
                    drop.setPickupDelay(600);
                    drop.setGravity(false);
                    drop.setVelocity(new org.bukkit.util.Vector());
                }
            }
            if(mode.equals("restoreperm")) p.addAttachment(this,"shepherd.mine",true);
            if(mode.equals("placecu")) {
                slot=2;
                p.getInventory().setItem(2,new ItemStack(Material.COPPER_ORE,2));
            }
            if(mode.equals("fortune")) {
                slot=6;
                var pick=new ItemStack(Material.IRON_PICKAXE);
                pick.addEnchantment(org.bukkit.enchantments.Enchantment.FORTUNE,3);
                p.getInventory().setItem(6,pick);
            }
            if(mode.equals("silk")) {
                var silk=new ItemStack(Material.IRON_PICKAXE);
                silk.addEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH,1);
                p.getInventory().setItem(6,silk);
            }
            p.getInventory().setHeldItemSlot(slot);
            var fatigue=org.bukkit.potion.PotionEffectType.MINING_FATIGUE;
            var haste=org.bukkit.potion.PotionEffectType.HASTE;
            p.removePotionEffect(fatigue);
            p.removePotionEffect(haste);
            if(mode.equals("fatigue") || mode.equals("haste"))
                p.addPotionEffect(new org.bukkit.potion.PotionEffect(mode.equals("fatigue")?fatigue:haste,400,0));
            if(mode.equals("turn")) at.setYaw(75);
            if(mode.equals("collectsilk")) {
                var drops=p.getWorld().getNearbyEntitiesByType(org.bukkit.entity.Item.class,
                    at.clone().add(0,1,3),4).stream().filter(item ->
                        "ll:malachite_ore".equals(String.valueOf(AbstractItem.getFoundryId(item.getItemStack())))).toList();
                if(drops.size()!=1 || drops.getFirst().getItemStack().getAmount()!=1)
                    throw new AssertionError("expected a single silk drop");
                at=drops.getFirst().getLocation();
            }
            p.teleportAsync(at);
            log("mode="+mode+" "+state(p.getWorld().getBlockAt(104,201,107))+tool(p));
        },null);
        return true;
    }
    @EventHandler(priority=EventPriority.HIGH) public void guard(BlockPlaceEvent e) {
        if(mode.equals("deny")) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void place(BlockPlaceEvent e) {
        if (stress.building(e.getBlock())) return;
        log("place cancelled="+e.isCancelled()+" id="+AbstractItem.getFoundryId(e.getItemInHand())+" "+state(e.getBlock()));
        later(e.getPlayer(),e.getBlock(),"placed");
    }
    @EventHandler(priority=EventPriority.HIGH) public void start(BlockDamageEvent e) {
        if(mode.equals("cancel") && FoundryAPI.getBlockId(e.getBlock().getLocation()).isPresent()) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void observed(BlockDamageEvent e) {
        log("progress="+e.getBlock().getBreakSpeed(e.getPlayer()));
        log("start cancelled="+e.isCancelled()+" "+state(e.getBlock())+tool(e.getPlayer())+" player="+e.getPlayer().getName());
        later(e.getPlayer(),e.getBlock(),"sample");
    }
    @EventHandler public void abort(BlockDamageAbortEvent e) {
        log("abort "+state(e.getBlock())+tool(e.getPlayer()));
    }
    @EventHandler(priority=EventPriority.HIGH) public void change(BlockBreakEvent e) {
        if(mode.equals("replace")) e.getBlock().setType(Material.STONE,false);
        if(mode.equals("revoke")) e.getPlayer().addAttachment(this,"shepherd.mine",false);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void veto(BlockBreakEvent e) {
        if(mode.equals("late")) e.setCancelled(true);
        if(mode.equals("nodrop")) e.setDropItems(false);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void vetoLoot(BlockDropItemEvent e) {
        if(mode.equals("vetoloot")) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void xp(org.bukkit.event.entity.EntitySpawnEvent e) {
        if(e.getEntity() instanceof org.bukkit.entity.ExperienceOrb orb && e.getLocation().getBlockX()==104)
            log("orb="+orb.getUniqueId()+" value="+orb.getExperience());
    }
    @EventHandler(priority=EventPriority.MONITOR) public void finish(BlockBreakEvent e) {
        log("break cancelled="+e.isCancelled()+" "+state(e.getBlock())+tool(e.getPlayer())+" player="+e.getPlayer().getName());
        var at=e.getBlock().getLocation();
        if(measureXp && at.getBlockX()==104) Bukkit.getRegionScheduler().runDelayed(this,at,task->{
            for(var orb:at.getWorld().getNearbyEntitiesByType(org.bukkit.entity.ExperienceOrb.class,at,3)) {
                log("xp="+orb.getExperience()+" uuid="+orb.getUniqueId());
                orb.remove();
            }
        },3);
        later(e.getPlayer(),e.getBlock(),"broken");
    }
    @EventHandler(priority=EventPriority.MONITOR) public void loot(org.bukkit.event.entity.ItemSpawnEvent e) {
        var stack=e.getEntity().getItemStack();
        var at=e.getLocation();
        if((at.getBlockX()==104 || at.getBlockX()==2152) && at.getBlockZ()==107 && at.getBlockY()==201)
            log("loot id="+AbstractItem.getFoundryId(stack)+" amount="+stack.getAmount()+" type="+stack.getType()+" x="+at.getBlockX());
    }
    @EventHandler(priority=EventPriority.MONITOR) public void damage(PlayerItemDamageEvent e) {
        log("damage="+e.getDamage()+" cancelled="+e.isCancelled()+tool(e.getPlayer())+" player="+e.getPlayer().getName());
    }
}
