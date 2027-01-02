package ll.shepherd;
import java.util.*;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

public class VeinTest {
    public static void main(String[] args) {
        if (!VeinTest.class.desiredAssertionStatus()) throw new IllegalStateException("Run with -ea");
        var corners=new HashSet<Integer>();
        var planner=new Veins();
        for(int seed=0;seed<10000;seed++) {
            planner.start(seed);
            int min=-64, max=seed%2==0?-64:-63;
            int[] attempts={0};
            var vein=new ArrayList<Integer>();
            planner.grow(min,max,null,64,p->{
                attempts[0]++;
                return seedBand(p) && vein.add(p);
            });
            assert attempts[0]<=64;
            var seen=new HashSet<Integer>();
            for(int p:vein) {
                int x=Veins.x(p),y=Veins.y(p),z=Veins.z(p);
                assert seedBand(p) && y>=min && y<=max;
                assert Veins.pos(x-1600,y,z-3200)==p;
                assert seen.isEmpty() || seen.stream().anyMatch(q->
                    Math.abs(Veins.x(q)-x)+Math.abs(Veins.z(q)-z)+Math.abs(Veins.y(q)-y)==1);
                assert seen.add(p);
                if(x%15==0 && z%15==0) corners.add(p);
            }
        }
        assert corners.size()==8;
        var points=new HashSet<Integer>();
        int[] rejected={0};
        planner.start(0);
        planner.grow(319,319,319,64,p->{rejected[0]++; return false;});
        assert rejected[0]>0 && rejected[0]<=64;
        planner.start(1);
        planner.grow(319,319,319,64,points::add);
        assert points.size()==64;
        checkHeightSampling();
        IntStream.range(0,8).parallel().forEach(VeinTest::compareLegacy);
        System.out.println("B02 PASS 10000 seeds, corners="+corners.size()+", 40000 matched sequences");
    }

    private static void compareLegacy(int worker) {
        var planner=new Veins();
        var inputs=new Random(worker);
        for (int i=0;i<5000;i++) {
            long seed=inputs.nextLong();
            var ref=new Random(seed);
            var rng=planner.start(seed);
            int min=inputs.nextInt(-2032,2032);
            int max=i%5==0 ? min : inputs.nextInt(min,2032);
            Integer peak=switch(i%4) {
                case 0 -> null;
                case 1 -> min;
                case 2 -> max;
                default -> inputs.nextInt(min,max+1);
            };
            assert ref.nextDouble()==rng.nextDouble();
            int veins=ref.nextInt(1,5);
            assert veins==rng.nextInt(1,5);
            var occupied=new HashSet<Integer>();
            for (int j=0;j<veins;j++) {
                int size=ref.nextInt(1,65);
                assert size==rng.nextInt(1,65);
                int threshold=i%5;
                var trace=new ArrayList<Integer>();
                var answers=new ArrayList<Boolean>();
                legacy(ref,min,max,peak,size,p -> {
                    trace.add(p);
                    boolean ok=((p*31>>>4)&3)<threshold && occupied.add(p);
                    answers.add(ok);
                    return ok;
                });
                int[] cursor={0};
                planner.grow(min,max,peak,size,p -> {
                    int k=cursor[0]++;
                    assert p==trace.get(k);
                    return answers.get(k);
                });
                assert cursor[0]==trace.size();
            }
            assert ref.nextLong()==rng.nextLong();
        }
    }

    // Original collection-based traversal, kept independent of the production buffers.
    private static void legacy(Random rng,int min,int max,Integer peak,int size,IntPredicate eligible) {
        var frontier=new ArrayList<Integer>();
        var seen=new HashSet<Integer>();
        int accepted=0;
        for (int i=0;i<64 && accepted<size;i++) {
            int p;
            if (accepted==0) {
                p=Veins.pos(rng.nextInt(16),Veins.sampleY(rng,min,max,peak),rng.nextInt(16));
                if (!seen.add(p)) continue;
            } else {
                if (frontier.isEmpty()) break;
                p=frontier.remove(rng.nextInt(frontier.size()));
            }
            if (!eligible.test(p)) continue;
            accepted++;
            for (int d:new int[]{1,-1,16,-16,256,-256}) {
                int q=p+d;
                if (Veins.y(q)>=min && Veins.y(q)<=max && Math.abs(Veins.x(q)-Veins.x(p))
                        +Math.abs(Veins.z(q)-Veins.z(p))+Math.abs(Veins.y(q)-Veins.y(p))==1
                        && seen.add(q)) frontier.add(q);
            }
        }
    }
    private static void checkHeightSampling() {
        var random = new Random(31);
        var legacy = new Random(31);
        for (int i=0;i<10000;i++) {
            int actual = Veins.sampleY(random,-64,96,null);
            assert actual == legacy.nextInt(-64,97);
        }
        int[] bins = new int[31];
        for (int i=0;i<50000;i++) bins[Veins.sampleY(random,-30,0,-20)+30]++;
        assert bins[10]>2*bins[1] && bins[10]>2*bins[29];
        for (int peak : new int[]{-30,0}) {
            for (int i=0;i<10000;i++) {
                int y = Veins.sampleY(random,-30,0,peak);
                assert y>=-30 && y<=0 && Veins.sampleY(random,peak,peak,peak)==peak;
            }
        }
    }

    static boolean seedBand(int p) {
        return Veins.x(p)==0 || Veins.x(p)==15 || Veins.z(p)==7;
    }
}
