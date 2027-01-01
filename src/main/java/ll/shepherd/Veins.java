package ll.shepherd;

import java.util.*;
import java.util.function.IntPredicate;

/** Local positions use a signed height and two four-bit coordinates. */
final class Veins {
    static int pos(int x,int y,int z) { return y<<8 | (z&15)<<4 | (x&15); }
    static int x(int p) { return p&15; }
    static int z(int p) { return p>>4&15; }
    static int y(int p) { return p>>8; }

    static int sampleY(Random rng, int min, int max, Integer peak) {
        if (peak == null || min == max) return rng.nextInt(min,max+1);
        double width = (double) max - min + 1;
        double mode = peak - min + 0.5;
        double u = rng.nextDouble();
        double position = u < mode / width ? Math.sqrt(u * width * mode)
                : width - Math.sqrt((1 - u) * width * (width - mode));
        return min + Math.min(max-min, (int) position);
    }

    static List<Integer> grow(Random rng, int min, int max, Integer peak, int size, IntPredicate eligible) {
        var result = new ArrayList<Integer>();
        var frontier = new ArrayList<Integer>();
        var seen = new HashSet<Integer>();
        for (int i=0; i<64 && result.size()<size; i++) {
            int p;
            if (result.isEmpty()) {
                p = pos(rng.nextInt(16),sampleY(rng,min,max,peak),rng.nextInt(16));
                if (!seen.add(p)) continue;
            } else {
                if (frontier.isEmpty()) break;
                p = frontier.remove(rng.nextInt(frontier.size()));
            }
            if (!eligible.test(p)) continue;
            result.add(p);
            for (int delta : new int[]{1,-1,16,-16,256,-256}) {
                int q=p+delta;
                if (y(q)>=min && y(q)<=max && Math.abs(x(q)-x(p))+Math.abs(y(q)-y(p))
                        +Math.abs(z(q)-z(p))==1 && seen.add(q)) frontier.add(q);
            }
        }
        return result;
    }
}
