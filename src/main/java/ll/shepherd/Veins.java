package ll.shepherd;

import java.util.Random;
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

    // One planner per chunk operation. Nothing is shared across Folia regions or nested calls.
    private static final int ATTEMPTS = 64;
    private static final int[] STEPS = {1,-1,16,-16,256,-256};
    private final LocalRandom random = new LocalRandom();
    private int[] seen, frontier;

    // Keep Random's bounded draws and nextDouble, but the 48-bit state is task-local.
    private static final class LocalRandom extends Random {
        private static final long MULTIPLIER = 0x5DEECE66DL;
        private static final long MASK = (1L << 48) - 1;
        private long state;

        LocalRandom() { super(0L); }

        @Override public synchronized void setSeed(long seed) {
            super.setSeed(seed);
            state = (seed ^ MULTIPLIER) & MASK;
        }

        @Override protected int next(int bits) {
            state = (state * MULTIPLIER + 11) & MASK;
            return (int) (state >>> (48 - bits));
        }
    }

    Random start(long seed) {
        random.setSeed(seed);
        return random;
    }

    private boolean fresh(int p, int count) {
        for (int i=0; i<count; i++) if (seen[i]==p) return false;
        seen[count]=p;
        return true;
    }

    void grow(int min, int max, Integer peak, int size, IntPredicate eligible) {
        // At most one seed per attempt and six neighbours per accepted block.
        // Allocate only when an ore passes its chance check. Reuse across veins.
        int capacity = STEPS.length * Math.max(12, size);
        if (frontier == null || frontier.length < capacity) {
            frontier = new int[capacity];
            seen = new int[ATTEMPTS + capacity];
        }
        int count=0, tail=0, accepted=0;
        for (int i=0; i<ATTEMPTS && accepted<size; i++) {
            int p;
            if (accepted==0) {
                p = pos(random.nextInt(16),sampleY(random,min,max,peak),random.nextInt(16));
                if (!fresh(p,count)) continue;
                count++;
            } else {
                if (tail==0) break;
                int k=random.nextInt(tail);
                p=frontier[k];
                // Preserve ArrayList.remove order so later draws select the same positions.
                tail--;
                System.arraycopy(frontier,k+1,frontier,k,tail-k);
            }
            if (!eligible.test(p)) continue;
            if (++accepted==size) break;
            for (int delta : STEPS) {
                int q=p+delta;
                if (y(q)>=min && y(q)<=max && Math.abs(x(q)-x(p))+Math.abs(y(q)-y(p))
                        +Math.abs(z(q)-z(p))==1 && fresh(q,count)) {
                    count++;
                    frontier[tail++]=q;
                }
            }
        }
    }
}
