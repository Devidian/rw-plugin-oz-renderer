package de.omegazirkel.risingworld.maprenderer.ui;

import static org.junit.Assert.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Bucket;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.History;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric;
import org.junit.Test;

public class RendererChartTest {
    private static final Instant START = Instant.parse("2026-12-24T00:00:00Z");
    private static final Instant STOP = START.plusSeconds(60);

    @Test
    public void zeroIsPlottedAndMissingValuesDoNotShiftOtherObservations() {
        var history = new History(List.of(
                bucket(0, Map.of(Metric.TILES_PER_MINUTE, 0.0)),
                bucket(15, Map.of()),
                bucket(30, Map.of(Metric.TILES_PER_MINUTE, Double.NaN, Metric.ONLINE_PLAYERS, 3.0)),
                bucket(45, Map.of(Metric.TILES_PER_MINUTE, 20.0, Metric.ONLINE_PLAYERS, 4.0)),
                bucket(60, Map.of(Metric.TILES_PER_MINUTE, 500.0))), Map.of());

        RendererChart tiles = RendererChart.from(history, Metric.TILES_PER_MINUTE, START, STOP, 60);
        RendererChart players = RendererChart.from(history, Metric.ONLINE_PLAYERS, START, STOP, 60);

        assertEquals(2, tiles.bars().size());
        assertEquals(0.0, tiles.bars().getFirst().value(), 0.0);
        assertEquals(.75f, tiles.bars().getLast().position(), .0001f);
        assertEquals(20, tiles.upperBound(), 0.0);
        assertEquals(.50f, players.bars().getFirst().position(), .0001f);
        assertEquals(tiles.bars().getLast().position(), players.bars().getLast().position(), .0001f);
        assertTrue(RendererChart.from(history, Metric.GAME_TICK_MS, START, STOP, 60).bars().isEmpty());
    }

    @Test
    public void snapshotsAreImmutableAndChartSizeIsBounded() {
        var observations = new HashMap<>(Map.of(Metric.ONLINE_PLAYERS, 1.0));
        var buckets = new ArrayList<>(List.of(bucket(0, observations), bucket(1, observations)));
        var history = new History(buckets, observations);
        observations.clear();
        buckets.clear();

        assertEquals(2, history.buckets().size());
        assertEquals(1.0, history.summary().get(Metric.ONLINE_PLAYERS), 0.0);
        assertEquals(1, RendererChart.from(history, Metric.ONLINE_PLAYERS, START, STOP, 1).bars().size());
    }

    private static Bucket bucket(int offset, Map<Metric, Double> values) {
        return new Bucket(START.plusSeconds(offset), values);
    }
}
