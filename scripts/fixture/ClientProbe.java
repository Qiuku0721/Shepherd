package probe;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.class_304; // Yarn client KeyBinding, 1.21.11 intermediary namespace
import net.minecraft.class_318; // Yarn client ScreenshotRecorder

/** Fabric client test fixture only. No server code, packet injection or gameplay modifications. */
public final class ClientProbe implements ClientModInitializer {
    private int frames;
    private int remaining;
    private class_304 held;
    @Override public void onInitializeClient() {
        if (!Boolean.getBoolean("shepherd.test")) return;
        var input = Path.of("input.txt");
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (held != null && --remaining <= 0) {
                held.method_23481(false);
                held = null;
            }
            if (Boolean.getBoolean("shepherd.load") && client.field_1687 != null && ++frames%20==0) {
                int count=0;
                for(var entity:client.field_1687.method_18112())
                    if(entity instanceof net.minecraft.class_8113.class_8122) count++;
                System.out.println("LOAD fps="+client.method_47599()+" views="+count+" limit="+client.method_61964().method_66514().name());
            }
            if (!Files.exists(input)) return;
            try {
                String cmd = Files.readString(input).trim();
                if (cmd.isEmpty()) return;
                if (cmd.equals("stop")) {
                    Files.delete(input);
                    client.method_1592();
                    return;
                }
                var server = client.method_1558();
                if (server == null || !server.field_3761.matches("127[.]0[.]0[.]1:2582[15]")
                        || client.field_1755 != null) return;
                Files.delete(input);
                System.out.println("CLIENT_TEST "+cmd);
                if (cmd.matches("shot-[a-z0-9-]+")) {
                    class_318.method_22690(new File("."), cmd+".png", client.method_1522(), 1, msg -> {});
                } else if (held == null && cmd.matches("use|hit-[0-9]{1,2}")) {
                    held = cmd.equals("use") ? client.field_1690.field_1904 : client.field_1690.field_1886;
                    remaining = cmd.equals("use") ? 1 : Integer.parseInt(cmd.substring(4));
                    held.method_23481(true);
                    class_304.method_1420(held.method_1429());
                }
            } catch (IOException e) { throw new IllegalStateException(e); }
        });
    }
}
