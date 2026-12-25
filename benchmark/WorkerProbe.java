package de.omegazirkel.risingworld.maprenderer;

import de.omegazirkel.risingworld.tools.bridge.MapDataBridge;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge.*;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Reason;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Opt-in paced workload using only synthetic rows and the test registry. */
public final class WorkerProbe {
    public static void main(String[] args) throws Exception {
        int rate = args.length == 0 ? 600 : Integer.parseInt(args[0]);
        if (rate < 60 || rate > 1200) throw new IllegalArgumentException("Probe rate must be 60–1200");
        Path root = Files.createTempDirectory("renderer-probe");
        var plugin = new MapRenderer();
        var settings = PluginSettings.getInstance(plugin);
        settings.apply(Map.of("renderingEnabled","true","maxOnlinePlayers","0","resumeDelaySeconds","2","tilesPerMinute",Integer.toString(rate),"statisticsAggregationSeconds","10"));
        var revision = new AtomicInteger();
        var source = new Provider() {
            public List<TerrainChunk> pollTerrain(int limit) {
                int n = revision.get();
                return List.of(new TerrainChunk(1,new TerrainVersion((n%8)*2,0,n,"h"+n),
                    ByteBuffer.allocate(4096), ByteBuffer.allocate(1024), null, null));
            }
            public Optional<TerrainChunk> readTerrain(int x,int z) { return Optional.empty(); }
            public List<SatelliteVersion> pollSatellite(int n) { return List.of(); }
            public Optional<SatelliteVersion> findSatellite(int x,int z) { return Optional.empty(); }
            public Optional<ByteBuffer> readSatellite(SatelliteVersion v) { return Optional.empty(); }
            public boolean acknowledgeSatellite(SatelliteVersion v) { throw new AssertionError(); }
            public boolean acknowledgeTerrain(TerrainVersion v) { return revision.compareAndSet((int)v.updatedAtMs(), (int)v.updatedAtMs()+1); }
        };
        var main = Thread.currentThread();
        var start = Instant.now();
        try (var registration = MapDataBridge.register(source, () -> main == Thread.currentThread());
             var renderer = new RendererService(plugin, settings, root,
                     () -> DriverManager.getConnection("jdbc:sqlite:" + root.resolve("world.db")))) {
            renderer.players(0);
            Thread.sleep(15000);
            long join = System.nanoTime();
            renderer.players(1);
            while (renderer.status().reason() != Reason.PLAYER_LIMIT) Thread.sleep(5);
            System.out.printf("pause status after %.2f ms%n", (System.nanoTime()-join)/1e6);
            var prior = renderer.status().lastSuccess();
            if (prior == null) throw new AssertionError(renderer.status());
            Thread.sleep(3000);
            renderer.players(0);
            long resume = System.nanoTime();
            while (prior.equals(renderer.status().lastSuccess())) Thread.sleep(10);
            long latency = System.nanoTime()-resume;
            if (latency < 2_000_000_000L) throw new AssertionError("early resume");
            System.out.printf("first success after %.2f ms%n",latency/1e6);
            settings.apply(Map.of("renderingEnabled","true","resumeDelaySeconds","2","tilesPerMinute",Integer.toString(rate),"maxOnlinePlayers","1",
                    "statisticsAggregationSeconds","10"));
            renderer.players(1);
            for (int i=0;i<6;i++) {
                Thread.sleep(10000);
                var status = renderer.status();
                System.out.println(status);
                if (status.tilesPerMinute()>rate || status.pendingWork()>144 || status.reason()!=Reason.NONE)
                    throw new AssertionError(status);
            }
            System.out.println(renderer.history(start,Instant.now(),60).toCompletableFuture()
                    .get(5,TimeUnit.SECONDS).summary());
        }
    }
}
