package de.omegazirkel.risingworld.maprenderer.worker;

import de.omegazirkel.risingworld.maprenderer.render.*;
import de.omegazirkel.risingworld.tools.bridge.MapDataBridge.*;
import java.util.*;
import java.io.IOException;
import java.sql.SQLException;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.*;

/** Pull only a small window. The provider keeps unacknowledged originals across restarts. */
public final class Work {
    private final TileRenderer renderer;
    private final Atlas atlas;
    private boolean satelliteFirst;
    private boolean deferred;

    public boolean sourceDeferred() { return deferred; }
    private int observed;

    public Work(TileRenderer renderer, Atlas atlas) {
        this.renderer = renderer;
        this.atlas = atlas;
    }

    public int pending() { return observed + atlas.pending(); }

    public TileKey step(Session session) throws SQLException, IOException {
        deferred = false;
        if (!atlas.draining()) {
            satelliteFirst = !satelliteFirst;
            TileKey key = satelliteFirst ? satellite(session) : terrain(session);
            if (key == null) key = satelliteFirst ? terrain(session) : satellite(session);
            if (key != null) return key;
            observed = 0;
        }
        if (atlas.pending() == 0) return null;
        TileKey key = atlas.next();
        renderer.renderParent(key);
        atlas.complete(key, List.of());
        return key;
    }

    private TileKey terrain(Session session) throws SQLException, IOException {
        var rows = session.pollTerrain(16);
        if (rows.isEmpty()) return null;
        var first = rows.getFirst().version();
        TileKey key = TileKey.forChunk(TERRAIN, first.chunkX(), first.chunkZ());
        var chunks = new ArrayList<TileRenderer.TerrainChunk>();
        var versions = new ArrayList<TerrainVersion>();
        for (var row : rows) {
            var v = row.version();
            if (!key.equals(TileKey.forChunk(TERRAIN, v.chunkX(), v.chunkZ()))) continue;
            if (row.schemaVersion() != 1) throw new IOException("Unknown terrain schema");
            chunks.add(new TileRenderer.TerrainChunk(v.chunkX(), v.chunkZ(), row.heights(), row.textures()));
            versions.add(v);
        }
        renderer.renderTerrain(key, chunks);
        atlas.complete(key, versions.stream().map(v -> new int[]{v.chunkX(),v.chunkZ()}).toList(), versions);
        observed = rows.size() - versions.size();
        for (var v : versions) if (!session.acknowledgeTerrain(v)) observed++;
        return key;
    }

    private TileKey satellite(Session session) throws SQLException, IOException {
        var rows = session.pollSatellite(16);
        if (rows.isEmpty()) return null;
        var first = rows.getFirst();
        TileKey key = TileKey.forChunk(SATELLITE, first.chunkX(), first.chunkZ());
        var chunks = new ArrayList<TileRenderer.SatelliteChunk>();
        var versions = new ArrayList<SatelliteVersion>();
        for (var v : rows) {
            if (!key.equals(TileKey.forChunk(SATELLITE, v.chunkX(), v.chunkZ()))) continue;
            var bytes = session.readSatellite(v);
            if (bytes.isEmpty()) {
                // Superseded or missing. Admin Utils retains the row and controls its cooldown.
                deferred = true;
                continue;
            }
            chunks.add(new TileRenderer.SatelliteChunk(v.chunkX(), v.chunkZ(), v.resolution(), bytes.get()));
            versions.add(v);
        }
        if (chunks.isEmpty()) return null;
        renderer.renderSatellite(key, chunks);
        atlas.complete(key, versions.stream().map(v -> new int[]{v.chunkX(),v.chunkZ()}).toList(), versions);
        observed = rows.size() - versions.size();
        for (var v : versions) if (!session.acknowledgeSatellite(v)) observed++;
        return key;
    }
}
