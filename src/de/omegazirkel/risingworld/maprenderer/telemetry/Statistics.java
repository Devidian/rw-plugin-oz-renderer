package de.omegazirkel.risingworld.maprenderer.telemetry;

import com.google.gson.Gson;
import de.omegazirkel.risingworld.maprenderer.PluginSettings;
import de.omegazirkel.risingworld.maprenderer.render.TileKey;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.*;
import static de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric.*;
import java.lang.management.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Only the renderer executor accesses SQLite. Request threads update a fixed-size accumulator. */
public final class Statistics {
    private static final long HOUR = 3_600_000L;
    private static final Gson JSON = new Gson();
    private final Connection db;
    private final PluginSettings settings;
    private final Object lock = new Object();
    private Sample current = new Sample();
    private long start, lastSample, cleanup, gcCount = -1, gcMs = -1;
    private int retention;
    private String config;

    public Statistics(Connection db, PluginSettings settings) throws SQLException {
        this.db = db;
        this.settings = settings;
        try (var s = db.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS stats_hour(time INTEGER PRIMARY KEY, data TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS stats(time INTEGER PRIMARY KEY, config TEXT, data TEXT)");
        }
    }

    public void response(int status, int bytes, long nanos) {
        if (!settings.statisticsEnabled()) return;
        synchronized (lock) {
            current.add(HTTP_REQUESTS, 1);
            current.add(HTTP_MIB, bytes / 1048576d);
            current.duration(true, nanos);
            if (status == 304) current.add(HTTP_304, 1);
            if (status >= 400) current.add(HTTP_ERRORS, 1);
        }
    }

    public void rendered(TileKey key, long duration, long cpu, boolean error, boolean retry) {
        if (!settings.statisticsEnabled()) return;
        synchronized (lock) {
            if (retry) current.add(RENDER_RETRIES, 1);
            if (error) current.add(RENDER_ERRORS, 1);
            if (key != null) {
                current.add(key.zoom() < 8 ? PYRAMID_TILES :
                    key.layer() == TileKey.Layer.TERRAIN ? TERRAIN_TILES : SATELLITE_TILES, 1);
                current.duration(false, duration);
            }
            if (cpu >= 0) current.add(WORKER_CPU_MS, cpu / 1e6);
            current.add(ACTIVE_RENDER_MS, duration / 1e6);
        }
    }

    public void tick(long now, Status status) throws SQLException {
        if (now >= cleanup || retention != settings.statisticsRetentionDays()) {
            retention = settings.statisticsRetentionDays();
            long cutoff = now - retention * 86400000L;
            try (var s = db.prepareStatement("DELETE FROM stats_hour WHERE time IN (SELECT time FROM stats_hour WHERE time < ? LIMIT 256)")) {
                s.setLong(1, cutoff);
                s.executeUpdate();
            }
            try (var s = db.prepareStatement("DELETE FROM stats WHERE time IN (SELECT time FROM stats WHERE time < ? LIMIT 256)")) {
                s.setLong(1, cutoff);
                cleanup = now + (s.executeUpdate() == 256 ? 1000 : 60000);
            }
        }
        if (!settings.statisticsEnabled()) {
            if (start != 0) flush(now);
            return;
        }
        String limits = status.state() + "/" + status.reason() + "/" + settings.maxOnlinePlayers() + "/"
            + settings.tilesPerMinute() + "/" + settings.resumeDelaySeconds() + "/" + settings.workerCpuMillisPerMinute();
        if (start != 0 && now - start >= settings.statisticsAggregationSeconds() * 1000L) flush(now);
        if (start == 0) {
            start = now;
            config = limits;
            lastSample = 0;
        }
        if (start != 0 && !config.endsWith(limits)) config = config.split(" -> ")[0] + " -> " + limits;
        if (now - lastSample < 5000) return;
        lastSample = now;
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        var os = ManagementFactory.getOperatingSystemMXBean();
        double process = -1, system = -1;
        if (os instanceof com.sun.management.OperatingSystemMXBean bean) {
            process = bean.getProcessCpuLoad() * 100;
            system = bean.getCpuLoad() * 100;
        }
        long count = 0, ms = 0;
        var collectors = ManagementFactory.getGarbageCollectorMXBeans();
        if (collectors.isEmpty()) count = ms = -1;
        for (var gc : collectors) {
            long n = gc.getCollectionCount(), t = gc.getCollectionTime();
            count = n < 0 || count < 0 ? -1 : count + n;
            ms = t < 0 || ms < 0 ? -1 : ms + t;
        }
        synchronized (lock) {
            current.gauge(ONLINE_PLAYERS, status.onlinePlayers());
            if (status.pendingWork() != null) current.gauge(PENDING_WORK, status.pendingWork());
            current.gauge(HEAP_USED_MIB, heap.getUsed()/1048576d);
            current.gauge(HEAP_COMMITTED_MIB, heap.getCommitted()/1048576d);
            current.gauge(PROCESS_CPU_PERCENT, process);
            current.gauge(SYSTEM_CPU_PERCENT, system);
            if (gcCount >= 0) current.add(GC_COUNT, count - gcCount);
            if (gcMs >= 0) current.add(GC_MS, ms - gcMs);
            gcCount = count;
            gcMs = ms;
        }
    }

    public void flush(long now) throws SQLException {
        if (start == 0 || now <= start) return;
        Sample sample;
        synchronized (lock) {
            sample = current;
            current = new Sample();
        }
        sample.elapsed = now - start;
        for (var metric : List.of(TERRAIN_TILES,SATELLITE_TILES,PYRAMID_TILES,RENDER_ERRORS,RENDER_RETRIES,
                ACTIVE_RENDER_MS,HTTP_REQUESTS,HTTP_ERRORS,HTTP_MIB,HTTP_304)) sample.add(metric, 0);
        try (var s = db.prepareStatement("INSERT INTO stats VALUES(?,?,?)")) {
            s.setLong(1, start);
            s.setString(2, config);
            s.setString(3, JSON.toJson(sample));
            s.executeUpdate();
            long completed = start;
            start = 0;
            // Each hour is sealed only once all its source buckets have closed.
            if (completed / HOUR != now / HOUR) seal(completed - completed % HOUR);
        } catch (SQLException e) {
            if (start != 0) synchronized (lock) { current.merge(sample); }
            throw e;
        }
    }

    private void seal(long hour) throws SQLException {
        Sample aggregate = new Sample();
        try (var read = db.prepareStatement("SELECT data FROM stats WHERE time >= ? AND time < ?");
             var write = db.prepareStatement("INSERT OR REPLACE INTO stats_hour VALUES(?,?)")) {
            read.setLong(1, hour);
            read.setLong(2, hour + HOUR);
            try (var rows = read.executeQuery()) {
                while (rows.next()) aggregate.merge(JSON.fromJson(rows.getString(1), Sample.class));
            }
            write.setLong(1, hour);
            write.setString(2, JSON.toJson(aggregate));
            write.executeUpdate();
        }
    }

    private void collect(PreparedStatement query, long begin, long end, Sample bin) throws SQLException {
        if (end <= begin) return;
        query.setLong(1, begin);
        query.setLong(2, end);
        try (var rows = query.executeQuery()) {
            while (rows.next()) {
                if (Thread.currentThread().isInterrupted()) throw new SQLException("History cancelled");
                bin.merge(JSON.fromJson(rows.getString(1), Sample.class));
            }
        }
    }

    public History history(Instant from, Instant to, int points) throws SQLException {
        int n = Math.clamp(points, 1, 180);
        long end = to.toEpochMilli();
        long begin = Math.max(from.toEpochMilli(), System.currentTimeMillis() - settings.statisticsRetentionDays()*86400000L);
        if (end <= begin) return new History(List.of(), Map.of());
        n = (int)Math.min(n, end - begin);
        long span = end - begin;
        Sample total = new Sample();
        List<Bucket> buckets = new ArrayList<>();
        try (var raw = db.prepareStatement("SELECT data FROM stats WHERE time >= ? AND time < ?");
             var hours = db.prepareStatement("SELECT time,data FROM stats_hour WHERE time >= ? AND time < ? ORDER BY time")) {
            for (int i = 0; i < n; i++) {
                long left = begin + (i*span + n - 1)/n;
                long right = begin + ((i+1)*span + n - 1)/n;
                Sample bin = new Sample();
                long cursor = left;
                if (right - left >= HOUR) {
                    hours.setLong(1, left);
                    hours.setLong(2, right - HOUR + 1);
                    try (var rows = hours.executeQuery()) {
                        while (rows.next()) {
                            long hour = rows.getLong(1);
                            collect(raw, cursor, hour, bin);
                            bin.merge(JSON.fromJson(rows.getString(2), Sample.class));
                            cursor = hour + HOUR;
                        }
                    }
                }
                collect(raw, cursor, right, bin);
                total.merge(bin);
                buckets.add(new Bucket(Instant.ofEpochMilli(left), bin.values()));
            }
        }
        return new History(buckets, total.values());
    }
}
