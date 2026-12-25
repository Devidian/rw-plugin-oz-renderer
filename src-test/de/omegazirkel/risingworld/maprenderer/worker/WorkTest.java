package de.omegazirkel.risingworld.maprenderer.worker;

import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.*;
import static org.junit.Assert.*;

import de.omegazirkel.risingworld.maprenderer.render.TileKey;
import de.omegazirkel.risingworld.maprenderer.render.TileRenderer;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WorkTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void acknowledgesOnlyRenderedVersionsAndRetriesSupersededTerrain() throws Exception {
        Path root = temporary.getRoot().toPath();
        var provider = new Sources();
        var first = terrain(1, -2, 0, 1, 25);
        var neighbor = terrain(1, -1, 0, 1, 17);
        var anotherTile = terrain(1, 0, 0, 1, 17);
        var newer = terrain(1, -2, 0, 2, 41);
        provider.put(first);
        provider.put(neighbor);
        provider.put(anotherTile);

        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
             var registration = MapDataBridge.register(provider, () -> false);
             var session = MapDataBridge.acquire().orElseThrow()) {
            var atlas = new Atlas(db, root, "world");
            var work = new Work(new TileRenderer(root), atlas);
            TileKey key = TileKey.forChunk(TERRAIN, -2, 0);
            provider.beforeTerrainAck = () -> {
                assertTrue(Files.isRegularFile(root.resolve(key.relativePath())));
                assertEquals(8, atlas.pending());
                provider.put(newer);
            };
            assertEquals(key, work.step(session));
            assertEquals(List.of(first.version(), neighbor.version()), provider.terrainAcks);
            assertEquals(10, work.pending());
            assertEquals(List.of(newer, anotherTile), List.copyOf(provider.terrain.values()));

            assertEquals(key, work.step(session));
            assertEquals(newer.version(), provider.terrainAcks.getLast());
            assertEquals(TileKey.forChunk(TERRAIN, 0, 0), work.step(session));
            assertTrue(provider.terrain.isEmpty());

            var expectedParents = TileKey.affectedParents(List.of(key, TileKey.forChunk(TERRAIN, 0, 0)));
            int previousZoom = 8;
            var rendered = new ArrayList<TileKey>();
            while (atlas.pending() > 0) {
                TileKey parent = work.step(session);
                assertTrue(parent.zoom() <= previousZoom);
                previousZoom = parent.zoom();
                rendered.add(parent);
            }
            assertEquals(expectedParents.size(), rendered.size());
            assertTrue(rendered.containsAll(expectedParents));
            assertNull(work.step(session));
            assertEquals(0, work.pending());
        }
    }

    @Test
    public void renderingAndSqlFailuresLeaveTheSourceForRecoveryAfterRestart() throws Exception {
        Path root = temporary.getRoot().toPath();
        String url = "jdbc:sqlite:" + root.resolve("world.db");
        var provider = new Sources();
        var old = terrain(1, 0, 0, 1, 17);
        var invalid = terrain(2, 0, 0, 2, 41);
        var valid = terrain(1, 0, 0, 2, 41);
        provider.put(old);
        TileKey key = TileKey.forChunk(TERRAIN, 0, 0);

        try (var registration = MapDataBridge.register(provider, () -> false)) {
            try (var db = DriverManager.getConnection(url);
                 var session = MapDataBridge.acquire().orElseThrow();
                 var statement = db.createStatement()) {
                var atlas = new Atlas(db, root, "world");
                var work = new Work(new TileRenderer(root), atlas);
                assertEquals(key, work.step(session));
                byte[] original = Files.readAllBytes(root.resolve(key.relativePath()));

                provider.put(invalid);
                assertThrows(IOException.class, () -> work.step(session));
                assertArrayEquals(original, Files.readAllBytes(root.resolve(key.relativePath())));
                assertEquals(List.of(old.version()), provider.terrainAcks);

                provider.put(valid);
                statement.execute("CREATE TRIGGER reject_atlas BEFORE INSERT ON atlas "
                        + "BEGIN SELECT RAISE(ABORT, 'atlas write failed'); END");
                assertThrows(SQLException.class, () -> work.step(session));
                assertEquals(List.of(old.version()), provider.terrainAcks);
                assertEquals(1, atlas.terrain());
                statement.execute("DROP TRIGGER reject_atlas");
            }
            try (var db = DriverManager.getConnection(url);
                 var session = MapDataBridge.acquire().orElseThrow()) {
                var atlas = new Atlas(db, root, "world");
                var work = new Work(new TileRenderer(root), atlas);
                assertEquals(8, atlas.pending());
                assertEquals(key, work.step(session));
                assertEquals(List.of(old.version(), valid.version()), provider.terrainAcks);
                assertEquals(2, atlas.terrain());
                assertEquals(8, atlas.pending());
                assertEquals(0xff52763b, ImageIO.read(root.resolve(key.relativePath()).toFile()).getRGB(0, 255));
            }
        }
    }

    @Test
    public void metadataPublicationFailureLeavesTheSourcePendingAndAllowsReplay() throws Exception {
        Path root = temporary.getRoot().toPath();
        String url = "jdbc:sqlite:" + root.resolve("world.db");
        var provider = new Sources();
        var pending = terrain(1, 0, 0, 1, 17);
        provider.put(pending);
        var key = TileKey.forChunk(TERRAIN, 0, 0);

        try (var registration = MapDataBridge.register(provider, () -> false)) {
            try (var db = DriverManager.getConnection(url);
                 var session = MapDataBridge.acquire().orElseThrow()) {
                var atlas = new Atlas(db, root, "world");
                var work = new Work(new TileRenderer(root), atlas);
                Path obstruction = Files.createDirectory(root.resolve("metadata.tmp"));
                assertThrows(IOException.class, () -> work.step(session));
                assertTrue(provider.terrainAcks.isEmpty());
                assertEquals(List.of(pending), List.copyOf(provider.terrain.values()));
                assertEquals(8, atlas.pending());
                assertFalse(Files.exists(root.resolve("metadata.json")));
                Files.delete(obstruction);
            }
            try (var db = DriverManager.getConnection(url);
                 var session = MapDataBridge.acquire().orElseThrow()) {
                var atlas = new Atlas(db, root, "world");
                var work = new Work(new TileRenderer(root), atlas);
                assertTrue(Files.isRegularFile(root.resolve("metadata.json")));
                long indexedSize = atlas.bytes();
                assertEquals(key, work.step(session));
                assertEquals(List.of(pending.version()), provider.terrainAcks);
                assertTrue(provider.terrain.isEmpty());
                assertEquals(indexedSize, atlas.bytes());
                assertEquals(1, atlas.terrain());
                assertEquals(8, atlas.pending());
            }
        }
    }

    @Test
    public void unavailableAndInvalidSatelliteVersionsStayUnacknowledged() throws Exception {
        Path root = temporary.getRoot().toPath();
        var provider = new Sources();
        var version = new SatelliteVersion(0, 0, 64, 1, 1);
        provider.satellite = version;
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
             var registration = MapDataBridge.register(provider, () -> false);
             var session = MapDataBridge.acquire().orElseThrow()) {
            var atlas = new Atlas(db, root, "world");
            var work = new Work(new TileRenderer(root), atlas);
            var key = TileKey.forChunk(SATELLITE, 0, 0);
            assertNull(work.step(session));
            assertTrue(work.sourceDeferred());
            provider.png = ByteBuffer.wrap(new byte[]{1, 2, 3});
            assertThrows(IOException.class, () -> work.step(session));
            assertTrue(provider.satelliteAcks.isEmpty());
            assertFalse(Files.exists(root.resolve(key.relativePath())));
            assertEquals(0, atlas.pending());

            var bytes = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB), "PNG", bytes));
            provider.png = ByteBuffer.wrap(bytes.toByteArray());
            assertEquals(key, work.step(session));
            assertEquals(List.of(version), provider.satelliteAcks);
            assertEquals(8, atlas.pending());
        }
    }

    @Test
    public void drainsAncestorsBeforePollingMoreSourceAfterTheBaseThreshold() throws Exception {
        Path root = temporary.getRoot().toPath();
        var provider = new Sources();
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
             var registration = MapDataBridge.register(provider, () -> false);
             var session = MapDataBridge.acquire().orElseThrow()) {
            var atlas = new Atlas(db, root, "world");
            var work = new Work(new TileRenderer(root), atlas);
            var base = TileKey.forChunk(TERRAIN, 0, 0);
            for (int version = 1; version <= 16; version++) {
                provider.put(terrain(1, 0, 0, version, 17));
                assertEquals(base, work.step(session));
            }
            assertTrue(atlas.draining());
            provider.put(terrain(1, 0, 0, 17, 25));
            int polls = provider.polls;
            for (int zoom = 7; zoom >= 0; zoom--) {
                assertEquals(zoom, work.step(session).zoom());
                assertEquals(polls, provider.polls);
            }
            assertFalse(atlas.draining());
            assertEquals(base, work.step(session));
            assertEquals(17, provider.terrainAcks.size());
        }
    }

    private static TerrainChunk terrain(int schema, int x, int z, long revision, int texture) {
        var heights = ByteBuffer.allocate(4096).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        var textures = ByteBuffer.allocate(1024);
        for (int i = 0; i < 1024; i++) {
            heights.putFloat(100f);
            textures.put((byte) texture);
        }
        return new TerrainChunk(schema, new TerrainVersion(x, z, revision, "v" + revision),
                heights.flip(), textures.flip(), null, null);
    }

    private static final class Sources implements Provider {
        private record Coordinate(int x, int z) {}

        private final Map<Coordinate, TerrainChunk> terrain = new LinkedHashMap<>();
        private final List<TerrainVersion> terrainAcks = new ArrayList<>();
        private final List<SatelliteVersion> satelliteAcks = new ArrayList<>();
        private SatelliteVersion satellite;
        private ByteBuffer png;
        private Runnable beforeTerrainAck;
        private int polls;

        private void put(TerrainChunk row) {
            var version = row.version();
            terrain.put(new Coordinate(version.chunkX(), version.chunkZ()), row);
        }

        @Override public List<TerrainChunk> pollTerrain(int limit) {
            assertEquals(16, limit);
            polls++;
            return terrain.values().stream().limit(limit).toList();
        }

        @Override public Optional<TerrainChunk> readTerrain(int x, int z) {
            return Optional.ofNullable(terrain.get(new Coordinate(x, z)));
        }

        @Override public List<SatelliteVersion> pollSatellite(int limit) {
            assertEquals(16, limit);
            polls++;
            return satellite == null ? List.of() : List.of(satellite);
        }

        @Override public Optional<SatelliteVersion> findSatellite(int x, int z) {
            return Optional.ofNullable(satellite).filter(v -> v.chunkX() == x && v.chunkZ() == z);
        }

        @Override public Optional<ByteBuffer> readSatellite(SatelliteVersion version) {
            return Optional.ofNullable(png).filter(bytes -> version.equals(satellite));
        }

        @Override public boolean acknowledgeTerrain(TerrainVersion version) {
            terrainAcks.add(version);
            if (beforeTerrainAck != null) {
                beforeTerrainAck.run();
                beforeTerrainAck = null;
            }
            var key = new Coordinate(version.chunkX(), version.chunkZ());
            var current = terrain.get(key);
            if (current == null || !version.equals(current.version())) return false;
            terrain.remove(key);
            return true;
        }

        @Override public boolean acknowledgeSatellite(SatelliteVersion version) {
            satelliteAcks.add(version);
            if (!version.equals(satellite)) return false;
            satellite = null;
            return true;
        }
    }
}
