package ll.shepherd;

import java.io.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataType;
import static ll.shepherd.Veins.*;

/** One region-confined ledger. Unknown data is never overwritten. */
final class OreLedger {
    static final NamespacedKey KEY = new NamespacedKey("shepherd","ores");
    enum Phase { UNTOUCHED, PLANNED, COMPLETE }
    Phase phase = Phase.UNTOUCHED;
    final Map<NamespacedKey,Integer> versions = new TreeMap<>(Comparator.comparing(NamespacedKey::toString));
    boolean corrupt;
    record Entry(Material expected, UUID natural, NamespacedKey mineral, boolean isolated) {}
    final Set<Integer> removing = new HashSet<>();
    final Map<Integer,Entry> entries = new TreeMap<>();

    static int position(Block b) { return pos(b.getX(),b.getY(),b.getZ()); }
    static Block block(Chunk c,int p) { return c.getBlock(x(p),y(p),z(p)); }

    static OreLedger read(Chunk c) throws IOException {
        var data = c.getPersistentDataContainer();
        var ledger = new OreLedger();
        if (!data.has(KEY)) return ledger;
        var bytes = data.get(KEY,PersistentDataType.BYTE_ARRAY);
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int schema=in.readInt();
            if (schema!=1 && schema!=2) throw new IOException("Unknown schema");
            var legacy=schema==1 ? mineral(in) : null;
            ledger.phase = Phase.values()[in.readUnsignedByte()];
            if (legacy!=null) {
                int version=in.readInt();
                if (ledger.phase==Phase.UNTOUCHED ? version!=0 : version<1)
                    throw new IOException("Invalid generation version");
                if (version>0) ledger.versions.put(legacy,version);
            } else {
                int size=in.readInt();
                if (size<0 || size>bytes.length/6 || (size==0)!=(ledger.phase==Phase.UNTOUCHED))
                    throw new IOException("Invalid mineral count");
                for (int i=0;i<size;i++) {
                    var key=mineral(in);
                    int version=in.readInt();
                    if (version<1 || ledger.versions.put(key,version)!=null)
                        throw new IOException("Invalid mineral version");
                }
            }
            int count = in.readInt();
            if (count<0 || count>256*(c.getWorld().getMaxHeight()-c.getWorld().getMinHeight()))
                throw new IOException("Invalid entry count");
            for (int i=0;i<count;i++) {
                int p=in.readInt();
                boolean isolated=in.readBoolean();
                boolean natural=in.readBoolean();
                var id=natural ? new UUID(in.readLong(),in.readLong()) : null;
                var key=natural ? (legacy!=null ? legacy : mineral(in)) : null;
                var type=natural ? Material.BROWN_MUSHROOM_BLOCK : Material.valueOf(in.readUTF());
                if (natural ? !ledger.versions.containsKey(key) : !OreIndex.vanillaOre(type))
                    throw new IOException("Invalid ore source");
                if (y(p)<c.getWorld().getMinHeight() || y(p)>=c.getWorld().getMaxHeight()
                        || ledger.entries.put(p,new Entry(type,id,key,isolated))!=null)
                    throw new IOException("Invalid position "+p);
            }
            if (in.read()!=-1) throw new IOException("Trailing ore data");
        }
        return ledger;
    }

    private static NamespacedKey mineral(DataInputStream in) throws IOException {
        String key=in.readUTF();
        if (!key.matches("ll:[a-z0-9_-]+")) throw new IOException("Invalid mineral key");
        return NamespacedKey.fromString(key);
    }

    void save(Chunk c) {
        if (corrupt) throw new IllegalStateException("Unreadable ore data");
        var bytes=new ByteArrayOutputStream();
        try (var out=new DataOutputStream(bytes)) {
            out.writeInt(2);
            out.writeByte(phase.ordinal());
            out.writeInt(versions.size());
            for (var version:versions.entrySet()) {
                out.writeUTF(version.getKey().toString());
                out.writeInt(version.getValue());
            }
            out.writeInt(entries.size());
            for (var row : entries.entrySet()) {
                out.writeInt(row.getKey());
                var e=row.getValue();
                out.writeBoolean(e.isolated);
                out.writeBoolean(e.natural!=null);
                if (e.natural==null) out.writeUTF(e.expected.name());
                else {
                    out.writeLong(e.natural.getMostSignificantBits());
                    out.writeLong(e.natural.getLeastSignificantBits());
                    out.writeUTF(e.mineral.toString());
                }
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
        c.getPersistentDataContainer().set(KEY,PersistentDataType.BYTE_ARRAY,bytes.toByteArray());
    }
}
