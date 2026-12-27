import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.plugin.java.JavaPlugin;

// Local test server only. P01Guarded cannot place or break blocks.
public final class P01Guard extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void denyBreak(BlockBreakEvent event) {
        if (event.getPlayer().getName().equals("P01Guarded")) event.setCancelled(true);
    }

    @EventHandler
    public void denyPlace(BlockPlaceEvent event) {
        if (event.getPlayer().getName().equals("P01Guarded")) event.setCancelled(true);
    }
}
