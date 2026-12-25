package de.omegazirkel.risingworld.maprenderer.ui;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.History;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric;

/** Positions observations on the requested time axis, leaving missing buckets blank. */
record RendererChart(List<Bar> bars, double upperBound) {
    record Bar(Instant time, float position, double value) {}

    static RendererChart from(History history, Metric metric, Instant from, Instant to, int limit) {
        long span = Duration.between(from, to).toMillis();
        if (span <= 0) return new RendererChart(List.of(), 0);
        List<Bar> bars = new ArrayList<>();
        double upper = 0;
        var buckets = history.buckets();
        for (int i = 0; i < Math.min(limit, buckets.size()); i++) {
            var bucket = buckets.get(i);
            Instant start = bucket.start();
            Double value = bucket.values().get(metric);
            if (start.isBefore(from) || !start.isBefore(to) || !isMeasured(value)) continue;
            float position = (float) Duration.between(from, start).toMillis() / span;
            bars.add(new Bar(start, position, value));
            upper = Math.max(upper, value);
        }
        return new RendererChart(List.copyOf(bars), upper);
    }

    static boolean isMeasured(Double value) {
        return value != null && Double.isFinite(value) && value >= 0;
    }
}
