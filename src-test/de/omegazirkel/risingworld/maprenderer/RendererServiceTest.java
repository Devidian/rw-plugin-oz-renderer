package de.omegazirkel.risingworld.maprenderer;

import static org.junit.Assert.*;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge.*;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Reason;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class RendererServiceTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test(timeout=15000) public void joinDuringUnitBlocksNextPullAndReopenKeepsParents() throws Exception {
        var plugin = new MapRenderer();
        var settings = PluginSettings.getInstance(plugin);
        settings.apply(Map.of("renderingEnabled","true","maxOnlinePlayers","0","resumeDelaySeconds","0", "tilesPerMinute","1200"));
        Path root = temp.getRoot().toPath();
        String url = "jdbc:sqlite:" + root.resolve("state.db");
        var calls = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var acknowledged = new CountDownLatch(1);
        var main = Thread.currentThread();
        var src = new Provider() {
            public List<TerrainChunk> pollTerrain(int limit) {
                if (calls.incrementAndGet() > 1) return List.of();
                entered.countDown();
                try { assertTrue(release.await(3, TimeUnit.SECONDS)); }
                catch (InterruptedException ex) { throw new AssertionError(ex); }
                return List.of(new TerrainChunk(1,new TerrainVersion(-1,1,1,"hash"),
                    ByteBuffer.allocate(4096),ByteBuffer.allocate(1024),null,null));
            }
            public boolean acknowledgeTerrain(TerrainVersion v) { acknowledged.countDown(); return true; }
            public Optional<TerrainChunk> readTerrain(int x,int z) { return Optional.empty(); }
            public List<SatelliteVersion> pollSatellite(int n) { return List.of(); }
            public Optional<SatelliteVersion> findSatellite(int x,int z) { return Optional.empty(); }
            public Optional<ByteBuffer> readSatellite(SatelliteVersion v) { return Optional.empty(); }
            public boolean acknowledgeSatellite(SatelliteVersion v) { throw new AssertionError(); }
        };
        try (var registration = MapDataBridge.register(src, () -> main == Thread.currentThread())) {
            try (var service = new RendererService(plugin,settings,root,() -> DriverManager.getConnection(url))) {
                service.players(0);
                assertTrue(entered.await(4,TimeUnit.SECONDS));
                service.players(1);
                release.countDown();
                assertTrue(acknowledged.await(4,TimeUnit.SECONDS));
                while (service.status().reason() != Reason.PLAYER_LIMIT) Thread.sleep(25);
                assertFalse(service.status().httpAvailable());
                service.testPublication();
                while ("pending".equals(service.diagnostics().get("test"))) Thread.sleep(25);
                assertEquals("true", service.diagnostics().get("metadata"));
                assertEquals("ok", service.diagnostics().get("terrain"));
                assertEquals("empty", service.diagnostics().get("photo"));
                assertEquals(1,calls.get());
                assertEquals(Long.valueOf(8),service.status().pendingWork());
                assertFalse(Files.exists(root.resolve("7/-1/0.png")));
            }
            try (var service = new RendererService(plugin,settings,root,() -> DriverManager.getConnection(url))) {
                service.players(0);
                while (!Files.exists(root.resolve("0/-1/0.png"))) Thread.sleep(25);
                assertTrue(Files.exists(root.resolve("8/-1/0.png")));
            }
        }
        try (var db = DriverManager.getConnection(url); var statement = db.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM sizes")) {
            assertEquals(9,rows.getInt(1));
        }
    }
}
