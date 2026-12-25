package de.omegazirkel.risingworld.maprenderer.telemetry;

import static de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric.*;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric;
import java.util.EnumMap;
import java.util.Map;

/** Merge observation counts, sums and log histograms before calculating display values. */
final class Sample {
    private final Map<Metric, Double> totals = new EnumMap<>(Metric.class);
    private final Map<Metric, Long> weights = new EnumMap<>(Metric.class);
    private final long[] render = new long[48], http = new long[48];
    long elapsed;

    void add(Metric key, double value) {
        if (Double.isFinite(value) && value >= 0) totals.merge(key, value, Double::sum);
    }

    void gauge(Metric key, double value) {
        if (!Double.isFinite(value) || value < 0) return;
        add(key, value);
        weights.merge(key, 1L, Long::sum);
    }

    void duration(boolean request, long nanos) {
        long[] bins = request ? http : render;
        bins[Math.min(47, 64 - Long.numberOfLeadingZeros(Math.max(0, nanos - 1)))]++;
        gauge(request ? HTTP_AVG_MS : RENDER_AVG_MS, nanos / 1e6);
        if (!request) totals.merge(RENDER_MAX_MS, nanos / 1e6, Math::max);
    }

    void merge(Sample source) {
        elapsed += source.elapsed;
        source.totals.forEach((key, value) -> {
            if (key == RENDER_MAX_MS) totals.merge(key, value, Math::max);
            else add(key, value);
        });
        source.weights.forEach((key, value) -> weights.merge(key, value, Long::sum));
        for (int i = 0; i < render.length; i++) {
            render[i] += source.render[i];
            http[i] += source.http[i];
        }
    }

    private void percentile(Map<Metric, Double> result, Metric mean, Metric p95, long[] bins) {
        long rank = (long)Math.ceil(weights.getOrDefault(mean, 0L) * .95);
        if (rank == 0) return;
        for (int i = 0; i < bins.length; i++) {
            rank -= bins[i];
            if (rank <= 0) {
                result.put(p95, (1L << i) / 1e6);
                return;
            }
        }
    }

    Map<Metric, Double> values() {
        var result = new EnumMap<Metric, Double>(Metric.class);
        totals.forEach((key, value) -> result.put(key, value / weights.getOrDefault(key, 1L)));
        percentile(result, RENDER_AVG_MS, RENDER_P95_MS, render);
        percentile(result, HTTP_AVG_MS, HTTP_P95_MS, http);
        if (elapsed > 0) {
            double minutes = elapsed / 60000.0;
            result.put(TILES_PER_MINUTE, (totals.getOrDefault(TERRAIN_TILES, 0d)
                + totals.getOrDefault(SATELLITE_TILES, 0d) + totals.getOrDefault(PYRAMID_TILES, 0d)) / minutes);
            result.put(HTTP_REQUESTS_PER_MINUTE, totals.getOrDefault(HTTP_REQUESTS, 0d) / minutes);
        }
        return result;
    }
}
