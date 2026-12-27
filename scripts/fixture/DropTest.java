package ll.shepherd;

import java.nio.file.*;
import java.util.*;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.LoaderOptions;

public class DropTest {
    public static void main(String[] args) throws Exception {
        Map<?,?> root = new Yaml(new SafeConstructor(new LoaderOptions())).load(
                Files.readString(Path.of("docs/shepherd-v2/examples/p04.yml")));
        var bonus = (Map<?,?>)((List<?>)root.get("bonus-drops")).getFirst();
        var source = (Map<?,?>)((Map<?,?>)bonus.get("sources")).get("minecraft:copper_ore");
        double base = (double)source.get("chance");
        double add = (double)((Map<?,?>)bonus.get("fortune")).get("chance-add-per-level");
        var drop = new Rules.Drop(null,null,base,1,1,0,add);
        assert drop.probability(0)==.08;
        assert Math.abs(drop.probability(3)-.14)<1e-9;
        assert drop.probability(255)==drop.probability(3);
        assert new Rules.Drop(null,null,.99,1,1,0,add).probability(3)==1;
        System.out.println(Runtime.version()+" copper "+drop.probability(0)+" -> "+drop.probability(3));
    }
}
