package ll.shepherd;

import cn.epicmc.foundry.api.block.AbstractBlock;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

record Catalog(Map<NamespacedKey, Mineral> items, Map<NamespacedKey, AbstractBlock> blocks, Rules rules) {
    static final ll.itemapi.ItemService SERVICE = ll.itemapi.Items.server();
    static final Catalog EMPTY = new Catalog(Map.of(), Map.of(), Rules.DEFAULT);

    record Spec(Material carrier, String name, List<String> lore, int stack,
                NamespacedKey model, NamespacedKey places, boolean enabled, boolean premiumOnly) {
        Spec disabled() { return new Spec(carrier, name, lore, stack, model, places, false, premiumOnly); }
    }

    private static void require(boolean ok, String path) {
        if (!ok) throw new IllegalArgumentException(path);
    }

    static Map<?, ?> section(Object value, String path, String... fields) {
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException(path + " requires mapping");
        for (var key : map.keySet()) {
            require(key instanceof String && (fields.length == 0 || List.of(fields).contains(key)),
                    path + "." + key + " unknown field");
        }
        return map;
    }

    private static Spec read(NamespacedKey id, Object value) {
        String path = "items." + id.getKey();
        var entry = section(value, path, "carrier", "name", "lore", "stack", "model", "places", "enabled", "premium-only");
        boolean ore = entry.containsKey("places");
        require(!entry.containsKey("premium-only") || entry.get("premium-only") instanceof Boolean,
                path + ".premium-only expected boolean");
        boolean premium = Boolean.TRUE.equals(entry.get("premium-only"));
        require(!premium || !ore, path + ".premium-only requires a non-placeable item");
        Material material = ore ? Material.BROWN_MUSHROOM_BLOCK : Material.PRISMARINE_CRYSTALS;
        require(material.getKey().toString().equals(entry.get("carrier")),
                path + ".carrier expected " + material.getKey() + " (migration required)");
        require(!ore || id.toString().equals(entry.get("places")),
                path + ".places invalid placement target");
        require(entry.get("name") instanceof String name && !name.isBlank(), path + ".name expected text");
        Object lines = entry.containsKey("lore") ? entry.get("lore") : List.of();
        require(lines instanceof List<?> list && list.stream().allMatch(String.class::isInstance),
                path + ".lore expected string list");
        Object stack = entry.containsKey("stack") ? entry.get("stack") : 64;
        require(stack instanceof Integer count && count >= 1 && count <= 64, path + ".stack expected 1..64");
        require(!entry.containsKey("enabled") || entry.get("enabled") instanceof Boolean, path + ".enabled expected boolean");
        require(entry.get("model") instanceof String key && key.matches("ll:[a-z0-9_-]+") && !key.matches(".*_crack_[0-9]+"), path + ".model expected ll:<model_name>");
        return new Spec(material, (String) entry.get("name"), ((List<?>) lines).stream().map(String.class::cast).toList(),
                (int) stack, NamespacedKey.fromString((String) entry.get("model")), ore ? id : null,
                !Boolean.FALSE.equals(entry.get("enabled")), premium);
    }

    static Catalog parse(String source, Catalog previous, MineralContent content) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setCodePointLimit(512 * 1024);
        options.setNestingDepthLimit(20);
        var yaml = new Yaml(new SafeConstructor(options));
        var root = section(yaml.load(source), "config", "schema", "namespace", "items", "limits", "ores", "bonus-drops");
        require(Integer.valueOf(2).equals(root.get("schema")) && "ll".equals(root.get("namespace")),
                "Expected schema: 2 and namespace: ll");
        var definitions = section(root.get("items"), "items");
        Map<NamespacedKey, Spec> specs = new TreeMap<>(Comparator.comparing(NamespacedKey::toString));
        previous.items.forEach((id, item) -> specs.put(id, item.spec.disabled()));
        definitions.forEach((key, value) -> {
            require(key.toString().matches("[a-z0-9_-]+"), "items." + key + " invalid mineral ID");
            var id = new NamespacedKey("ll", (String) key);
            var spec = read(id, content.definition(id, value));
            var old = specs.put(id, spec);
            require(old == null || old.carrier() == spec.carrier(), "items." + key + ".carrier migration required");
        });
        Map<NamespacedKey, Mineral> items = new HashMap<>();
        Map<NamespacedKey, AbstractBlock> blocks = new HashMap<>();
        specs.forEach((id, spec) -> {
            var item = new Mineral(id, spec, content);
            if (spec.enabled()) item.createItemStack(1);
            items.put(id, item);
        });
        var rules = Rules.read(root,items);
        specs.forEach((id,spec) -> {
            if (spec.places() != null) blocks.put(id, new AbstractBlock(id, spec.carrier(), spec.name(),
                    (float) rules.ores().get(id).hardness(), 6) {});
        });
        return new Catalog(Map.copyOf(items), Map.copyOf(blocks), rules);
    }

    String snapshot() {
        var entries = new TreeMap<String, Object>();
        items.forEach((id, item) -> {
            var s = item.spec;
            var row = new LinkedHashMap<String, Object>();
            row.put("carrier", s.carrier().getKey().toString());
            row.put("name", s.name());
            row.put("lore", new ArrayList<>(s.lore()));
            row.put("stack", s.stack());
            row.put("model", s.model().toString());
            row.put("enabled", s.enabled());
            if (s.premiumOnly()) row.put("premium-only", true);
            if (s.places() != null) row.put("places", s.places().toString());
            entries.put(id.getKey(), row);
        });
        var root = new LinkedHashMap<String,Object>();
        root.put("schema",2);
        root.put("namespace","ll");
        root.put("items",entries);
        rules.save(root);
        return new Yaml().dump(root);
    }

    String changes(Catalog previous) {
        var changes = new TreeMap<String, String>();
        items.forEach((id, item) -> {
            var old = previous.items.get(id);
            if (old == null || !old.spec.equals(item.spec)) {
                changes.put(id.toString(), !item.spec.enabled() ? "disabled" : old == null ? "added" : "updated");
            }
        });
        if (!rules.equals(previous.rules)) changes.put("rules","updated");
        return "changes=" + changes + " models=" + items.values().stream()
                .filter(i -> i.spec.enabled()).map(i -> i.spec.model().toString()).distinct().sorted().toList();
    }
}
