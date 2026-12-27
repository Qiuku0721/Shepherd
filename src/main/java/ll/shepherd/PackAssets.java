package ll.shepherd;

import com.google.gson.Gson;
import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

final class PackAssets {
    private static final String MODEL = "assets/ll/models/item/", TEXTURE = "assets/ll/textures/item/";
    private static final Gson JSON = new Gson();
    private final Map<String, byte[]> files = new TreeMap<>();
    private final Path dir;

    PackAssets(Path dir) { this.dir = dir; }

    static Map<?, ?> mapping(Path path, String... keys) throws IOException {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setCodePointLimit(65536);
        return Catalog.section(new Yaml(new SafeConstructor(options)).load(Files.readString(path)), path.toString(), keys);
    }

    static Map<String,Boolean> models(Catalog catalog) {
        var models = new TreeMap<String,Boolean>();
        for (var item : catalog.items().values()) {
            String id = item.spec.model().getKey();
            Boolean cube = models.putIfAbsent(id,item.isBlockItem());
            if (cube!=null && cube!=item.isBlockItem())
                throw new IllegalArgumentException("Conflicting item and block shapes for ll:"+id);
        }
        return models;
    }

    void validate(Catalog catalog) throws IOException {
        for (var id : models(catalog).keySet()) {
            if (!Files.isRegularFile(dir.resolve(id+".png")))
                throw new IOException("ll:"+id+".model missing "+id+".png");
        }
    }

    private byte[] texture(String name) throws IOException {
        Path file = dir.resolve(name);
        if (Files.size(file) > 1048576) throw new IOException(file + " exceeds 1 MiB");
        byte[] data = Files.readAllBytes(file);
        try (var input = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            try {
                reader.setInput(input);
                int size = reader.getWidth(0);
                if (size < 16 || size > 512 || Integer.bitCount(size) != 1 || reader.getHeight(0) != size)
                    throw new IOException("expected square power of two, 16..512");
                reader.read(0);
            } finally { reader.dispose(); }
        } catch (Exception e) { throw new IOException(file + ": " + e.getMessage(), e); }
        return data;
    }

    private static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            var sorted = new TreeMap<String, Object>();
            map.forEach((k, v) -> sorted.put(k.toString(), canonical(v)));
            return sorted;
        }
        if (value instanceof List<?> list) return list.stream().map(PackAssets::canonical).toList();
        return value;
    }

    private void json(String path, Object value) {
        files.put(path, JSON.toJson(canonical(value)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private Map<String, String> model(String id, boolean cube) throws IOException {
        String key = "ll:item/" + id;
        if (!files.containsKey(MODEL + id + ".json")) {
            files.put(TEXTURE + id + ".png", texture(id + ".png"));
            json(MODEL + id + ".json", Map.of("parent", cube ? "minecraft:block/cube_all" : "minecraft:item/generated",
                    "textures", Map.of(cube ? "all" : "layer0", key)));
        }
        return Map.of("type", "minecraft:model", "model", key);
    }

    private void base(int version) throws IOException {
        var manifest = mapping(dir.resolve("base.json"), "version", "files");
        if (!Integer.valueOf(version).equals(manifest.get("version"))) throw new IOException("base.json version expected " + version);
        var paths = Catalog.section(manifest.get("files"), "base.json.files");
        var remaining = new HashSet<>(paths.keySet());
        for (var path : paths.keySet()) {
            String model = (String)path;
            if (!model.startsWith(MODEL) || !model.endsWith(".json")) continue;
            String id = model.substring(MODEL.length(),model.length()-5);
            String png = TEXTURE + id + ".png";
            if (!id.matches("[a-z0-9_-]+") || id.matches(".*_crack_[0-9]+")
                    || !(id+".json").equals(paths.get(model)) || !(id+".png").equals(paths.get(png)))
                throw new IOException("base.json conflicts with generated "+model);
            var file = dir.resolve(id+".json");
            var definition = mapping(file,"parent","textures");
            if (!"minecraft:item/generated".equals(definition.get("parent"))
                    || !Map.of("layer0","ll:item/"+id).equals(definition.get("textures")))
                throw new IOException(file+" expected generated model with ll:item/"+id);
            json(model,definition);
            files.put(png,texture(id+".png"));
            remaining.remove(model);
            remaining.remove(png);
        }
        if (!remaining.isEmpty()) throw new IOException("Unexpected base files "+remaining);
    }

    byte[] build(int version, Catalog catalog) throws IOException {
        base(version);
        json("pack.mcmeta", Map.of("pack", Map.of("description", "Shepherd / ll", "min_format", List.of(75,0),
                "max_format", List.of(75,0))));
        for (var entry : models(catalog).entrySet()) {
            String id = entry.getKey();
            boolean cube = entry.getValue();
            if (cube && files.containsKey(MODEL+id+".json"))
                throw new IOException("base.json conflicts with generated cube "+id);
            Object view = model(id, cube);
            boolean cracks = false;
            for (int i=1; cube && i<=10; i++)
                cracks |= Files.exists(dir.resolve(id+"_crack_"+i+".png"));
            if (cracks) {
                var entries = new ArrayList<>();
                for (int i = 1; i <= 10; i++)
                    entries.add(Map.of("threshold", i, "model", model(id + "_crack_" + i, true)));
                view = Map.of("type", "minecraft:range_dispatch", "property", "minecraft:custom_model_data",
                        "index", 0, "entries", entries, "fallback", view);
            }
            json("assets/ll/items/" + id + ".json", Map.of("model", view));
        }
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer)) {
            for (var file : files.entrySet()) {
                var entry = new ZipEntry(file.getKey());
                entry.setTimeLocal(LocalDateTime.of(2000,1,1,0,0));
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}
