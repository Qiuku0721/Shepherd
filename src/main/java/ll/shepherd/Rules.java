package ll.shepherd;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import java.util.concurrent.ThreadLocalRandom;

/** World settings apply only to generation. */
record Rules(int giveMax, int refreshSlots, int retries, Map<NamespacedKey,Ore> ores,
             Map<Material,List<Drop>> bonuses) {
    record Ore(double hardness, boolean silk, Range xp, List<Drop> drops, Map<String,Generation> generation,
               boolean natural, boolean retrogen) {
        boolean allows(String world, boolean retrofit) {
            var rule = generation.get(world);
            return (retrofit ? retrogen : natural) && rule != null && rule.enabled();
        }
    }
    record Range(int min, int max) {}
    record Generation(boolean enabled, Range y, Integer peakY, double chance, Range veins, Range size,
                      Set<Material> replace, int offset, int version) {
        private static List<Integer> pair(Range r) { return List.of(r.min,r.max); }
        Map<String,Object> save() {
            var fields = new LinkedHashMap<String,Object>(Map.of("enabled",enabled,"y",pair(y),"chance",chance,"veins",pair(veins),
                    "size",pair(size),"seed-offset",offset,"version",version,
                    "replace",replace.stream().map(m -> m.getKey().toString()).sorted().toList()));
            if (peakY != null) fields.put("peak-y",peakY);
            return fields;
        }
    }

    private static Range quantity(Object value, String path, int max) {
        if (value instanceof List<?>) return range(value,path,1,max);
        int n = integer(value,path,1,max);
        return new Range(n,n);
    }

    private static Generation generation(Object value,String path) {
        var f = Catalog.section(value,path,"enabled","y","peak-y","chance","veins","size","replace","seed-offset","version");
        var y = range(f.get("y"),path+".y",-2032,2031);
        // P02 height-only entries must never silently enable generation.
        if (f.size()==1) return new Generation(false,y,null,0,new Range(1,1),new Range(1,1),Set.of(Material.STONE),0,1);
        if (!(f.get("enabled") instanceof Boolean enabled))
            throw new IllegalArgumentException(path+".enabled requires true/false");
        var veins = quantity(f.get("veins"),path+".veins",256);
        var size = quantity(f.get("size"),path+".size",64);
        if (veins.max * size.max > 256) throw new IllegalArgumentException(path+" exceeds 256 blocks");
        if (!(f.get("replace") instanceof List<?> list) || list.isEmpty())
            throw new IllegalArgumentException(path+".replace requires nonempty rock list");
        var rocks = EnumSet.noneOf(Material.class);
        for (var entry : list) {
            var m = Material.matchMaterial(String.valueOf(entry));
            if (m==null || !m.getKey().toString().equals(entry) || !Set.of(Material.STONE,Material.DEEPSLATE,
                    Material.GRANITE,Material.ANDESITE,Material.DIORITE,Material.TUFF,Material.NETHERRACK,
                    Material.BASALT,Material.BLACKSTONE,Material.END_STONE).contains(m))
                throw new IllegalArgumentException(path+".replace invalid rock "+entry);
            rocks.add(m);
        }
        Integer peak = f.containsKey("peak-y") ? integer(f.get("peak-y"),path+".peak-y",y.min,y.max) : null;
        return new Generation(enabled,y,peak,number(f.get("chance"),path+".chance",0,1),veins,size,
                Set.copyOf(rocks),option(f,"seed-offset",path,0,Integer.MIN_VALUE,Integer.MAX_VALUE),
                option(f,"version",path,1,1,Integer.MAX_VALUE));
    }

    record Drop(NamespacedKey key, Material vanilla, double chance, int min, int max, int fortune, double increment) {
        double probability(int level) {
            return Math.min(1, chance + increment * Math.clamp(level, 0, 3));
        }

        ItemStack roll(Catalog catalog, int level) {
            var random = ThreadLocalRandom.current();
            if (random.nextDouble() >= probability(level)) return null;
            int count = random.nextInt(min, max + 1) + random.nextInt(fortune * Math.clamp(level, 0, 3) + 1);
            if (vanilla != null) return new ItemStack(vanilla, count);
            var item = catalog.items().get(key);
            return item != null && item.spec.enabled() ? item.createItemStack(count) : null;
        }

        Map<String,Object> save() {
            return Map.of("item", key.toString(), "chance", chance, "count", List.of(min, max),
                    "fortune-extra-max-per-level", fortune);
        }
    }

    static final Rules DEFAULT = new Rules(4096,18,1,Map.of(),Map.of());

    private static Map<?,?> child(Map<?,?> section, String key, String path, String... fields) {
        return section.containsKey(key) ? Catalog.section(section.get(key), path, fields) : Map.of();
    }

    private static int integer(Object value, String path, int low, int high) {
        if (value instanceof Integer i && i >= low && i <= high) return i;
        throw new IllegalArgumentException(path+" = "+value+", expected integer "+low+".."+high);
    }

    private static int option(Map<?,?> map, String name, String path, int fallback, int min, int max) {
        return map.containsKey(name) ? integer(map.get(name), path+"."+name, min, max) : fallback;
    }

    private static double number(Object value, String path, double min, double max) {
        if (value instanceof Number n && Double.isFinite(n.doubleValue())
                && n.doubleValue() >= min && n.doubleValue() <= max) return n.doubleValue();
        throw new IllegalArgumentException(path+" = "+value+", expected "+min+".."+max);
    }

    private static Range range(Object value, String path, int low, int high) {
        if (!(value instanceof List<?> pair) || pair.size()!=2)
            throw new IllegalArgumentException(path+" expected [min, max]");
        int min = integer(pair.getFirst(), path+"[0]", low, high);
        return new Range(min, integer(pair.getLast(), path+"[1]", min, high));
    }

    private static Map<Material,List<Drop>> bonuses(Object value, Map<NamespacedKey,Mineral> items) {
        if (!(value instanceof List<?> rows) || rows.size()>32)
            throw new IllegalArgumentException("bonus-drops expected list of at most 32 entries");
        var result = new EnumMap<Material,List<Drop>>(Material.class);
        for (int i=0; i<rows.size(); i++) {
            String path="bonus-drops["+i+"]";
            var row=Catalog.section(rows.get(i),path,"item","sources","fortune");
            String raw=String.valueOf(row.get("item"));
            var key=NamespacedKey.fromString(raw);
            var item=key==null ? null : items.get(key);
            if (item==null || !key.toString().equals(raw) || item.isBlockItem() || item.spec.premiumOnly())
                throw new IllegalArgumentException(path+".item expected registered non-block mineral eligible for drops");
            var fortune=child(row,"fortune",path+".fortune","chance-add-per-level","extra-max-per-level");
            int cap=item.spec.stack();
            int extra=option(fortune,"extra-max-per-level",path+".fortune",0,0,(cap-1)/3);
            double increment=fortune.containsKey("chance-add-per-level")
                    ? number(fortune.get("chance-add-per-level"),path+".fortune.chance-add-per-level",0,1) : 0;
            var sources=Catalog.section(row.get("sources"),path+".sources");
            if (sources.isEmpty()) throw new IllegalArgumentException(path+".sources empty");
            sources.forEach((name,valueAtSource)->{
                String source=path+".sources."+name;
                Material type=Material.matchMaterial((String)name);
                if (type==null || !OreIndex.vanillaOre(type) || !type.getKey().toString().equals(name))
                    throw new IllegalArgumentException(source+" expected vanilla ore");
                var entry=Catalog.section(valueAtSource,source,"chance","count");
                var count=quantity(entry.get("count"),source+".count",cap-3*extra);
                var table=result.computeIfAbsent(type,k->new ArrayList<>());
                if (table.stream().anyMatch(drop->drop.key.equals(key)))
                    throw new IllegalArgumentException(source+" duplicate reward "+key);
                table.add(new Drop(key,null,number(entry.get("chance"),source+".chance",0,1),
                        count.min,count.max,extra,increment));
            });
        }
        if (result.values().stream().mapToInt(List::size).sum()>32)
            throw new IllegalArgumentException("bonus-drops exceeds 32 source pairs");
        result.replaceAll((k,v)->List.copyOf(v));
        return Map.copyOf(result);
    }

    static Rules read(Map<?,?> root, Map<NamespacedKey, Mineral> items) {
        var limits = child(root,"limits","limits","give-max","refresh-slots-per-tick","reload-conflict-retries");
        var definitions = child(root,"ores","ores");
        var ores = new TreeMap<NamespacedKey,Ore>(Comparator.comparing(NamespacedKey::toString));
        for (var item : items.values()) {
            if (!item.isBlockItem()) continue;
            var id = item.getId();
            var path = "ores." + id.getKey();
            var ore = child(definitions,id.getKey(),path,"placement-item","mining","worlds","natural-generation","retrogen-enabled");
            if (definitions.containsKey(id.getKey()) && !id.toString().equals(ore.get("placement-item")))
                throw new IllegalArgumentException(path+".placement-item expected registered "+id);
            ores.put(id,readOre(id,ore,items));
        }
        for (var key : definitions.keySet()) {
            if (!key.toString().matches("[a-z0-9_-]+") || !ores.containsKey(new NamespacedKey("ll",(String)key)))
                throw new IllegalArgumentException("ores."+key+" requires a matching placeable item");
        }
        return new Rules(option(limits,"give-max","limits",4096,1,4096),
                option(limits,"refresh-slots-per-tick","limits",18,1,18),
                option(limits,"reload-conflict-retries","limits",1,0,1),Collections.unmodifiableMap(ores),
                bonuses(root.containsKey("bonus-drops") ? root.get("bonus-drops") : List.of(),items));
    }

    private static boolean toggle(Map<?,?> fields, String name, String path, boolean fallback) {
        if (!fields.containsKey(name)) return fallback;
        if (fields.get(name) instanceof Boolean value) return value;
        throw new IllegalArgumentException(path+"."+name+" expected boolean");
    }

    boolean hasGeneration(Catalog catalog, String world, NamespacedKey filter) {
        return ores.entrySet().stream().anyMatch(e -> (filter == null || filter.equals(e.getKey()))
                && e.getValue().allows(world,true) && catalog.items().get(e.getKey()).spec.enabled());
    }

    private static Ore readOre(NamespacedKey id, Map<?,?> ore, Map<NamespacedKey,Mineral> items) {
        String pathPrefix = "ores."+id.getKey();
        String miningPath = pathPrefix+".mining";
        var settings = new TreeMap<String, Generation>();
        child(ore,"worlds",pathPrefix+".worlds").forEach((key,value)->{
            String world = (String)key;
            String path = pathPrefix+".worlds."+world;
            if (world.isBlank()) throw new IllegalArgumentException(path+" blank world");
            settings.put(world,generation(value,path));
        });
        var mining = child(ore,"mining",miningPath,"hardness","silk-touch","xp","drops");
        double hardness = mining.containsKey("hardness")
                ? number(mining.get("hardness"),miningPath+".hardness",0.1,100) : 3;
        if (mining.containsKey("silk-touch") && !(mining.get("silk-touch") instanceof Boolean))
            throw new IllegalArgumentException(miningPath+".silk-touch expected boolean");
        var drops = new ArrayList<Drop>();
        if (!mining.containsKey("drops")) {
            // Legacy configurations omitted drops for <mineral>_ore.
            String name=id.getKey();
            if (name.endsWith("_ore") && name.length()>4) {
                var raw=new NamespacedKey("ll",name.substring(0,name.length()-4));
                if (items.containsKey(raw) && !items.get(raw).isBlockItem() && !items.get(raw).spec.premiumOnly())
                    drops.add(new Drop(raw,null,1,1,1,0,0));
            }
        } else {
            if (!(mining.get("drops") instanceof List<?> list) || list.size()>32)
                throw new IllegalArgumentException(miningPath+".drops expected list of at most 32 drops");
            for(int i=0;i<list.size();i++) {
                String path=miningPath+".drops["+i+"]";
                var row=Catalog.section(list.get(i),path,"item","chance","count","fortune-extra-max-per-level");
                String raw=String.valueOf(row.get("item"));
                var key=NamespacedKey.fromString(raw);
                if(key==null || !key.toString().equals(raw))
                    throw new IllegalArgumentException(path+".item requires full ID");
                var item=items.get(key);
                Material vanilla=key.getNamespace().equals("minecraft") ? Material.matchMaterial(raw) : null;
                if ((item==null && (vanilla==null || !vanilla.isItem() || vanilla.isAir()
                        || !vanilla.getKey().equals(key))) || (item!=null && item.isBlockItem()))
                    throw new IllegalArgumentException(path+".item unknown or placeable mineral "+raw);
                if (item != null && item.spec.premiumOnly())
                    throw new IllegalArgumentException(path+".item is premium-only: "+raw);
                int cap=item==null ? vanilla.getMaxStackSize() : item.spec.stack();
                int fortune=option(row,"fortune-extra-max-per-level",path,0,0,(cap-1)/3);
                int available=cap-3*fortune;
                Object count=row.containsKey("count") ? row.get("count") : 1;
                Range amounts;
                if (count instanceof List<?>) amounts=range(count,path+".count",1,available);
                else {
                    int amount=integer(count,path+".count",1,available);
                    amounts=new Range(amount,amount);
                }
                double chance=number(row.get("chance"),path+".chance",0,1);
                drops.add(new Drop(key,vanilla,chance,amounts.min,amounts.max,fortune,0));
            }
        }
        var xp=new Range(0,2);
        if (mining.containsKey("xp")) {
            var value=mining.get("xp");
            if (value instanceof List<?>) xp=range(value,miningPath+".xp",0,32767);
            else {
                int fixed=integer(value,miningPath+".xp",0,32767);
                xp=new Range(fixed,fixed);
            }
        }
        // Legacy rules enabled both entry points through the per-world switch.
        boolean legacy = !ore.containsKey("natural-generation") && !ore.containsKey("retrogen-enabled")
                && settings.values().stream().anyMatch(Generation::enabled);
        return new Ore(hardness,!Boolean.FALSE.equals(mining.get("silk-touch")),xp,
                List.copyOf(drops),Map.copyOf(settings),
                toggle(ore,"natural-generation",pathPrefix,legacy), toggle(ore,"retrogen-enabled",pathPrefix,legacy));
    }

    void validate(Map<String,Range> worlds) {
        var totals = new HashMap<String,Integer>();
        ores.forEach((id,ore)->ore.generation.forEach((name,g)->{
            String pathPrefix="ores."+id.getKey();
            if (g.enabled && (ore.natural || ore.retrogen) && totals.merge(name,g.veins.max*g.size.max,Integer::sum)>256)
                throw new IllegalArgumentException("ores combined generation exceeds 256 blocks in "+name);
            var range=g.y;
            var bounds=worlds.get(name);
            if (bounds!=null && (range.min<bounds.min || range.max>bounds.max))
                throw new IllegalArgumentException(pathPrefix+".worlds."+name+".y = "+range+
                        " expected "+bounds.min+".."+bounds.max);
        }));
    }

    void save(Map<String,Object> root) {
        root.put("limits",Map.of("give-max",giveMax,"refresh-slots-per-tick",refreshSlots,
                "reload-conflict-retries",retries));
        var saved=new ArrayList<Map<String,Object>>();
        new TreeMap<>(bonuses).forEach((type,table)->table.forEach(drop->{
            var source=Map.of("chance",drop.chance,"count",List.of(drop.min,drop.max));
            saved.add(Map.of("item",drop.key.toString(),"sources",Map.of(type.getKey().toString(),source),
                    "fortune",Map.of("chance-add-per-level",drop.increment,"extra-max-per-level",drop.fortune)));
        }));
        root.put("bonus-drops",saved);
        var definitions=new TreeMap<String,Object>();
        ores.forEach((id,ore)->{
            var worlds=new TreeMap<String,Object>();
            ore.generation.forEach((key,g)->worlds.put(key,g.save()));
            definitions.put(id.getKey(),Map.of("placement-item",id.toString(),"worlds",worlds,
                    "natural-generation",ore.natural,"retrogen-enabled",ore.retrogen,
                    "mining",Map.of("hardness",ore.hardness,"xp",List.of(ore.xp.min,ore.xp.max),
                            "silk-touch",ore.silk,"drops",ore.drops.stream().map(Drop::save).toList())));
        });
        if (!definitions.isEmpty()) root.put("ores",definitions);
    }
}
