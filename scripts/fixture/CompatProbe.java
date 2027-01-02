import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.item.AbstractItem;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.*;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.List;
import java.util.Set;

final class CompatProbe implements Listener {
    private final JavaPlugin plugin;
    private static final NamespacedKey SCHEMA=new NamespacedKey("ll","schema");
    private static final NamespacedKey OTHER=new NamespacedKey("probe","keep");
    private static final Material RAW=Material.PRISMARINE_CRYSTALS;
    private static final Component NAME=Component.text("renamed");
    private Villager villager;
    private static final NamespacedKey FOREIGN=new NamespacedKey("probe","other");
    private final AbstractItem other=new AbstractItem(FOREIGN,RAW,"other") {};
    private void checkRegistry(boolean added) {
        var manager=FoundryAPI.getRegistryManager();
        var registry=manager.getRegistry(FoundryRegistries.ITEMS);
        var ids=registry.keys().stream().filter(k->k.getNamespace().equals("ll"))
            .map(NamespacedKey::getKey).collect(java.util.stream.Collectors.toSet());
        var expected=new java.util.HashSet<>(Set.of("malachite","malachite_ore","lignite"));
        if(added) expected.add("sulfur");
        require(ids.equals(expected),"unexpected ids "+ids);
        require(registry.get(FOREIGN).orElseThrow()==other,"foreign overwritten");
        require(manager.getRegistry(FoundryRegistries.BLOCKS).keys().stream()
            .filter(k->k.getNamespace().equals("ll")).toList().equals(List.of(new NamespacedKey("ll","malachite_ore"))),"foreign block");
        log("registry OK "+ids);
    }
    void foreign() {
        FoundryAPI.getRegistryManager().reload("probe",editor->editor.set(FoundryRegistries.ITEMS,java.util.Map.of(FOREIGN,other)));
        log("foreign revision changed");
    }
    private boolean guardedAuto, normalAuto, guardedFuel, guardedTrade, guardedSmelt, normalSmelt;
    CompatProbe(JavaPlugin plugin) { this.plugin=plugin; }
    private void log(String msg) { plugin.getLogger().info("COMPAT "+msg); }
    private static void require(boolean ok,String why) { if(!ok) throw new AssertionError(why); }
    private static AbstractItem item(String id) {
        return (AbstractItem)FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS)
                .get(new NamespacedKey("ll",id)).orElseThrow();
    }
    private static ItemStack sample() {
        var stack=item("malachite").createItemStack(64);
        stack.editMeta(m->{
            m.displayName(NAME);
            m.addEnchant(Enchantment.UNBREAKING,2,true);
            m.getPersistentDataContainer().set(OTHER,PersistentDataType.STRING,"foreign");
        });
        return stack;
    }
    private static void check(ItemStack stack) {
        require(stack!=null && item("malachite").matches(stack) && !item("lignite").matches(stack),"id");
        var meta=stack.getItemMeta();
        require(stack.getAmount()==64 && stack.getEnchantmentLevel(Enchantment.UNBREAKING)==2,"count or enchant");
        require(meta.hasDisplayName() && PlainTextComponentSerializer.plainText().serialize(meta.displayName()).equals("renamed"),"rename "+meta.displayName());
        require("foreign".equals(meta.getPersistentDataContainer().get(OTHER,PersistentDataType.STRING)),"PDC");
        require(new NamespacedKey("ll","lignite").equals(meta.getItemModel()),"model "+meta.getItemModel());
        require(PlainTextComponentSerializer.plainText().serialize(meta.itemName()).equals("Revised"),"item name "+meta.itemName());
        require(meta.hasLore() && PlainTextComponentSerializer.plainText().serialize(meta.lore().getFirst()).equals("new lore"),"lore "+meta.lore());
    }
    private Inventory chest(Player p) {
        var block=p.getWorld().getBlockAt(106,200,104);
        if(block.getType()==Material.AIR) block.setType(Material.CHEST);
        return ((Chest)block.getState()).getInventory();
    }
    private static ItemStack tagged(Material type) {
        var stack=new ItemStack(type);
        stack.editMeta(m->{
            m.getPersistentDataContainer().set(AbstractItem.ITEM_ID_KEY,PersistentDataType.STRING,"ll:lignite");
            m.getPersistentDataContainer().set(SCHEMA,PersistentDataType.INTEGER,2);
        });
        return stack;
    }
    private static ItemStack[] recipe(boolean custom) {
        var grid=new ItemStack[9];
        for(int i=0;i<9;i++) grid[i]=new ItemStack(i%2==0 && i!=4 ? Material.PRISMARINE_SHARD : RAW);
        if(custom) grid[4]=item("malachite").createItemStack(1);
        return grid;
    }
    private boolean customCraftEvent;
    private void machines(Player p) {
        customCraftEvent = guardedAuto = normalAuto = guardedFuel = guardedSmelt = normalSmelt = false;
        var w=p.getWorld();
        for(int x:new int[]{101,107}){
            boolean custom=x==101;
            w.getBlockAt(x,201,102).setType(Material.AIR);
            var c=w.getBlockAt(x,200,102);
            c.setType(Material.AIR);
            c.setType(Material.CRAFTER);
            ((Crafter)c.getState()).getInventory().setContents(recipe(custom));
            var f=w.getBlockAt(x,200,106);
            f.setType(Material.AIR);
            f.setType(Material.FURNACE);
            var inv=((Furnace)f.getState()).getInventory();
            inv.setSmelting(new ItemStack(Material.COBBLESTONE));
            inv.setFuel(custom?tagged(Material.CHARCOAL):new ItemStack(Material.CHARCOAL));
            var second=w.getBlockAt(x,200,108);
            second.setType(Material.AIR);
            second.setType(Material.FURNACE);
            var smelting=((Furnace)second.getState()).getInventory();
            smelting.setSmelting(custom?tagged(Material.RAW_COPPER):new ItemStack(Material.RAW_COPPER));
            smelting.setFuel(new ItemStack(Material.COAL));
            w.getBlockAt(x,201,102).setType(Material.REDSTONE_BLOCK);
        }
        p.getScheduler().runDelayed(plugin,t->{
            // CE may reject a vanilla match before Bukkit fires CrafterCraftEvent.
            boolean rejectedEarly = !customCraftEvent && Bukkit.getPluginManager().isPluginEnabled("CraftEngine");
            require((guardedAuto || rejectedEarly) && normalAuto && guardedFuel,
                    "machine events "+guardedAuto+" "+normalAuto+" "+guardedFuel);
            for(int x:new int[]{101,107}) {
                boolean custom=x==101;
                var matrix=((Crafter)w.getBlockAt(x,200,102).getState()).getInventory();
                require((matrix.getItem(4)!=null)==custom,"crafter consumed "+x);
                if (custom) require(java.util.Arrays.equals(matrix.getContents(), recipe(true)),
                        "protected crafter inputs changed");
                else require(matrix.isEmpty(), "vanilla crafter inputs remain");
                var inv=((Furnace)w.getBlockAt(x,200,106).getState()).getInventory();
                require((inv.getFuel()!=null)==custom,"fuel consumed "+x);
            }
            require(guardedSmelt && normalSmelt,"real smelt events");
            var protectedInput=((Furnace)w.getBlockAt(101,200,108).getState()).getInventory();
            var ordinary=((Furnace)w.getBlockAt(107,200,108).getState()).getInventory();
            require(protectedInput.getSmelting()!=null && protectedInput.getResult()==null,"protected smelt result");
            require(ordinary.getSmelting()==null && ordinary.getResult().getType()==Material.COPPER_INGOT,"ordinary smelt result");
            log("machines OK crafter, fuel and completed smelting with vanilla controls early="+rejectedEarly);
        },null,225);
    }
    @EventHandler(priority=EventPriority.MONITOR) public void auto(CrafterCraftEvent e) {
        if (e.getBlock().getX()==101) {
            customCraftEvent=true;
            guardedAuto=e.isCancelled();
        }
        if (e.getBlock().getX()==107) normalAuto=!e.isCancelled();
    }
    @EventHandler(priority=EventPriority.MONITOR) public void smelt(FurnaceSmeltEvent e) {
        if (e.getBlock().getZ()!=108) return;
        if (e.getBlock().getX()==101) guardedSmelt=e.isCancelled();
        if (e.getBlock().getX()==107) normalSmelt=!e.isCancelled();
    }
    @EventHandler(priority=EventPriority.MONITOR) public void burn(FurnaceBurnEvent e) {
        if(e.getBlock().getX()==101) guardedFuel=e.isCancelled();
    }
    @EventHandler(priority=EventPriority.MONITOR) public void merchant(InventoryClickEvent e) {
        if(e.getRawSlot()==2 && e.getView().getTopInventory() instanceof MerchantInventory) {
            guardedTrade=e.isCancelled();
            log("trade clicked cancelled="+guardedTrade);
        }
    }
    private void trade(Player p,boolean custom) {
        p.closeInventory();
        if(villager!=null) villager.remove();
        villager=p.getWorld().spawn(new Location(p.getWorld(),105.5,200,105.5),Villager.class,v->{
            v.setAI(false);
            v.setProfession(Villager.Profession.FARMER);
        });
        var offer=new MerchantRecipe(new ItemStack(Material.EMERALD),8);
        offer.addIngredient(new ItemStack(RAW));
        villager.setRecipes(List.of(offer));
        var view=p.openMerchant(villager,true);
        var inv=(MerchantInventory)view.getTopInventory();
        inv.setItem(0,custom?item("malachite").createItemStack(1):new ItemStack(RAW));
        log("merchant open custom="+custom+" output="+inv.getItem(2));
    }
    boolean handle(String action) {
        if(action.equals("bump")) { foreign(); return true; }
        if(!Set.of("seed","verify","chest","craft","auto","trade","normaltrade","paid","normalpaid","version").contains(action)) return false;
        var player=Bukkit.getPlayerExact("ProbeBot");
        if(player==null) throw new IllegalStateException("ProbeBot required");
        player.getScheduler().run(plugin,t->{
            var p=player;
            if(!Bukkit.isOwnedByCurrentRegion(p.getWorld(),6,6)) throw new IllegalStateException("not on platform");
            var inv=p.getInventory();
            switch(action) {
                case "seed" -> {
                    foreign();
                    checkRegistry(false);
                    inv.setItem(12,sample());
                    inv.setItem(13,item("lignite").createItemStack(5));
                    inv.setItem(14,new ItemStack(RAW,7));
                    var future=sample();
                    future.editMeta(m->m.getPersistentDataContainer().set(SCHEMA,PersistentDataType.INTEGER,99));
                    inv.setItem(15,future);
                    chest(p).setItem(25,sample());
                    log("seed OK");
                }
                case "verify" -> {
                    if(!FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.ITEMS).contains(FOREIGN)) foreign();
                    checkRegistry(true);
                    check(inv.getItem(12));
                    require(item("lignite").matches(inv.getItem(13)) && inv.getItem(13).getAmount()==5,"disabled");
                    require(inv.getItem(14).equals(new ItemStack(RAW,7)),"plain");
                    var future=inv.getItem(15);
                    require(!item("malachite").matches(future) && future.getItemMeta().getItemModel().getKey().equals("malachite"),"future");
                    require(!item("lignite").matches(tagged(Material.CHARCOAL)),"carrier");
                    log("identity OK");
                }
                case "chest" -> {
                    var box=chest(p);
                    require(box.getItem(25).getItemMeta().getItemModel().getKey().equals("malachite"),"premature refresh");
                    p.openInventory(box);
                    p.getScheduler().runDelayed(plugin,task->{
                        check(box.getItem(25));
                        inv.setItem(16,box.getItem(25));
                        box.clear(25);
                        p.closeInventory();
                        check(inv.getItem(16));
                        log("chest OK");
                    },null,22);
                }
                case "craft" -> {
                    var grid=(CraftingInventory)p.openWorkbench(null,true).getTopInventory();
                    grid.setMatrix(recipe(false));
                    require(grid.getResult()!=null && grid.getResult().getType()==Material.SEA_LANTERN,"normal recipe");
                    grid.setMatrix(recipe(true));
                    require(grid.getResult()==null || grid.getResult().isEmpty(),"mineral recipe");
                    grid.clear();
                    p.closeInventory();
                    log("craft OK");
                }
                case "auto" -> machines(p);
                case "trade","normaltrade" -> trade(p,action.equals("trade"));
                case "paid","normalpaid" -> {
                    boolean protectedInput=action.equals("paid");
                    var merchant=(MerchantInventory)p.getOpenInventory().getTopInventory();
                    require(guardedTrade==protectedInput && (merchant.getItem(0)!=null)==protectedInput,"trade input");
                    require((villager.getRecipe(0).getUses()==0)==protectedInput,"trade count");
                    merchant.clear();
                    p.closeInventory();
                    villager.remove();
                    villager=null;
                    log(action+" OK");
                }
                case "version" -> log("version name="+item("malachite").getDisplayName()+" hardness="+
                        FoundryAPI.getRegistryManager().getRegistry(FoundryRegistries.BLOCKS)
                        .get(new NamespacedKey("ll","malachite_ore")).orElseThrow().getHardness());
            }
        },null);
        return true;
    }
}
