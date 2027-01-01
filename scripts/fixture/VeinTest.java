package ll.shepherd;
import java.util.*;

public class VeinTest {
    public static void main(String[] args) {
        var corners=new HashSet<Integer>();
        int[] attempts={0};
        for(int seed=0;seed<10000;seed++) {
            var rng=new Random(seed);
            int min=-64, max=seed%2==0?-64:-63;
            attempts[0]=0;
            var vein=Veins.grow(rng,min,max,null,64,p->{
                attempts[0]++;
                return seedBand(p);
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
        assert Veins.grow(new Random(0),319,319,319,64,p->false).isEmpty();
        assert Veins.grow(new Random(1),319,319,319,64,p->true).size()==64;
        checkHeightSampling();
        System.out.println("B02 PASS 10000 seeds, corners="+corners.size());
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
