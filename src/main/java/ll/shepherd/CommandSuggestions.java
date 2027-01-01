package ll.shepherd;

import java.util.*;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

final class CommandSuggestions {
    static final List<String> COMMANDS = List.of("menu", "give", "check", "reload", "retrogen", "pack");
    private static final List<String> PACK_ADMIN = List.of("status", "check", "generate", "publish",
            "rollback", "send", "sendall");

    static List<String> complete(CommandSender sender, String[] args, Catalog catalog, Set<String> worlds) {
        if (args.length == 0 || catalog == Catalog.EMPTY) return List.of();
        var choices = new ArrayList<String>();
        if (args.length == 1) {
            for (String command : COMMANDS) if (allowed(sender, command)) choices.add(command);
        } else if (COMMANDS.contains(args[0]) && allowed(sender, args[0])) {
            switch (args[0]) {
                case "pack" -> {
                    if (sender.hasPermission("shepherd.pack.admin")) {
                        if (args.length == 2) choices.addAll(PACK_ADMIN);
                        if (args.length == 3 && args[1].equals("send")) players(sender, choices);
                    }
                    if (args.length == 2 && canReloadPack(sender)) choices.add("reload");
                }
                case "menu" -> {
                    if (args.length == 2) {
                        for (var mineral : catalog.items().values()) {
                            if (!mineral.spec.enabled()) continue;
                            choices.add(mineral.getId().toString());
                            if (!args[1].isEmpty())
                                choices.add(PlainTextComponentSerializer.plainText().serialize(mineral.title()));
                        }
                    }
                }
                case "give" -> {
                    if (args.length == 2) {
                        if (sender instanceof Player) choices.addAll(List.of("@s", "@p"));
                        choices.add("@a");
                        players(sender, choices);
                    } else if (args.length == 3) {
                        catalog.items().forEach((id, item) -> {
                            if (item.spec.enabled()) choices.add(id.toString());
                        });
                    } else if (args.length == 4 && args[2].startsWith("ll:")) {
                        var id = NamespacedKey.fromString(args[2]);
                        var item = id == null ? null : catalog.items().get(id);
                        if (item != null && item.spec.enabled()) {
                            int max = catalog.rules().giveMax();
                            for (int n : new int[]{1, 8, 16, 32, 64, item.spec.stack(), max})
                                if (n <= max) choices.add(Integer.toString(n));
                        }
                    }
                }
                case "retrogen" -> retrogen(sender, args, catalog, worlds, choices);
            }
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().distinct().filter(value -> {
            String lower = value.toLowerCase(Locale.ROOT);
            return lower.startsWith(prefix) || lower.startsWith("ll:" + prefix);
        }).toList();
    }

    private static boolean allowed(CommandSender sender, String command) {
        if (command.equals("pack")) return canReloadPack(sender) || sender.hasPermission("shepherd.pack.admin");
        return (!command.equals("menu") || sender instanceof Player) && sender.hasPermission("shepherd." + command);
    }

    private static boolean canReloadPack(CommandSender sender) {
        return sender instanceof Player && sender.hasPermission("shepherd.pack.reload");
    }

    private static void players(CommandSender sender, List<String> choices) {
        for (var target : Bukkit.getOnlinePlayers())
            if (!(sender instanceof Player viewer) || viewer.canSee(target)) choices.add(target.getName());
    }

    private static void retrogen(CommandSender sender, String[] args, Catalog catalog,
                                 Set<String> worlds, List<String> choices) {
        if (args.length == 2) {
            choices.addAll(List.of("preview", "apply", "status", "cancel"));
            return;
        }
        if (!args[1].equals("preview") && !args[1].equals("apply")) return;
        if (args.length == 3) {
            choices.add("all");
            worlds.stream().sorted().forEach(choices::add);
            return;
        }
        boolean all = args[2].equals("all");
        if (!all && !worlds.contains(args[2])) return;
        if (args.length == 4) choices.add("--ore");
        if (args[3].equals("--ore")) {
            if (args.length == 5) catalog.rules().ores().forEach((id, ore) -> {
                if (catalog.items().get(id).spec.enabled() && ore.generation().entrySet().stream()
                        .anyMatch(e -> e.getValue().enabled() && worlds.contains(e.getKey())
                                && (all || e.getKey().equals(args[2])))) choices.add(id.toString());
            });
            return;
        }
        if (all || args.length > 6 || args.length >= 5 && !args[3].matches("-?[0-9]{1,7}")) return;
        if (args.length == 6) {
            if (args[4].matches("-?[0-9]{1,7}"))
                for (int radius = 0; radius <= 8; radius++) choices.add(Integer.toString(radius));
        } else if (sender instanceof Player player && Bukkit.isOwnedByCurrentRegion(player)
                && player.getWorld().getName().equals(args[2])) {
            var here = player.getLocation();
            choices.add(Integer.toString((args.length == 4 ? here.getBlockX() : here.getBlockZ()) >> 4));
        }
    }
}
