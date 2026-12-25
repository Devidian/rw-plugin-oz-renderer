package de.omegazirkel.risingworld.maprenderer.ui;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/** Read-only, world-scoped data for the renderer administration UI. */
public interface RendererAdminData {
    /** Returns a maintained snapshot. No database or filesystem access. */
    Status status();

    /**
     * Query off the game thread. Return at most maxPoints aligned buckets, ordered by
     * start time, for [from, to). Aggregate summaries from the underlying observations
     * over the requested period. In particular, never average bucket percentiles.
     */
    CompletionStage<History> history(Instant from, Instant to, int maxPoints);

    enum State { RUNNING, IDLE, PAUSED, DISABLED, UNAVAILABLE }
    enum Reason { NONE, PLAYER_LIMIT, RESUME_DELAY, PROVIDER_UNAVAILABLE, RENDERING_DISABLED, CPU_BUDGET, ERROR }

    /** Null measurement fields mean unavailable. Effective configured limits come from PluginSettings. */
    record Status(State state, Reason reason, boolean providerAvailable, int onlinePlayers,
            Double tilesPerMinute, Long pendingWork, Long terrainTiles, Long satelliteTiles,
            Instant lastSuccess, Long publishedBytes, boolean httpAvailable, String mapEndpoint) {}

    /** Rates and durations are in the units encoded in their names. */
    enum Metric {
        TILES_PER_MINUTE, TERRAIN_TILES, SATELLITE_TILES, PYRAMID_TILES, PENDING_WORK,
        RENDER_AVG_MS, RENDER_P95_MS, RENDER_MAX_MS, WORKER_CPU_MS, ACTIVE_RENDER_MS,
        RENDER_ERRORS, RENDER_RETRIES, ONLINE_PLAYERS, PROCESS_CPU_PERCENT, SYSTEM_CPU_PERCENT,
        HEAP_USED_MIB, HEAP_COMMITTED_MIB, GC_COUNT, GC_MS, GAME_TICK_MS,
        HTTP_REQUESTS, HTTP_REQUESTS_PER_MINUTE, HTTP_MIB, HTTP_AVG_MS, HTTP_P95_MS, HTTP_304, HTTP_ERRORS
    }

    /** Omit unavailable observations; zero is a measured value. */
    record Bucket(Instant start, Map<Metric, Double> values) {
        public Bucket {
            values = Map.copyOf(values);
        }
    }

    record History(List<Bucket> buckets, Map<Metric, Double> summary) {
        public History {
            buckets = List.copyOf(buckets);
            summary = Map.copyOf(summary);
        }
    }
}
