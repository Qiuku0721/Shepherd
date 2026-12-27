package ll.shepherd;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.*;
import ll.shepherd.PackStore.Release;

final class PackDelivery implements Listener {
    private final Shepherd plugin;
    private final PackStore store;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Deque<Long> failures = new ArrayDeque<>();
    private volatile boolean paused;

    PackDelivery(Shepherd plugin, PackStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    // Except for the status snapshot, session state belongs to the player's entity scheduler.
    private final class Session {
        final Player player;
        volatile Release version;
        volatile String status = "idle";
        volatile long lastHit;
        UUID pending, loaded;
        boolean refused;
        long ticket;
        int attempts;

        Session(Player player) { this.player = player; }

        void later(long ticks, Runnable action) {
            player.getScheduler().runDelayed(plugin, task -> {
                if (sessions.get(player.getUniqueId()) == this && player.isOnline()) action.run();
            }, null, Math.max(1, ticks));
        }

        void schedule(Release release, long delay, boolean manual) {
            if (release != store.current() || paused || release.policy().delegated()) return;
            if (manual) refused = false;
            if (refused && !release.policy().required()) return;
            cancelPending();
            long id = ++ticket;
            version = release;
            status = "queued";
            var policy = release.policy();
            if (delay > 0) player.sendMessage(message(policy.notice().replace("{seconds}", Long.toString((delay + 19)/20))));
            later(delay, () -> attempt(id, 0));
        }

        void cancelPending() {
            var previous = pending;
            pending = null;
            if (previous != null) player.removeResourcePack(previous);
        }

        void attempt(long id, int retry) {
            if (ticket != id || store.current() != version) return;
            if (paused) { status = "paused"; return; }
            var p = version.policy();
            long wait = lastHit + p.combat() * 1000L - System.currentTimeMillis();
            if (wait > 0) {
                status = "combat";
                later((wait + 49)/50, () -> attempt(id, retry));
                return;
            }
            UUID request = UUID.randomUUID();
            pending = request;
            status = "pending";
            attempts = retry;
            try {
                player.addResourcePack(request, version.url(), HexFormat.of().parseHex(version.sha1()), p.prompt(), p.required());
            } catch (RuntimeException error) {
                plugin.getLogger().warning("Pack send failed " + error.getMessage());
                failed("send");
                return;
            }
            later(p.timeout()*20L, () -> {
                if (store.current() == version && request.equals(pending)) failed("timeout");
            });
        }

        void result(UUID request, PlayerResourcePackStatusEvent.Status result) {
            if (version != store.current() || !request.equals(pending)) return;
            var policy = version.policy();
            switch (result) {
                case SUCCESSFULLY_LOADED -> {
                    pending = null;
                    status = "loaded";
                    if (loaded != null) player.removeResourcePack(loaded);
                    loaded = request;
                }
                case ACCEPTED, DOWNLOADED -> { }
                case DECLINED -> {
                    cancelPending();
                    refused = true;
                    status = "declined";
                    if (policy.required()) player.kick(message(policy.declined()));
                    else player.sendMessage(message(policy.declined()));
                }
                default -> failed(result.name());
            }
        }

        void failed(String reason) {
            cancelPending();
            var p = version.policy();
            plugin.getLogger().warning("Pack " + player.getName() + " " + reason + " attempt=" + (attempts + 1));
            if (attempts < p.retries() && !paused) {
                status = "retry";
                player.sendMessage(message(p.retry()));
                long id = ticket;
                int next = attempts + 1;
                later(p.retryDelay()*20L, () -> attempt(id, next));
            } else {
                status = "failed";
                player.sendMessage(message(p.failed()));
                failure(version);
            }
        }
    }

    private static net.kyori.adventure.text.Component message(String text) {
        return MiniMessage.miniMessage().deserialize(text);
    }

    private synchronized void failure(Release version) {
        if (version != store.current() || paused) return;
        long now = System.currentTimeMillis();
        failures.addLast(now);
        while (failures.getFirst() < now - version.policy().window()*1000L) failures.removeFirst();
        if (failures.size() >= version.policy().limit()) {
            paused = true;
            String warning = "Shepherd pack paused after " + failures.size() + " failures, check hosting then publish or rollback";
            plugin.getLogger().warning(warning);
            for (var s : sessions.values()) s.later(1, () -> {
                if (s.player.hasPermission("shepherd.pack.admin")) s.player.sendMessage(warning);
            });
        }
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        var session = new Session(player);
        sessions.put(player.getUniqueId(), session);
        var release = store.current();
        if (release != null && release.policy().join()) session.schedule(release, 0, false);
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        sessions.computeIfPresent(event.getPlayer().getUniqueId(), (key, s) -> s.player == event.getPlayer() ? null : s);
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void combat(EntityDamageByEntityEvent event) {
        mark(event.getEntity());
        mark(event.getDamageSource().getCausingEntity());
    }

    private void mark(org.bukkit.entity.Entity entity) {
        if (entity instanceof Player player) {
            var s = sessions.get(player.getUniqueId());
            if (s != null) s.lastHit = System.currentTimeMillis();
        }
    }

    @EventHandler public void response(PlayerResourcePackStatusEvent event) {
        var session = sessions.get(event.getPlayer().getUniqueId());
        if (session != null && session.player == event.getPlayer()) {
            var id = event.getID();
            var status = event.getStatus();
            session.later(1, () -> session.result(id, status));
        }
    }

    private void batch(Release release, boolean automatic) {
        var p = release.policy();
        if (p.delegated() || (automatic && p.strategy().equals("login"))) return;
        long i = 0;
        for (var session : sessions.values()) {
            long delay = p.strategy().equals("delayed") ? p.delay()*20L + i++ / p.batch()*p.interval() : 0;
            session.later(1, () -> session.schedule(release, delay, false));
        }
    }

    private synchronized void activated(Release before) {
        var release = store.current();
        boolean resume = paused;
        paused = false;
        failures.clear();
        if (release != before) {
            for (var s : sessions.values()) s.later(1, () -> {
                if (s.version != release && store.current() == release) {
                    s.cancelPending();
                    s.ticket++;
                    if (release.policy().delegated() && s.loaded != null) {
                        s.player.removeResourcePack(s.loaded);
                        s.loaded = null;
                    }
                }
            });
        }
        if (resume || before == null || before.policy().delegated() || !release.sha1().equals(before.sha1()))
            batch(release, true);
    }

    private String status() {
        var current = store.current();
        if (current == null) return "no active release";
        var counts = new TreeMap<String, Integer>();
        for (var s : sessions.values()) counts.merge(s.version == current ? s.status : "other", 1, Integer::sum);
        return current.summary() + " paused=" + paused + " " + counts;
    }

    boolean command(CommandSender sender, String[] args) {
        if (args.length < 2 || args.length != (args[1].equals("send") ? 3 : 2)) return false;
        String action = args[1];
        boolean self = action.equals("reload");
        if (!sender.hasPermission(self ? "shepherd.pack.reload" : "shepherd.pack.admin")) {
            sender.sendMessage("Permission denied");
            return true;
        }
        var current = store.current();
        switch (action) {
            case "status" -> sender.sendMessage("Pack " + status());
            case "send", "reload", "sendall" -> {
                if (current == null || paused || current.policy().delegated()) {
                    sender.sendMessage("Pack unavailable, paused or delegated");
                } else if (action.equals("sendall")) {
                    batch(current, false);
                    sender.sendMessage("Pack batch queued");
                } else {
                    var player = self ? (sender instanceof Player p ? p : null) : plugin.getServer().getPlayerExact(args[2]);
                    var s = player == null ? null : sessions.get(player.getUniqueId());
                    if (s == null) sender.sendMessage("Player unavailable");
                    else {
                        s.later(1, () -> s.schedule(current, 0, self));
                        sender.sendMessage("Pack request queued");
                    }
                }
            }
            case "check", "generate", "publish", "rollback" -> {
                if (!plugin.busy.compareAndSet(false, true)) sender.sendMessage("Shepherd busy");
                else plugin.getServer().getAsyncScheduler().runNow(plugin, task -> {
                    String result;
                    try {
                        var old = store.current();
                        result = action.equals("rollback") ? store.rollback() : store.build(action);
                        if (action.equals("publish") || action.equals("rollback")) activated(old);
                    } catch (Exception error) {
                        result = "rejected " + error.getMessage();
                    } finally { plugin.busy.set(false); }
                    plugin.reply(sender, "Pack " + result);
                });
            }
            default -> { return false; }
        }
        return true;
    }
}
