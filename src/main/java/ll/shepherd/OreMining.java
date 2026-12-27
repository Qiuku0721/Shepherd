package ll.shepherd;

import cn.epicmc.foundry.api.block.BlockIdentity;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;

/** Vanilla owns the held input, final break and durability. Never break on a timer. */
final class OreMining implements Listener {
    // Client and region tick boundaries are independent. Keep the actual mining
    // rate unchanged and allow one tick of arrival jitter on the final packet.
    private static final int ARRIVAL_TOLERANCE = 1;
    private static final NamespacedKey SPEED = new NamespacedKey("ll", "ore_speed");
    private final Shepherd plugin;
    private final OreDisplays displays;
    private final Supplier<Catalog> catalog;
    private final ConcurrentHashMap<Block, Reward> pending = new ConcurrentHashMap<>();
    private record Reward(BlockBreakEvent origin, Material type, Catalog version, NamespacedKey mineral, boolean silk, int fortune) {}
    private final ConcurrentHashMap<UUID, Dig> digging = new ConcurrentHashMap<>();

    private record Dig(BlockIdentity id, Catalog version, ItemStack tool, int start, int ticks) {}

    OreMining(Shepherd plugin, OreDisplays displays, Supplier<Catalog> catalog) {
        this.plugin = plugin;
        this.displays = displays;
        this.catalog = catalog;
    }

    private static int speed(ItemStack tool) {
        int base = switch (tool.getType()) {
            case STONE_PICKAXE -> 4;
            case COPPER_PICKAXE -> 5;
            case IRON_PICKAXE -> 6;
            case DIAMOND_PICKAXE -> 8;
            case NETHERITE_PICKAXE -> 9;
            default -> 0;
        };
        if (base == 0) return 0;
        int level = tool.getEnchantmentLevel(Enchantment.EFFICIENCY);
        return level == 0 ? base : base + level * level + 1;
    }

    private static Block target(Player p) {
        // A six-block ray fits in this owned, one-chunk radius.
        if (!Bukkit.isOwnedByCurrentRegion(p.getLocation(), 1)) return null;
        return p.getTargetBlockExact(6);
    }

    private static void adjust(Player p, double factor) {
        var attribute = p.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        var old = attribute.getModifier(SPEED);
        if (old != null) {
            if (old.getAmount() == factor - 1) return;
            attribute.removeModifier(SPEED);
        }
        if (factor != 1) attribute.addTransientModifier(new AttributeModifier(SPEED, factor - 1,
                AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private void clear(Player p) {
        var previous = digging.remove(p.getUniqueId());
        if (previous != null) displays.cracks(previous.id(), p.getUniqueId(), 0);
        adjust(p, 1);
    }

    private static double factor(Block b, int speed, Catalog current, BlockIdentity id) {
        // Pickaxes have base speed 1 on the mushroom carrier. Multiplication preserves
        // vanilla haste, fatigue, water and other players' independent modifiers.
        return speed * (double) b.getType().getHardness() / current.blocks().get(id.definitionId()).getHardness();
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        var p = event.getPlayer();
        var uuid = p.getUniqueId();
        p.getScheduler().runAtFixedRate(plugin, task -> tick(p), () -> digging.remove(uuid), 1, 1);
    }

    private void tick(Player p) {
        var current = catalog.get();
        var tool = p.getInventory().getItemInMainHand();
        int speed = speed(tool);
        if (speed == 0 || current == Catalog.EMPTY || p.getGameMode() != GameMode.SURVIVAL) {
            clear(p);
            return;
        }
        var b = target(p);
        var id = b == null ? null : displays.identify(b);
        if (id == null) {
            clear(p);
            return;
        }
        var dig = digging.get(p.getUniqueId());
        if (dig != null) {
            int elapsed = p.getTicksLived() - dig.start();
            if (dig.version() != current || !id.equals(dig.id()) || !dig.tool().equals(tool)
                    || elapsed > (long) dig.ticks() + 40) {
                clear(p);
            } else {
                int stage = Math.min(10, 1 + elapsed * 10 / dig.ticks());
                if (elapsed == 1 || stage != 1 + (elapsed - 1) * 10 / dig.ticks()) displays.cracks(id, p.getUniqueId(), stage);
            }
        }
        // Pre-sync before the first client mining frame. Starting at BlockDamageEvent
        // alone lets the client accumulate several ticks at native mushroom speed.
        adjust(p, factor(b, speed, current, id));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void click(PlayerInteractEvent event) {
        if (event.getAction() == Action.LEFT_CLICK_BLOCK && event.getClickedBlock() != null
                && displays.identify(event.getClickedBlock()) == null) clear(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void start(BlockDamageEvent event) {
        var p = event.getPlayer();
        var b = event.getBlock();
        var id = displays.identify(b);
        if (id == null || p.getGameMode() == GameMode.CREATIVE) return;
        if (p.getGameMode() != GameMode.SURVIVAL || !p.hasPermission("shepherd.mine")) {
            clear(p);
            event.setCancelled(true);
            return;
        }
        var tool = p.getInventory().getItemInMainHand();
        int speed = speed(tool);
        var current = catalog.get();
        if (speed == 0 || current == Catalog.EMPTY || !b.equals(target(p))) {
            clear(p);
            event.setCancelled(true);
            if (speed == 0) p.sendActionBar(net.kyori.adventure.text.Component.text("需要石镐或更高等级的镐"));
            return;
        }
        adjust(p, factor(b, speed, current, id));
        float progress = b.getBreakSpeed(p);
        if (!(progress > 0) || !Float.isFinite(progress)) {
            event.setCancelled(true);
            clear(p);
            return;
        }
        int ticks = Math.max(1, (int) Math.ceil(1.0 / progress - 1e-5));
        var previous = digging.put(p.getUniqueId(), new Dig(id, current, tool.clone(), p.getTicksLived(), ticks));
        if (previous != null) displays.cracks(previous.id(), p.getUniqueId(), 0);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void finish(BlockBreakEvent event) {
        var player = event.getPlayer();
        var block = event.getBlock();
        var current = catalog.get();
        var tool = player.getInventory().getItemInMainHand();
        if (player.getGameMode() == GameMode.CREATIVE) return;
        var active = digging.get(player.getUniqueId());
        if (active != null && samePosition(active.id(), block) && !active.id().equals(displays.identify(block))) {
            event.setCancelled(true);
            clear(player);
            return;
        }
        if (OreIndex.vanillaOre(block.getType())) {
            if (!event.isCancelled() && event.isDropItems() && player.getGameMode() == GameMode.SURVIVAL
                    && current.rules().bonuses().containsKey(block.getType())
                    && player.hasPermission("shepherd.mine") && block.isPreferredTool(tool)
                    && !tool.containsEnchantment(Enchantment.SILK_TOUCH)
                    && plugin.ores().inspect(block).source() == OreIndex.Source.ORDINARY) {
                remember(event, current, tool, null, false);
            }
            return;
        }
        var dig = active;
        var id = displays.identify(block);
        if (id == null) return;
        if (player.getGameMode() != GameMode.SURVIVAL || !player.hasPermission("shepherd.mine")
                || dig == null || dig.version() != current || !dig.id().equals(id)
                || !dig.tool().equals(tool) || !block.equals(target(player))
                || player.getTicksLived() - dig.start() + 1 + ARRIVAL_TOLERANCE < dig.ticks()) {
            event.setCancelled(true);
        } else if (!event.isCancelled() && event.isDropItems()) {
            event.setExpToDrop(0);
            remember(event, current, tool, id.definitionId(),
                    current.rules().ores().get(id.definitionId()).silk() && tool.containsEnchantment(Enchantment.SILK_TOUCH));
        }
        clear(player);
    }

    private static boolean samePosition(BlockIdentity id, Block block) {
        return id.x()==block.getX() && id.y()==block.getY() && id.z()==block.getZ()
                && id.world().equals(block.getWorld().getUID());
    }

    private void remember(BlockBreakEvent event, Catalog version, ItemStack tool, NamespacedKey mineral, boolean silk) {
        var block = event.getBlock();
        var reward = new Reward(event, block.getType(), version, mineral, silk, tool.getEnchantmentLevel(Enchantment.FORTUNE));
        pending.put(block, reward);
        Bukkit.getRegionScheduler().run(plugin, block.getLocation(), task -> pending.remove(block, reward));
    }

    // Replace carrier loot only on the matching successful break. Do not insert
    // entities into Bukkit's event list. Respect both final cancellation and game rule.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drops(BlockDropItemEvent event) {
        var block = event.getBlock();
        var reward = pending.remove(block);
        if (reward == null || reward.origin().isCancelled() || !reward.origin().isDropItems()
                || !reward.origin().getPlayer().equals(event.getPlayer())
                || reward.type() != event.getBlockState().getType()) return;
        boolean custom = reward.type() == Material.BROWN_MUSHROOM_BLOCK;
        if (custom) event.getItems().clear();
        else if (event.getItems().isEmpty()) return;
        var version = reward.version();
        var at = block.getLocation().add(.5, .5, .5);
        Bukkit.getRegionScheduler().run(plugin, at, task -> {
            if (event.isCancelled() || (!custom && event.getItems().isEmpty()) || catalog.get() != version
                    || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                    || !Boolean.TRUE.equals(at.getWorld().getGameRuleValue(GameRules.BLOCK_DROPS))) return;
            if (custom) {
                var world = at.getWorld();
                world.playSound(at, Sound.BLOCK_STONE_BREAK, 1, 1);
                world.spawnParticle(Particle.BLOCK, at, 12, .25, .25, .25, Material.STONE.createBlockData());
                if (!reward.silk()) {
                    var range = version.rules().ores().get(reward.mineral()).xp();
                    int xp = java.util.concurrent.ThreadLocalRandom.current().nextInt(range.min(), range.max()+1);
                    if (xp > 0) world.spawn(at, org.bukkit.entity.ExperienceOrb.class, orb -> orb.setExperience(xp));
                }
            }
            if (reward.silk()) {
                var ore = version.items().get(reward.mineral());
                if (ore.spec.enabled()) at.getWorld().dropItem(at, ore.createItemStack(1));
                return;
            }
            for (var drop : custom ? version.rules().ores().get(reward.mineral()).drops() : version.rules().bonuses().get(reward.type())) {
                var stack = drop.roll(version, reward.fortune());
                if (stack != null) at.getWorld().dropItem(at, stack);
            }
        });
    }

    @EventHandler public void abort(BlockDamageAbortEvent event) { clear(event.getPlayer()); }
    @EventHandler public void held(PlayerItemHeldEvent event) { clear(event.getPlayer()); }
    @EventHandler public void swap(PlayerSwapHandItemsEvent event) { clear(event.getPlayer()); }
    @EventHandler public void teleport(PlayerTeleportEvent event) { clear(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) { clear(event.getPlayer()); }
}
