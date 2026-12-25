package de.omegazirkel.risingworld.maprenderer.worker;

import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.omegazirkel.risingworld.maprenderer.render.TileKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AtlasTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void republishesPersistedBoundsAndResumesDeduplicatedParentsAfterReopen() throws Exception {
        Path root = temporary.getRoot().toPath();
        Path tiles = root.resolve("world-a");
        String url = "jdbc:sqlite:" + root.resolve("world-a.db");
        var terrain = TileKey.forChunk(TERRAIN, -3, 5);
        var satellite = TileKey.forChunk(SATELLITE, 4, -5);
        try (var db = DriverManager.getConnection(url)) {
            var atlas = new Atlas(db, tiles, "world-a");
            assertFalse(Files.exists(tiles.resolve("metadata.json")));
            tile(tiles, terrain, 12);
            atlas.complete(terrain, List.of(new int[]{-3, 5}));
            assertFalse(metadata(tiles).has("satelliteTileUrl"));
            tile(tiles, terrain, 17);
            atlas.complete(terrain, List.of(new int[]{-4, 4}));
            assertEquals(17, atlas.bytes());
            assertEquals(8, atlas.pending());
            tile(tiles, satellite, 9);
            atlas.complete(satellite, List.of(new int[]{4, -5}));
            assertEquals(16, atlas.pending());
        }

        Files.delete(tiles.resolve("metadata.json"));
        try (var db = DriverManager.getConnection(url);
             var other = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("world-b.db"))) {
            var atlas = new Atlas(db, tiles, "world-a");
            var isolated = new Atlas(other, root.resolve("world-b"), "world-b");
            assertEquals(0, isolated.pending());
            assertEquals(0, isolated.bytes());
            assertEquals(26, atlas.bytes());
            assertEquals(2, atlas.terrain());
            assertEquals(1, atlas.satellite());
            assertNotNull(atlas.last());
            var metadata = metadata(tiles);
            assertEquals(6, metadata.get("schemaVersion").getAsInt());
            assertEquals("world-a", metadata.get("serverId").getAsString());
            assertEquals(8, metadata.get("nativeZoom").getAsInt());
            assertEquals(JsonParser.parseString("{\"minX\":-4,\"minZ\":-5,\"maxX\":4,\"maxZ\":5}"),
                metadata.get("generatedChunkBounds"));
            assertEquals(JsonParser.parseString("{\"minX\":-2,\"minZ\":-3,\"maxX\":2,\"maxZ\":2}"),
                metadata.get("generatedTileBounds"));
            assertEquals("/plugins/oz---map-renderer/tile?path={z}/{x}/{y}.png", metadata.get("tileUrl").getAsString());
            assertEquals("/plugins/oz---map-renderer/tile?path=satellite/{z}/{x}/{y}.png",
                metadata.get("satelliteTileUrl").getAsString());

            for (int zoom = 7; zoom >= 0; zoom--) {
                TileKey first = atlas.next();
                tile(tiles, first, 3);
                atlas.complete(first, List.of());
                TileKey second = atlas.next();
                assertEquals(zoom, first.zoom());
                assertEquals(zoom, second.zoom());
                assertNotEquals(first.layer(), second.layer());
                tile(tiles, second, 3);
                atlas.complete(second, List.of());
            }
            assertEquals(0, atlas.pending());
            assertFalse(atlas.draining());
            assertEquals(74, atlas.bytes());
        }
    }

    @Test
    public void rollsBackIndexAndStateWhenTheAtlasWriteFails() throws Exception {
        Path tiles = temporary.getRoot().toPath();
        var key = TileKey.forChunk(TERRAIN, 0, 0);
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:");
             var statement = db.createStatement()) {
            var atlas = new Atlas(db, tiles, "world");
            tile(tiles, key, 18);
            statement.execute("CREATE TRIGGER reject_atlas BEFORE INSERT ON atlas "
                    + "BEGIN SELECT RAISE(ABORT, 'atlas write failed'); END");
            assertThrows(SQLException.class, () -> atlas.complete(key, List.of(new int[]{0, 0})));
            assertTrue(db.getAutoCommit());
            assertEquals(0, atlas.pending());
            assertEquals(0, atlas.bytes());
            assertFalse(Files.exists(tiles.resolve("metadata.json")));
            try (var rows = statement.executeQuery("SELECT count(*) FROM sizes")) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
            statement.execute("DROP TRIGGER reject_atlas");
            atlas.complete(key, List.of(new int[]{0, 0}));
            assertEquals(18, atlas.bytes());
            assertEquals(1, atlas.terrain());
            assertEquals(8, atlas.pending());
        }
    }

    @Test
    public void repopulatesMetadataFromDurableStateAfterPublicationFailure() throws Exception {
        Path tiles = temporary.getRoot().toPath();
        var key = TileKey.forChunk(TERRAIN, 0, 0);
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            var atlas = new Atlas(db, tiles, "world");
            tile(tiles, key, 18);
            atlas.complete(key, List.of(new int[]{0, 0}));
            Path obstructed = Files.createDirectory(tiles.resolve("metadata.tmp"));
            var oldMetadata = metadata(tiles);
            tile(tiles, key, 25);
            assertThrows(IOException.class, () -> atlas.complete(key, List.of(new int[]{1, 0})));
            assertEquals(oldMetadata, metadata(tiles));

            Files.delete(obstructed);
            var recovered = new Atlas(db, tiles, "world");
            assertEquals(25, recovered.bytes());
            assertEquals(8, recovered.pending());
            assertEquals(1, metadata(tiles).getAsJsonObject("generatedChunkBounds").get("maxX").getAsInt());
        }
    }

    private static void tile(Path root, TileKey key, int bytes) throws IOException {
        Path path = root.resolve(key.relativePath());
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[bytes]);
    }

    private static JsonObject metadata(Path tiles) throws IOException {
        return JsonParser.parseString(Files.readString(tiles.resolve("metadata.json"))).getAsJsonObject();
    }
}
