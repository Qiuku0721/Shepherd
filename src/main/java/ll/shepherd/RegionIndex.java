package ll.shepherd;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Sparse Anvil location index. Read only the first sector, never chunk bodies or NBT. */
final class RegionIndex {
    record Pos(int x, int z) {}
    private static final Pattern NAME = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private final Map<Pos, BitSet> regions = new TreeMap<>(Comparator.comparingInt(Pos::z).thenComparingInt(Pos::x));
    private long size;

    void add(int x, int z) {
        var bits = regions.computeIfAbsent(new Pos(x >> 5, z >> 5), k -> new BitSet(1024));
        int slot = (z & 31) * 32 + (x & 31);
        if (!bits.get(slot)) {
            bits.set(slot);
            size++;
        }
    }

    void read(Path directory, BooleanSupplier cancelled) throws IOException {
        byte[] header = new byte[4096];
        try (var files = Files.newDirectoryStream(directory, "r.*.*.mca")) {
            for (var path : files) {
                if (cancelled.getAsBoolean()) return;
                var match = NAME.matcher(path.getFileName().toString());
                if (!match.matches()) continue;
                int x = Math.multiplyExact(Integer.parseInt(match.group(1)), 32);
                int z = Math.multiplyExact(Integer.parseInt(match.group(2)), 32);
                try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                    if (in.readNBytes(header, 0, header.length) != header.length)
                        throw new EOFException("Truncated location table: " + path);
                }
                for (int i = 0; i < 1024; i++) {
                    int p = i * 4;
                    if ((header[p] | header[p+1] | header[p+2] | header[p+3]) == 0) continue;
                    if (header[p+3] == 0 || (header[p] == 0 && header[p+1] == 0 && (header[p+2] & 255) < 2))
                        throw new IOException("Invalid location in " + path + " slot " + i);
                    add(x + i % 32, z + i / 32);
                }
            }
        }
    }

    long size() { return size; }

    // Iterate only occupied slots, keeping adjacent requests in the same region file.
    Iterator<Pos> positions() {
        return regions.entrySet().stream().flatMap(e -> e.getValue().stream().mapToObj(i ->
                new Pos(e.getKey().x * 32 + i % 32, e.getKey().z * 32 + i / 32))).iterator();
    }
}
