package ll.shepherd;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Immutable for a server session. Only the trusted LL-Content release supplies samples. */
record MineralContent(Map<NamespacedKey, ItemStack> samples, Map<String, Set<String>> recipes,
                      Map<String, Label> labels) {
    private static final MineralContent LEGACY = new MineralContent(Map.of(), Map.of(), Map.of());
    record Label(String name, List<String> lore) {}
    private record Bundle(String sha256, Map<String,String> samples, Map<String,Set<String>> recipes,
                          Map<String,Label> labels) {}

    // In CE mode Shepherd owns only gameplay policy. Keep legacy config fields readable for rollback.
    Object definition(NamespacedKey id, Object value) {
        var sample = samples.get(id);
        if (sample == null) return value;
        var policy = Catalog.section(value, "items." + id.getKey(), "enabled", "places", "premium-only",
                "carrier", "stack", "model", "name", "lore");
        var row = new HashMap<Object,Object>(policy);
        var label = labels.get(id.toString());
        row.put("name", label.name());
        row.put("lore", label.lore());
        row.put("model", sample.getItemMeta().getItemModel().toString());
        row.put("stack", sample.getMaxStackSize());
        row.put("carrier", sample.getType().getKey().toString());
        return row;
    }

    static MineralContent load(Plugin engine) throws IOException {
        if (engine == null) return LEGACY;
        var dir = engine.getDataFolder().toPath().resolve("resources/shepherd");
        if (Files.notExists(dir)) return LEGACY;
        if (!engine.isEnabled() || !engine.getPluginMeta().getVersion().equals("26.12.3"))
            throw new IOException("Expected enabled CraftEngine 26.12.3 for Shepherd content");
        var path = dir.resolve("bridge.json");
        if (Files.size(path) > 4 * 1024 * 1024) throw new IOException("Oversized mineral bundle");
        var bundle = new Gson().fromJson(Files.readString(path), Bundle.class);
        try {
            var yaml = Files.readAllBytes(dir.resolve("configuration/minerals.yml"));
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(yaml));
            if (!digest.equals(bundle.sha256)) throw new IOException("Mismatched CraftEngine mineral definitions");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        var samples = new HashMap<NamespacedKey, ItemStack>();
        for (var entry : bundle.samples.entrySet()) {
            var key = entry.getKey();
            if (!key.matches("ll:[a-z0-9_-]+")) throw new IOException("Invalid mineral key " + key);
            var stack = ItemStack.deserializeBytes(Base64.getDecoder().decode(entry.getValue()));
            if (!key.equals(Mineral.taggedId(stack)) || stack.getAmount() != 1
                    || !NamespacedKey.fromString(key).equals(stack.getItemMeta().getItemModel()))
                throw new IOException("Invalid CE sample " + key);
            samples.put(NamespacedKey.fromString(key), stack);
        }
        if (samples.isEmpty() || !bundle.samples.keySet().equals(bundle.labels.keySet()))
            throw new IOException("Incomplete mineral bundle");
        var recipes = new HashMap<String, Set<String>>();
        for (var entry : bundle.recipes.entrySet()) {
            if (!entry.getKey().matches("ll(?:_[a-z][a-z0-9_]*)?:[a-z0-9_/-]+")
                    || !bundle.samples.keySet().containsAll(entry.getValue()))
                throw new IOException("Invalid mineral recipe " + entry.getKey());
            recipes.put(entry.getKey(), Set.copyOf(entry.getValue()));
        }
        return new MineralContent(Map.copyOf(samples), Map.copyOf(recipes), Map.copyOf(bundle.labels));
    }
}
