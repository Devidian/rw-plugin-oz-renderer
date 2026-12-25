package de.omegazirkel.risingworld.maprenderer.telemetry;

import static de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class SampleTest {
    @Test
    public void mergesRawCountsAndHistogramsBeforeComputingSummary() {
        var shortBucket = new Sample();
        shortBucket.elapsed = 20_000;
        for (int i = 0; i < 19; i++) shortBucket.duration(false, 1_048_576);
        shortBucket.duration(true, 4_194_304);
        shortBucket.gauge(ONLINE_PLAYERS, 0);
        shortBucket.gauge(ONLINE_PLAYERS, 2);
        shortBucket.add(TERRAIN_TILES, 3);

        var longBucket = new Sample();
        longBucket.elapsed = 40_000;
        longBucket.duration(false, 16_777_216);
        longBucket.duration(true, 8_388_608);
        longBucket.gauge(ONLINE_PLAYERS, 10);
        longBucket.add(SATELLITE_TILES, 4);
        longBucket.add(PYRAMID_TILES, 5);
        longBucket.add(HTTP_REQUESTS, 2);

        var merged = new Sample();
        merged.merge(shortBucket);
        merged.merge(longBucket);
        var values = merged.values();
        assertEquals(1.048576, values.get(RENDER_P95_MS), 0.000001);
        assertEquals(1.835008, values.get(RENDER_AVG_MS), 0.000001);
        assertEquals(16.777216, values.get(RENDER_MAX_MS), 0.000001);
        assertEquals(8.388608, values.get(HTTP_P95_MS), 0.000001);
        assertEquals(6.291456, values.get(HTTP_AVG_MS), 0.000001);
        assertEquals(4, values.get(ONLINE_PLAYERS), 0);
        assertEquals(12, values.get(TILES_PER_MINUTE), 0);
        assertEquals(2, values.get(HTTP_REQUESTS_PER_MINUTE), 0);
    }

    @Test
    public void distinguishesMissingObservationsFromMeasuredZero() {
        var sample = new Sample();
        sample.gauge(ONLINE_PLAYERS, 0);
        sample.gauge(PROCESS_CPU_PERCENT, -1);
        sample.gauge(SYSTEM_CPU_PERCENT, Double.NaN);
        sample.add(WORKER_CPU_MS, Double.POSITIVE_INFINITY);
        var values = sample.values();
        assertEquals(0, values.get(ONLINE_PLAYERS), 0);
        assertFalse(values.containsKey(PROCESS_CPU_PERCENT));
        assertFalse(values.containsKey(SYSTEM_CPU_PERCENT));
        assertFalse(values.containsKey(WORKER_CPU_MS));
        assertFalse(values.containsKey(RENDER_P95_MS));
        assertFalse(values.containsKey(HTTP_P95_MS));
    }
}
