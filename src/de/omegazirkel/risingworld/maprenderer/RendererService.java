package de.omegazirkel.risingworld.maprenderer;

import net.risingworld.api.events.general.HttpRequestEvent;
import de.omegazirkel.risingworld.maprenderer.http.Publication;
import de.omegazirkel.risingworld.maprenderer.render.*;
import de.omegazirkel.risingworld.maprenderer.telemetry.Statistics;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData;
import de.omegazirkel.risingworld.maprenderer.worker.*;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge;
import de.omegazirkel.risingworld.tools.db.SQLiteConnectionFactory;
import net.risingworld.api.World;
import java.lang.management.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Owns one worker, one world and at most one outstanding dashboard query. */
public final class RendererService implements RendererAdminData, AutoCloseable {
    private final Database database;
    private final PluginSettings settings;
    @FunctionalInterface interface Database { Connection open() throws java.sql.SQLException; }
    private final Path root;
    private final Budget budget = new Budget();
    private final Publication http;
    private final Runnable unregisterTiles;
    private final java.util.concurrent.atomic.AtomicBoolean testRequested = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile Map<String,String> diagnostics = Map.of();

    public Map<String,String> diagnostics() { return diagnostics; }

    public void testPublication() {
        diagnostics = Map.of("test", "pending");
        testRequested.set(true);
    }
    private final Thread worker;
    private final AtomicReference<Query> request = new AtomicReference<>();
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private volatile boolean closed;
    private volatile int online = -1;
    private volatile Status snapshot;
    private volatile Statistics stats;
    private MapDataBridge.Session session;
    private long nextPoll, retryAt, nextStats;
    private int failures;
    private boolean idle;
    private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();

    private record Query(Instant from, Instant to, int points, CompletableFuture<History> result) {}

    public RendererService(MapRenderer plugin, PluginSettings settings) {
        this(plugin, settings, "world-" + UUID.nameUUIDFromBytes(World.getName().getBytes(StandardCharsets.UTF_8)));
    }

    private RendererService(MapRenderer plugin, PluginSettings settings, String world) {
        this(plugin, settings, Path.of(plugin.getPath(), world), () -> SQLiteConnectionFactory.open(plugin, world));
    }

    RendererService(MapRenderer plugin, PluginSettings settings, Path root, Database database) {
        this.settings = settings;
        this.root = root;
        this.database = database;
        http = new Publication(plugin, root, () -> settings.publishMap, (status, size, nanos) -> {
            Statistics active = stats;
            if (active != null) active.response(status, size, nanos);
        });
        snapshot = new Status(State.UNAVAILABLE, Reason.PROVIDER_UNAVAILABLE, false, 0,
            null, null, null, null, null, null, false, Publication.ROOT);
        try {
            unregisterTiles = de.omegazirkel.risingworld.tools.bridge.MapTileBridge.register(http::read, plugin::isMainThread);
        } catch (RuntimeException | LinkageError failure) {
            http.close();
            throw failure;
        }
        try {
            worker = Thread.ofPlatform().daemon().name("OZ Map Renderer").start(this::run);
        } catch (RuntimeException | Error failure) {
            unregisterTiles.run();
            http.close();
            throw failure;
        }
    }

    public void onHttpRequest(HttpRequestEvent event) {
        http.onRequest(event);
    }

    public synchronized void players(int count) {
        online = count;
        budget.players(count, settings.maxOnlinePlayers(), System.nanoTime());
    }

    private synchronized Reason eligibility() {
        long now = System.nanoTime();
        if (online < 0) return Reason.PLAYER_LIMIT;
        budget.players(online, settings.maxOnlinePlayers(), now);
        return budget.reason(now, settings.renderingEnabled(), settings.resumeDelaySeconds());
    }

    @Override public Status status() { return snapshot; }

    @Override public CompletionStage<History> history(Instant from, Instant to, int points) {
        Query query = new Query(from, to, points, new CompletableFuture<>());
        if (closed || !request.compareAndSet(null, query)) return CompletableFuture.failedFuture(
            new IllegalStateException("Renderer unavailable or history query pending"));
        if (closed && request.compareAndSet(query, null)) query.result.cancel(false);
        return query.result;
    }

    private void run() {
        try {
            while (!closed) {
                try (Connection db = database.open()) {
                    Atlas atlas = new Atlas(db, root, settings.serverId);
                    Work work = new Work(new TileRenderer(root), atlas);
                    stats = new Statistics(db, settings);
                    try {
                        while (!closed) {
                            update(atlas, work);
                            if (testRequested.getAndSet(false)) diagnostics = PublicationCheck.run(db, http);
                            if (closed) break;
                            // Avoid rounding 120 ms (500/min) up to three fixed 50 ms polls.
                            long wait = snapshot.state() == State.RUNNING || snapshot.reason() == Reason.CPU_BUDGET
                                ? budget.remainingNanos(System.nanoTime(), settings.tilesPerMinute(),
                                    settings.workerCpuMillisPerMinute())
                                : 500_000_000L;
                            TimeUnit.NANOSECONDS.sleep(Math.clamp(wait, 1_000_000L, 500_000_000L));
                        }
                    } finally {
                        stats.flush(System.currentTimeMillis());
                    }
                } catch (InterruptedException stopped) {
                    break;
                } catch (Exception failure) {
                    snapshot = new Status(State.UNAVAILABLE, Reason.ERROR, false, online,
                        null, null, null, null, null, null, http.available(), Publication.ROOT);
                    if (closed) break;
                    System.err.println("OZ Map Renderer storage unavailable: " + failure);
                    try { Thread.sleep(10000); } catch (InterruptedException stop) { break; }
                } finally {
                    stats = null;
                    if (session != null) session.close();
                    session = null;
                }
            }
        } finally {
            Query query = request.getAndSet(null);
            if (query != null) query.result.cancel(false);
        }
    }

    private void update(Atlas atlas, Work work) throws Exception {
        long now = System.nanoTime();
        Reason reason = eligibility();
        if (session == null || !session.isCurrent()) {
            session = MapDataBridge.acquire().orElse(null);
            idle = false;
        }
        if (reason == Reason.NONE && session == null) reason = Reason.PROVIDER_UNAVAILABLE;
        if (reason == Reason.NONE && failures > 0 && now - retryAt < 0) reason = Reason.ERROR;
        boolean render = false;
        if (reason == Reason.NONE && (!idle || now - nextPoll >= 0)) {
            if (budget.ready(now, settings.tilesPerMinute(), settings.workerCpuMillisPerMinute())) {
                render = true;
            } else if (budget.ready(now, settings.tilesPerMinute(), 0)) reason = Reason.CPU_BUDGET;
        }
        State state = switch (reason) {
            case NONE -> idle ? State.IDLE : State.RUNNING;
            case RENDERING_DISABLED -> State.DISABLED;
            case PROVIDER_UNAVAILABLE, ERROR -> State.UNAVAILABLE;
            default -> State.PAUSED;
        };
        while (!recent.isEmpty() && now - recent.peek() >= 60_000_000_000L) recent.remove();
        snapshot = new Status(state, reason, session != null, online, (double)recent.size(),
            (long)work.pending(), atlas.terrain(), atlas.satellite(), atlas.last(), atlas.bytes(),
            http.available(), Publication.ROOT);
        if (now - nextStats >= 0 || render) {
            stats.tick(System.currentTimeMillis(), snapshot);
            nextStats = now + 500_000_000L;
        }
        if (render && !closed && eligibility() == Reason.NONE) attempt(work);
        Query query = request.get();
        if (query != null) {
            try { query.result.complete(stats.history(query.from, query.to, query.points)); }
            catch (Exception e) { query.result.completeExceptionally(e); }
            finally { request.compareAndSet(query, null); }
        }
    }

    private long cpu() {
        return threads.isCurrentThreadCpuTimeSupported() && threads.isThreadCpuTimeEnabled()
            ? threads.getCurrentThreadCpuTime() : -1;
    }

    private void attempt(Work work) {
        long start = System.nanoTime(), before = cpu();
        TileKey key = null;
        boolean retry = failures > 0;
        try {
            key = work.step(session);
            idle = key == null;
            if (idle) nextPoll = System.nanoTime() + 5_000_000_000L;
            else recent.add(start);
            failures = 0;
        } catch (Exception failure) {
            failures = Math.min(failures + 1, 7);
            retryAt = System.nanoTime() + Math.min(60, 1 << failures) * 1_000_000_000L;
            if (failures == 1 || failures == 7) System.err.println("OZ Map Renderer retry: " + failure);
        } finally {
            long end = System.nanoTime(), after = cpu();
            long cost = before < 0 || after < 0 ? -1 : after - before;
            budget.finish(start, end, cost);
            stats.rendered(key, end - start, cost, failures > 0 || work.sourceDeferred(), retry);
        }
    }

    @Override public void close() {
        closed = true;
        unregisterTiles.run();
        worker.interrupt();
        try { http.close(); }
        finally {
            try {
                if (!worker.join(java.time.Duration.ofSeconds(3)))
                    System.err.println("OZ Map Renderer worker is still completing a bounded operation");
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
}
