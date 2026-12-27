package ll.shepherd;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executors;

/** Single writer (pack admin job). The atomic state file is the publication boundary. */
final class PackStore implements AutoCloseable {
    record Release(UUID id, String created, String sha1, PackPolicy policy) {
        String url() { return policy.delegated() ? "delegated" : policy.url().replace("{sha1}", sha1); }
        String summary() { return policy.mode() + " " + created + " uuid=" + id + " sha1=" + sha1 + " url=" + url(); }
    }
    private record State(Release current, Release previous) {}
    private static final Gson JSON = new Gson();
    private final Shepherd plugin;
    private final Path dir, output, state, candidate;
    private final java.util.concurrent.ExecutorService workers = Executors.newFixedThreadPool(3, Thread.ofPlatform().daemon().factory());
    private HttpServer server;
    private volatile State active = new State(null, null);
    private boolean closed;

    PackStore(Shepherd plugin) throws IOException {
        this.plugin = plugin;
        dir = plugin.getDataFolder().toPath();
        output = Files.createDirectories(dir.resolve("releases"));
        state = output.resolve("active.json");
        candidate = output.resolve("candidate.json");
        if (Files.notExists(dir.resolve("pack.yml"))) plugin.saveResource("pack.yml", false);
        if (Files.exists(state)) {
            try {
                var restored = JSON.fromJson(Files.readString(state), State.class);
                verify(restored.current);
                if (restored.current.policy.builtin()) server = start(restored.current.policy);
                active = restored;
            } catch (IOException | RuntimeException error) {
                plugin.getLogger().severe("Pack delivery inactive, check releases/active.json and hosting: " + error);
            }
        }
    }

    Release current() { return active.current; }

    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    private void write(Path file, byte[] data) throws IOException {
        Path temp = Files.createTempFile(output, "stage", ".tmp");
        try {
            Files.write(temp, data);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    private Path zip(String hash) throws IOException {
        if (!hash.matches("[0-9a-f]{40}")) throw new IOException("Invalid pack SHA-1");
        return output.resolve(hash + ".zip");
    }

    String build(String action) throws IOException {
        var policy = PackPolicy.read(dir.resolve("pack.yml"));
        var bytes = new PackAssets(dir.resolve("pack")).build(policy.baseVersion(),plugin.catalog());
        String sha = hash(bytes);
        if (action.equals("check")) return "checked sha1=" + sha;
        if (action.equals("generate")) {
            var next = new Release(UUID.randomUUID(), Instant.now().toString(), sha, policy);
            write(zip(sha), bytes);
            var meta = JSON.toJson(next).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            write(output.resolve(next.id + ".json"), meta);
            write(candidate, meta);
            return "generated " + next.summary();
        }
        var next = JSON.fromJson(Files.readString(candidate), Release.class);
        if (!policy.equals(next.policy) || !sha.equals(next.sha1)) throw new IOException("candidate changed, generate again");
        return publish(next);
    }

    String rollback() throws IOException {
        if (active.previous == null) throw new IOException("no previous release");
        // A rollback is a fresh activation even when its persisted release ID is reused.
        var old = active.previous;
        return publish(new Release(old.id, old.created, old.sha1, old.policy));
    }

    private void verify(Release release) throws IOException {
        if (!hash(Files.readAllBytes(zip(release.sha1))).equals(release.sha1)) throw new IOException("local ZIP SHA-1 mismatch");
    }

    private String publish(Release next) throws IOException {
        verify(next);
        var old = current();
        var p = next.policy;
        HttpServer host = null;
        if (p.builtin()) {
            host = server != null && old.policy.bind().equals(p.bind()) && old.policy.port() == p.port()
                    ? server : start(p);
        }
        try {
            if (!p.delegated()) download(next);
            if (old != null && old.sha1.equals(next.sha1) && old.policy.equals(p)) return "unchanged " + old.summary();
            synchronized (this) {
                if (closed) throw new IOException("stopped");
                var updated = new State(next, old);
                write(state, JSON.toJson(updated).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                active = updated;
                if (server != null && server != host) server.stop(0);
                server = host;
            }
            return "published " + next.summary();
        } finally { if (host != null && host != server) host.stop(0); }
    }

    private void download(Release next) throws IOException {
        var connection = (HttpURLConnection) URI.create(next.url()).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        connection.setUseCaches(false);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            try (var input = connection.getInputStream()) {
                int length = Math.toIntExact(Files.size(zip(next.sha1)));
                byte[] bytes = input.readNBytes(length + 1);
                if (length != bytes.length || !hash(bytes).equals(next.sha1)) throw new IOException("download SHA-1 mismatch");
            }
        } catch (IOException error) { throw new IOException(next.url() + " " + error.getMessage(), error); }
        finally { connection.disconnect(); }
    }

    private HttpServer start(PackPolicy policy) throws IOException {
        var host = HttpServer.create(new InetSocketAddress(policy.bind(), policy.port()), 16);
        host.createContext("/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getRawPath();
                if (!exchange.getRequestMethod().equals("GET") || !path.matches("/[0-9a-f]{40}[.]zip")
                        || !Files.isRegularFile(output.resolve(path.substring(1)), LinkOption.NOFOLLOW_LINKS)) {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                Path file = output.resolve(path.substring(1));
                exchange.getResponseHeaders().set("Content-Type", "application/zip");
                exchange.sendResponseHeaders(200, Files.size(file));
                Files.copy(file, exchange.getResponseBody());
            }
        });
        host.setExecutor(workers);
        host.start();
        return host;
    }

    @Override public synchronized void close() {
        closed = true;
        if (server != null) server.stop(0);
        workers.shutdownNow();
    }
}
