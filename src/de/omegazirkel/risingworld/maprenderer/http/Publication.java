package de.omegazirkel.risingworld.maprenderer.http;

import de.omegazirkel.risingworld.OZToolsNativeWebAccess;
import net.risingworld.api.Plugin;
import net.risingworld.api.events.general.HttpRequestEvent;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Native handlers use exact route names. Never interpret a URL as a filesystem path. */
public final class Publication implements AutoCloseable {
    public static final String ROOT = "/plugins/oz---map-renderer/";
    private static final Pattern TILE = Pattern.compile("(satellite/)?[0-8]/-?[0-9]{1,10}/-?[0-9]{1,10}\\.png");
    private final Semaphore slots = new Semaphore(4);
    private final Path root;
    private final Plugin plugin;
    private final BooleanSupplier enabled;
    private final Observer observer;
    private volatile boolean closed;

    public interface Observer { void response(int status, int bytes, long nanos); }

    public Publication(Plugin plugin, Path root, BooleanSupplier enabled, Observer observer) {
        this.root = root;
        this.plugin = plugin;
        this.enabled = enabled;
        this.observer = observer;
        plugin.registerWebserverHandler("metadata.json");
        try {
            plugin.registerWebserverHandler("tile");
        } catch (RuntimeException failure) {
            plugin.unregisterWebserverHandler("metadata.json");
            throw failure;
        }
    }

    public boolean available() {
        return !closed && enabled.getAsBoolean() && OZToolsNativeWebAccess.routesEnabled();
    }

    static Path resolve(Path root, String key) throws IOException {
        if (key == null || key.length() > 48 || !("metadata.json".equals(key) || TILE.matcher(key).matches()))
            throw new NoSuchFileException("Invalid tile");
        Path file = root.resolve(key);
        for (Path p = file; !p.equals(root); p = p.getParent())
            if (Files.isSymbolicLink(p)) throw new NoSuchFileException("Invalid link");
        return file;
    }

    public byte[] read(String key) throws IOException {
        if (closed) throw new IOException("Publication closed");
        Path file = resolve(root, key);
        int limit = "metadata.json".equals(key) ? 65536 : 524288;
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] body = stream.readNBytes(limit + 1);
            if (body.length > limit || body.length == 0) throw new IOException("Invalid map resource size");
            return body;
        }
    }

    public void onRequest(HttpRequestEvent event) {
        if ((ROOT + "metadata.json").equals(event.getPath())) serve(event, true);
        else if ((ROOT + "tile").equals(event.getPath())) serve(event, false);
    }

    private void serve(HttpRequestEvent event, boolean metadata) {
        long start = System.nanoTime();
        int status = 503, size = 0;
        boolean acquired = slots.tryAcquire();
        try {
            event.setResponseHeader("Cache-Control", "no-store");
            if (!acquired) return;
            if (!available()) { status = 404; return; }
            event.setResponseHeader("Access-Control-Allow-Origin", "*");
            if (event.getMethod() != HttpRequestEvent.HttpMethod.GET) {
                event.setResponseHeader("Allow", "GET");
                status = 405;
                return;
            }
            String key = metadata ? "metadata.json" : event.getQueryParameters().get("path");
            if (!metadata && "metadata.json".equals(key)) { status = 404; return; }
            byte[] body = read(key);
            String tag = "\"" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)) + "\"";
            event.setResponseHeader("ETag", tag);
            event.setResponseHeader("Cache-Control", "public, no-cache");
            if (tag.equals(event.getHeader("If-None-Match"))) { status = 304; return; }
            event.setContentType(metadata ? "application/json" : "image/png");
            event.setResponseBody(body);
            size = body.length;
            status = 200;
        } catch (NoSuchFileException missing) {
            status = 404;
        } catch (IOException | NoSuchAlgorithmException failure) {
            status = 503;
        } finally {
            if (acquired) slots.release();
            event.setResponseCode(status);
            observer.response(status, size, System.nanoTime() - start);
        }
    }

    @Override public void close() {
        closed = true;
        plugin.unregisterWebserverHandler("metadata.json");
        plugin.unregisterWebserverHandler("tile");
    }
}
