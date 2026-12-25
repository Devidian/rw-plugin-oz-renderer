package de.omegazirkel.risingworld.maprenderer;

import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.*;
import static de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric.*;
import static org.junit.Assert.*;

import de.omegazirkel.risingworld.maprenderer.render.TileKey;
import de.omegazirkel.risingworld.maprenderer.telemetry.Statistics;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Reason;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.State;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Status;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class StatisticsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private final PluginSettings settings = PluginSettings.getInstance(new MapRenderer());

    @Test
    public void persistsWorldBucketsAndAggregatesRawObservationsWhenReopened() throws Exception {
        String url = "jdbc:sqlite:" + temporary.getRoot().toPath().resolve("world.db");
        Instant from = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(40);
        long start = from.toEpochMilli();
        settings.apply(Map.of("renderingEnabled", "true", "maxOnlinePlayers", "0", "tilesPerMinute", "60", "statisticsAggregationSeconds", "10"));
        try (var db = DriverManager.getConnection(url)) {
            var statistics = new Statistics(db, settings);
            statistics.tick(start, status(State.RUNNING, Reason.NONE, 0));
            for (int i = 0; i < 19; i++) {
                statistics.rendered(TileKey.forChunk(TERRAIN, 0, 0), 1_048_576, -1, false, false);
            }
            statistics.response(200, 1_048_576, 2_097_152);
            statistics.tick(start + 10_000, status(State.PAUSED, Reason.PLAYER_LIMIT, 2));
            statistics.rendered(TileKey.forChunk(SATELLITE, 0, 0).parent(), 16_777_216, 1_000_000, false, true);
            statistics.rendered(null, 500_000, -1, true, false);
            statistics.response(304, 0, 4_194_304);
            statistics.response(503, 0, 8_388_608);
            statistics.flush(start + 20_000);

            try (var statement = db.createStatement();
                 var rows = statement.executeQuery("SELECT config FROM stats ORDER BY time")) {
                assertTrue(rows.next());
                assertEquals("RUNNING/NONE/0/60/60/0", rows.getString(1));
                assertTrue(rows.next());
                assertEquals("PAUSED/PLAYER_LIMIT/0/60/60/0", rows.getString(1));
                assertFalse(rows.next());
            }
        }

        try (var db = DriverManager.getConnection(url);
             var other = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var reopened = new Statistics(db, settings);
            var history = reopened.history(from, from.plusSeconds(30), 3);
            var values = history.summary();
            assertEquals(3, history.buckets().size());
            assertEquals(from.plusSeconds(10), history.buckets().get(1).start());
            assertTrue(history.buckets().get(2).values().isEmpty());
            assertEquals(19, values.get(TERRAIN_TILES), 0);
            assertEquals(1, values.get(PYRAMID_TILES), 0);
            assertEquals(60, values.get(TILES_PER_MINUTE), 0);
            assertEquals(1.048576, values.get(RENDER_P95_MS), 0.000001);
            assertEquals(1.835008, values.get(RENDER_AVG_MS), 0.000001);
            assertEquals(16.777216, values.get(RENDER_MAX_MS), 0.000001);
            assertEquals(1, values.get(WORKER_CPU_MS), 0);
            assertEquals(1, values.get(RENDER_RETRIES), 0);
            assertEquals(1, values.get(RENDER_ERRORS), 0);
            assertEquals(3, values.get(HTTP_REQUESTS), 0);
            assertEquals(9, values.get(HTTP_REQUESTS_PER_MINUTE), 0);
            assertEquals(1, values.get(HTTP_MIB), 0);
            assertEquals(1, values.get(HTTP_304), 0);
            assertEquals(1, values.get(HTTP_ERRORS), 0);
            assertEquals(8.388608, values.get(HTTP_P95_MS), 0.000001);
            assertEquals(1, values.get(ONLINE_PLAYERS), 0);
            assertTrue(values.containsKey(HEAP_USED_MIB));
            assertFalse(values.containsKey(PENDING_WORK));
            assertFalse(values.containsKey(GAME_TICK_MS));
            var tiny = reopened.history(from, from.plusMillis(4), 3);
            assertTrue(tiny.buckets().stream().allMatch(b -> b.start().isBefore(from.plusMillis(4))));
            assertEquals(180, reopened.history(from, from.plusSeconds(30), 1_000).buckets().size());
            assertTrue(new Statistics(other, settings).history(from, from.plusSeconds(30), 3).summary().isEmpty());
        }
    }

    @Test
    public void collectsBaselineWhileRenderingDisabledAndStopsWhenStatisticsAreDisabled() throws Exception {
        Instant from = Instant.now().minusSeconds(30);
        long start = from.toEpochMilli();
        settings.apply(Map.of("renderingEnabled", "false"));
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var statistics = new Statistics(db, settings);
            var disabled = status(State.DISABLED, Reason.RENDERING_DISABLED, 4);
            statistics.tick(start, disabled);
            statistics.response(200, 12, 100);
            settings.apply(Map.of("renderingEnabled", "false", "statisticsEnabled", "false"));
            statistics.tick(start + 5_000, disabled);
            statistics.response(503, 0, 200);
            statistics.rendered(TileKey.forChunk(TERRAIN, 0, 0), 1_000, 500, false, false);
            statistics.tick(start + 10_000, disabled);
            statistics.flush(start + 15_000);

            var values = statistics.history(from, from.plusSeconds(20), 2).summary();
            assertEquals(4, values.get(ONLINE_PLAYERS), 0);
            assertTrue(values.containsKey(HEAP_COMMITTED_MIB));
            assertEquals(0, values.get(TERRAIN_TILES), 0);
            assertEquals(1, values.get(HTTP_REQUESTS), 0);
            assertEquals(0, values.get(HTTP_ERRORS), 0);
            assertEquals(1, count(db));
        }
    }

    @Test
    public void failedFlushKeepsObservationsAndRetriesWithoutDuplicatingTheBucket() throws Exception {
        Instant from = Instant.now().minusSeconds(30);
        long start = from.toEpochMilli();
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
             var statement = db.createStatement()) {
            var statistics = new Statistics(db, settings);
            statistics.tick(start, status(State.IDLE, Reason.NONE, 0));
            statistics.response(200, 1_048_576, 1_048_576);
            statement.execute("CREATE TRIGGER reject_stats BEFORE INSERT ON stats "
                + "BEGIN SELECT RAISE(ABORT, 'statistics write failed'); END");
            assertThrows(SQLException.class, () -> statistics.flush(start + 5_000));
            assertEquals(0, count(db));

            statistics.response(304, 0, 4_194_304);
            statement.execute("DROP TRIGGER reject_stats");
            statistics.flush(start + 10_000);
            statistics.flush(start + 15_000);
            var values = statistics.history(from, from.plusSeconds(20), 1).summary();
            assertEquals(1, count(db));
            assertEquals(2, values.get(HTTP_REQUESTS), 0);
            assertEquals(12, values.get(HTTP_REQUESTS_PER_MINUTE), 0);
            assertEquals(1, values.get(HTTP_MIB), 0);
            assertEquals(1, values.get(HTTP_304), 0);
            assertEquals(2.62144, values.get(HTTP_AVG_MS), 0.000001);
        }
    }

    @Test
    public void retentionCleanupIsBoundedAndAppliesChangesEvenWhileCollectionIsDisabled() throws Exception {
        long now = System.currentTimeMillis();
        long day = 86_400_000L;
        settings.apply(Map.of("statisticsEnabled", "false"));
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var statistics = new Statistics(db, settings);
            try (var insert = db.prepareStatement("INSERT INTO stats VALUES(?,'test','{}')")) {
                for (int i = 0; i < 257; i++) {
                    insert.setLong(1, now - 8 * day - i);
                    insert.executeUpdate();
                }
                insert.setLong(1, now - 2 * day);
                insert.executeUpdate();
                insert.setLong(1, now - 600_000);
                insert.executeUpdate();
            }

            var status = status(State.DISABLED, Reason.RENDERING_DISABLED, 0);
            statistics.tick(now, status);
            assertEquals(3, count(db));
            statistics.tick(now + 999, status);
            assertEquals(3, count(db));
            statistics.tick(now + 1_000, status);
            assertEquals(2, count(db));
            settings.apply(Map.of("statisticsEnabled", "false", "statisticsRetentionDays", "1"));
            statistics.tick(now + 1_001, status);
            assertEquals(1, count(db));
        }
    }

    @Test
    public void completeHoursAndRawEdgesContributeOnce() throws Exception {
        Instant hour = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(3, ChronoUnit.HOURS);
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var statistics = new Statistics(db, settings);
            for (int i = -1; i <= 1; i++) {
                long time = hour.plusSeconds(i * 3600L).toEpochMilli();
                statistics.tick(time, status(State.IDLE, Reason.NONE, 0));
                statistics.response(200, 1, 1000000);
                statistics.flush(time + 3600000);
            }
            var history = statistics.history(hour.minusSeconds(1), hour.plusSeconds(3601), 1);
            assertEquals(2, history.summary().get(HTTP_REQUESTS), 0);
            assertEquals(1, history.summary().get(HTTP_AVG_MS), 0);
            assertEquals(2, history.buckets().getFirst().values().get(HTTP_REQUESTS), 0);
        }
    }

    private static Status status(State state, Reason reason, int players) {
        return new Status(state, reason, true, players, null, null, null, null, null, null, false, null);
    }

    private static int count(Connection db) throws SQLException {
        try (var statement = db.createStatement(); var rows = statement.executeQuery("SELECT count(*) FROM stats")) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }
}
