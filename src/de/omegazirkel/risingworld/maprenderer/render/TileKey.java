package de.omegazirkel.risingworld.maprenderer.render;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** World tile coordinates. The z component is world Z, not the image row or Leaflet Y. */
public record TileKey(Layer layer, int zoom, int x, int z) {
    public static final int TILE_SIZE = 256;
    public static final int CHUNK_SIZE = 32;
    public static final int PIXELS_PER_BLOCK = 4;
    public static final int CHUNKS_PER_TILE = 2;
    public static final int MIN_ZOOM = 0;
    public static final int NATIVE_ZOOM = 8;

    public enum Layer { TERRAIN, SATELLITE }

    public TileKey {
        Objects.requireNonNull(layer, "layer");
        if (zoom < MIN_ZOOM || zoom > NATIVE_ZOOM) {
            throw new IllegalArgumentException("Invalid tile zoom: " + zoom);
        }
    }

    public static TileKey forChunk(Layer layer, int chunkX, int chunkZ) {
        return new TileKey(layer, NATIVE_ZOOM, Math.floorDiv(chunkX, CHUNKS_PER_TILE),
                Math.floorDiv(chunkZ, CHUNKS_PER_TILE));
    }

    public Path relativePath() {
        Path path = Path.of(Integer.toString(zoom), Integer.toString(x), z + ".png");
        return layer == Layer.SATELLITE ? Path.of("satellite").resolve(path) : path;
    }

    public TileKey parent() {
        return new TileKey(layer, zoom - 1, Math.floorDiv(x, 2), Math.floorDiv(z, 2));
    }

    TileKey child(int offsetX, int offsetZ) {
        return new TileKey(layer, zoom + 1, Math.addExact(Math.multiplyExact(x, 2), offsetX),
                Math.addExact(Math.multiplyExact(z, 2), offsetZ));
    }

    /** Returns each affected parent once per layer, in descending zoom order. */
    public static List<TileKey> affectedParents(Collection<TileKey> baseTiles) {
        Set<TileKey> level = new LinkedHashSet<>();
        for (TileKey tile : baseTiles) {
            if (tile.zoom != NATIVE_ZOOM) {
                throw new IllegalArgumentException("Expected a native tile: " + tile);
            }
            level.add(tile);
        }

        List<TileKey> parents = new ArrayList<>();
        for (int zoom = NATIVE_ZOOM; zoom > MIN_ZOOM && !level.isEmpty(); zoom--) {
            Set<TileKey> next = new LinkedHashSet<>();
            for (TileKey tile : level) {
                next.add(tile.parent());
            }
            parents.addAll(next);
            level = next;
        }
        return List.copyOf(parents);
    }
}
