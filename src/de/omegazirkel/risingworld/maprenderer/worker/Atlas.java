package de.omegazirkel.risingworld.maprenderer.worker;

import com.google.gson.Gson;
import de.omegazirkel.risingworld.maprenderer.http.Publication;
import de.omegazirkel.risingworld.maprenderer.render.TileKey;
import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** One SQLite transaction owns the published size index, bounds and outstanding ancestors. */
public final class Atlas {
    private static final Gson JSON = new Gson();
    private final Connection db;
    private final Path root;
    private final String id;
    private State state;

    record Bounds(int minX, int minZ, int maxX, int maxZ) {
        Bounds include(int x, int z) {
            return new Bounds(Math.min(minX,x), Math.min(minZ,z), Math.max(maxX,x), Math.max(maxZ,z));
        }
    }

    static final class State {
        Bounds chunks, tiles;
        long bytes, terrain, satellite, last;
        int bases;
        Set<TileKey> parents = new LinkedHashSet<>();

        State() {}

        State(State previous) {
            chunks = previous.chunks;
            tiles = previous.tiles;
            bytes = previous.bytes;
            terrain = previous.terrain;
            satellite = previous.satellite;
            last = previous.last;
            bases = previous.bases;
            parents.addAll(previous.parents);
        }
    }

    public Atlas(Connection db, Path root, String id) throws SQLException, IOException {
        this.db = db;
        this.root = root;
        this.id = id;
        Files.createDirectories(root);
        try (var s = db.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS atlas(id INTEGER PRIMARY KEY, data TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS receipts(path TEXT PRIMARY KEY, versions TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS sizes(path TEXT PRIMARY KEY, bytes INTEGER NOT NULL)");
            try (var rows = s.executeQuery("SELECT data FROM atlas WHERE id=1")) {
                state = rows.next() ? JSON.fromJson(rows.getString(1), State.class) : new State();
            }
        }
        publish();
    }

    public long bytes() { return state.bytes; }
    public long terrain() { return state.terrain; }
    public long satellite() { return state.satellite; }
    public Instant last() { return state.last == 0 ? null : Instant.ofEpochMilli(state.last); }
    public int pending() { return state.parents.size(); }
    public boolean draining() { return state.bases >= 16; }
    public TileKey next() {
        return state.parents.stream().max(Comparator.comparingInt(TileKey::zoom)).orElseThrow();
    }

    public void complete(TileKey key, List<int[]> coordinates) throws SQLException, IOException {
        complete(key, coordinates, List.of());
    }

    /** A committed base can be replayed after a metadata or acknowledgement failure. */
    void complete(TileKey key, List<int[]> coordinates, List<?> versions) throws SQLException, IOException {
        long size = Files.size(root.resolve(key.relativePath()));
        String path = key.relativePath().toString();
        String receipt = versions.isEmpty() ? null : JSON.toJson(versions);
        if (receipt != null) {
            try (var read = db.prepareStatement("SELECT versions FROM receipts WHERE path=?")) {
                read.setString(1, path);
                try (var rows = read.executeQuery()) {
                    if (rows.next() && receipt.equals(rows.getString(1))) {
                        publish();
                        return;
                    }
                }
            }
        }
        State next = new State(state);
        if (key.zoom() == 8) {
            if (key.layer() == TileKey.Layer.TERRAIN) next.terrain++;
            else next.satellite++;
            next.bases++;
            next.parents.addAll(TileKey.affectedParents(List.of(key)));
            next.tiles = next.tiles == null ? new Bounds(key.x(),key.z(),key.x(),key.z()) : next.tiles.include(key.x(),key.z());
            for (int[] c : coordinates)
                next.chunks = next.chunks == null ? new Bounds(c[0],c[1],c[0],c[1]) : next.chunks.include(c[0],c[1]);
        } else {
            next.parents.remove(key);
            next.bases = next.parents.isEmpty() ? 0 : 16;
        }
        next.last = System.currentTimeMillis();
        db.setAutoCommit(false);
        try (var read = db.prepareStatement("SELECT bytes FROM sizes WHERE path=?");
             var write = db.prepareStatement("INSERT OR REPLACE INTO sizes VALUES(?,?)");
             var update = db.prepareStatement("INSERT OR REPLACE INTO atlas VALUES(1,?)")) {
            read.setString(1, path);
            try (var rows = read.executeQuery()) { next.bytes += size - (rows.next() ? rows.getLong(1) : 0); }
            write.setString(1, path);
            write.setLong(2, size);
            write.executeUpdate();
            if (receipt != null) {
                try (var ack = db.prepareStatement("INSERT OR REPLACE INTO receipts VALUES(?,?)")) {
                    ack.setString(1, path);
                    ack.setString(2, receipt);
                    ack.executeUpdate();
                }
            }
            update.setString(1, JSON.toJson(next));
            update.executeUpdate();
            db.commit();
            state = next;
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        } finally {
            db.setAutoCommit(true);
        }
        publish();
    }

    public void publish() throws IOException {
        if (state.chunks == null) return;
        Map<String,Object> metadata = new LinkedHashMap<>();
        metadata.put("schemaVersion", 6);
        metadata.put("serverId", id);
        metadata.put("displayName", id);
        metadata.put("tileSize", 256);
        metadata.put("chunkSize", 32);
        metadata.put("pixelsPerBlock", 4);
        metadata.put("nativeTileSizeChunks", 2);
        metadata.put("minZoom", 0);
        metadata.put("nativeZoom", 8);
        metadata.put("generatedChunkBounds", state.chunks);
        metadata.put("generatedTileBounds", state.tiles);
        metadata.put("updatedAt", last().toString());
        String prefix = Publication.ROOT + "tile?path=";
        metadata.put("tileUrl", prefix + "{z}/{x}/{y}.png");
        if (state.satellite > 0) metadata.put("satelliteTileUrl", prefix + "satellite/{z}/{x}/{y}.png");
        Path temp = root.resolve("metadata.tmp");
        Files.writeString(temp, JSON.toJson(metadata));
        Files.move(temp, root.resolve("metadata.json"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
