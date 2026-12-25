package de.omegazirkel.risingworld.maprenderer.http;

import static net.risingworld.api.events.general.HttpRequestEvent.HttpMethod.GET;
import static net.risingworld.api.events.general.HttpRequestEvent.HttpMethod.POST;
import static org.junit.Assert.*;

import de.omegazirkel.risingworld.OZToolsNativeWebAccess;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.risingworld.api.Plugin;
import net.risingworld.api.callbacks.WebserverHandler;
import net.risingworld.api.events.general.HttpRequestEvent;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PublicationTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private final Plugin plugin = new Plugin() {
        @Override public String getName() { return "OZ - Map Renderer"; }
        @Override public void onEnable() {}
        @Override public void onDisable() {}
    };

    @After
    public void resetNativeRouteSwitch() {
        OZToolsNativeWebAccess.setRoutesEnabled(false);
    }

    @Test
    public void routeAndPluginGatesApplyIndependentlyAndCloseRemovesHandlers() throws Exception {
        var enabled = new AtomicBoolean(false);
        Path root = temporary.getRoot().toPath();
        Files.writeString(root.resolve("metadata.json"), "{}");
        var publication = new Publication(plugin, root, enabled::get, (status, size, nanos) -> {});
        WebserverHandler callback = handler(publication, "metadata.json");
        try (publication) {
            assertFalse(publication.available());
            enabled.set(true);
            assertFalse(publication.available());
            assertEquals(404, send(callback, GET, Map.of(), Map.of()).responseCode);

            enabled.set(false);
            OZToolsNativeWebAccess.setRoutesEnabled(true);
            assertFalse(publication.available());
            assertEquals(404, send(callback, GET, Map.of(), Map.of()).responseCode);

            enabled.set(true);
            assertTrue(publication.available());
            assertEquals(200, send(callback, GET, Map.of(), Map.of()).responseCode);
            assertNotNull(handler(publication, "tile"));
        }
        assertFalse(publication.available());
        assertNull(handler(publication, "metadata.json"));
        assertNull(handler(publication, "tile"));
        assertEquals(404, send(callback, GET, Map.of(), Map.of()).responseCode);
    }

    @Test
    public void servesContentAndConditionalRequestsWithAggregateObserverValues() throws Exception {
        OZToolsNativeWebAccess.setRoutesEnabled(true);
        Path root = temporary.getRoot().toPath();
        String key = "satellite/8/-1/-2.png";
        Path tilePath = root.resolve(key);
        Files.createDirectories(tilePath.getParent());
        byte[] body = {1, 2, 3};
        Files.write(tilePath, body);
        Files.writeString(root.resolve("metadata.json"), "{}");
        var observations = new ArrayList<Observation>();
        try (var publication = new Publication(plugin, root, () -> true, (status, size, nanos) -> {
            assertTrue(nanos >= 0);
            observations.add(new Observation(status, size));
        })) {
            var metadata = send(handler(publication, "metadata.json"), GET, Map.of(), Map.of());
            assertEquals(200, metadata.responseCode);
            assertEquals("application/json", metadata.contentType);

            var tile = handler(publication, "tile");
            var query = Map.of("path", key);
            var first = send(tile, GET, query, Map.of());
            assertEquals(200, first.responseCode);
            assertEquals("image/png", first.contentType);
            assertArrayEquals(body, first.responseBody);
            assertEquals("*", first.responseHeaders.get("Access-Control-Allow-Origin"));
            assertEquals("public, no-cache", first.responseHeaders.get("Cache-Control"));
            String tag = first.responseHeaders.get("ETag");
            assertNotNull(tag);

            var cached = send(tile, GET, query, Map.of("If-None-Match", tag));
            assertEquals(304, cached.responseCode);
            assertEquals(tag, cached.responseHeaders.get("ETag"));
            assertNull(cached.responseBody);

            Files.write(tilePath, new byte[]{4, 5, 6});
            var changed = send(tile, GET, query, Map.of("If-None-Match", tag));
            assertEquals(200, changed.responseCode);
            assertNotEquals(tag, changed.responseHeaders.get("ETag"));
            assertArrayEquals(new byte[]{4, 5, 6}, changed.responseBody);

            var wrongMethod = send(tile, POST, query, Map.of());
            assertEquals(405, wrongMethod.responseCode);
            assertEquals("GET", wrongMethod.responseHeaders.get("Allow"));
            assertEquals("no-store", wrongMethod.responseHeaders.get("Cache-Control"));
            assertEquals(List.of(new Observation(200, 2), new Observation(200, 3), new Observation(304, 0),
                    new Observation(200, 3), new Observation(405, 0)), observations);
        }
    }

    @Test
    public void rejectsMissingInvalidAndLinkedPathsAndOversizedResponses() throws Exception {
        OZToolsNativeWebAccess.setRoutesEnabled(true);
        Path root = temporary.newFolder("world").toPath();
        assertEquals(root.resolve("8/-1/0.png"), Publication.resolve(root, "8/-1/0.png"));
        for (String invalid : List.of("", "9/1/1.png", "8/1/1.jpg", "unknown.json", "8/10000000000/1.png")) {
            assertThrows(NoSuchFileException.class, () -> Publication.resolve(root, invalid));
        }
        Path adjacent = temporary.newFolder("adjacent-world").toPath();
        Files.write(adjacent.resolve("1.png"), new byte[]{1, 2, 3});
        Files.createDirectories(root.resolve("8"));
        Files.createSymbolicLink(root.resolve("8/1"), adjacent);
        assertThrows(NoSuchFileException.class, () -> Publication.resolve(root, "8/1/1.png"));

        try (var publication = new Publication(plugin, root, () -> true, (status, size, nanos) -> {})) {
            var tile = handler(publication, "tile");
            for (var query : List.of(Map.<String, String>of(), Map.of("path", "8/1/1.png"),
                    Map.of("path", "8/9/9.png"))) {
                var response = send(tile, GET, query, Map.of());
                assertEquals(404, response.responseCode);
                assertNull(response.responseBody);
            }
            Path metadata = root.resolve("metadata.json");
            var metadataHandler = handler(publication, "metadata.json");
            Files.write(metadata, new byte[65_537]);
            assertEquals(503, send(metadataHandler, GET, Map.of(), Map.of()).responseCode);
            Files.write(metadata, new byte[0]);
            assertEquals(503, send(metadataHandler, GET, Map.of(), Map.of()).responseCode);
            Files.write(metadata, new byte[65_536]);
            assertEquals(65_536, send(metadataHandler, GET, Map.of(), Map.of()).responseBody.length);
        }
    }

    @Test
    public void boundsConcurrentRequestsAndReleasesSlots() throws Exception {
        OZToolsNativeWebAccess.setRoutesEnabled(true);
        Path root = temporary.getRoot().toPath();
        Files.writeString(root.resolve("metadata.json"), "{}");
        var entered = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        try (var publication = new Publication(plugin, root, () -> {
            entered.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
                return true;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }, (status, size, nanos) -> {}); var workers = Executors.newFixedThreadPool(5)) {
            var callback = handler(publication, "metadata.json");
            var running = new ArrayList<Future<HttpRequestEvent>>();
            try {
                for (int i = 0; i < 4; i++) {
                    running.add(workers.submit(() -> send(callback, GET, Map.of(), Map.of())));
                }
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var excess = workers.submit(() -> send(callback, GET, Map.of(), Map.of()));
                var response = excess.get(5, TimeUnit.SECONDS);
                assertEquals(503, response.responseCode);
                assertEquals("no-store", response.responseHeaders.get("Cache-Control"));
                assertNull(response.responseBody);
            } finally {
                release.countDown();
            }
            for (var pending : running) assertEquals(200, pending.get(5, TimeUnit.SECONDS).responseCode);
            assertEquals(200, send(callback, GET, Map.of(), Map.of()).responseCode);
        }
    }

    private WebserverHandler handler(Publication publication, String name) {
        if (!net.jiw.unity.runtime.PluginManager.paths.contains(name)) return null;
        return event -> {
            event.path = Publication.ROOT + name;
            publication.onRequest(event);
        };
    }

    private static HttpRequestEvent send(WebserverHandler callback, HttpRequestEvent.HttpMethod method,
            Map<String, String> query, Map<String, String> headers) {
        var event = new HttpRequestEvent(method, query, headers);
        callback.onRequest(event);
        return event;
    }

    private record Observation(int status, int bytes) {}
}
