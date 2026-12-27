package ll.shepherd;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;

record PackPolicy(String mode, String bind, int port, String url, int baseVersion, String strategy,
                  boolean join, boolean required, int delay, int batch, int interval, int combat,
                  int timeout, int retries, int retryDelay, int window, int limit,
                  String prompt, String declined, String failed, String retry, String notice) {
    static PackPolicy read(Path path) throws IOException {
        var values = PackAssets.mapping(path);
        var used = new HashSet<String>();
        class Fields {
            Object value(String key) {
                used.add(key);
                return values.get(key);
            }
            String text(String key) {
                if (value(key) instanceof String s && !s.isBlank()) return s;
                throw new IllegalArgumentException("pack.yml " + key + " expected text");
            }
            boolean flag(String key) {
                if (value(key) instanceof Boolean b) return b;
                throw new IllegalArgumentException("pack.yml " + key + " expected boolean");
            }
            int num(String key, int min, int max) {
                if (value(key) instanceof Integer n && n >= min && n <= max) return n;
                throw new IllegalArgumentException("pack.yml " + key + " expected " + min + ".." + max);
            }
        }
        var f = new Fields();
        var policy = new PackPolicy(f.text("mode"), f.text("bind"), f.num("port",1,65535), f.text("url"),
                f.num("base-version",1,Integer.MAX_VALUE), f.text("strategy"), f.flag("join"), f.flag("required"),
                f.num("delay-seconds",0,3600), f.num("batch-size",1,10000), f.num("batch-ticks",1,1200),
                f.num("combat-seconds",0,3600), f.num("timeout-seconds",1,3600), f.num("retries",0,10),
                f.num("retry-seconds",1,600), f.num("failure-window-seconds",1,86400), f.num("failure-limit",1,10000),
                f.text("prompt"), f.text("declined"), f.text("failed"), f.text("retry"), f.text("notice"));
        for (var key : values.keySet()) if (!used.contains(key)) throw new IOException("pack.yml unknown " + key);
        if (!Set.of("builtin","external","delegated").contains(policy.mode)
                || !Set.of("immediate","delayed","login").contains(policy.strategy))
            throw new IOException("pack.yml invalid mode or strategy");
        if (!policy.delegated()) {
            URI uri = URI.create(policy.url.replace("{sha1}", "test"));
            if (!policy.url.contains("{sha1}") || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                    && (policy.builtin() || "127.0.0.1".equals(uri.getHost())))))
                throw new IOException("pack.yml expected versioned URL with {sha1}, HTTPS for external hosting");
        }
        return policy;
    }
    boolean builtin() { return mode.equals("builtin"); }
    boolean delegated() { return mode.equals("delegated"); }
}
