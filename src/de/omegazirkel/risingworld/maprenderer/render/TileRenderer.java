package de.omegazirkel.risingworld.maprenderer.render;

import static de.omegazirkel.risingworld.maprenderer.render.TileKey.CHUNK_SIZE;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.NATIVE_ZOOM;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.PIXELS_PER_BLOCK;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.TILE_SIZE;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Synchronous, world-local rendering. Serialize writes for a world and run them off
 * the game thread. The caller owns source versions, retries and work scheduling.
 */
public final class TileRenderer {
    private static final int CHUNK_PIXELS = CHUNK_SIZE * PIXELS_PER_BLOCK;
    private static final int CHUNK_VALUES = CHUNK_SIZE * CHUNK_SIZE;
    // PNG compression quality is inverted in the JDK writer. This selects deflate level 1.
    private static final float PNG_QUALITY = 8f / 9f;

    private final Path worldRoot;

    public TileRenderer(Path worldRoot) {
        this.worldRoot = Objects.requireNonNull(worldRoot, "worldRoot");
    }

    /**
     * Schema-1 source in Z-major order. Heights are float32 little-endian and textures unsigned.
     * Each buffer's remaining bytes are borrowed. Keep the underlying storage unchanged.
     */
    public record TerrainChunk(int chunkX, int chunkZ, ByteBuffer heights, ByteBuffer textures) {
        public TerrainChunk {
            if (heights.remaining() != CHUNK_VALUES * Float.BYTES || textures.remaining() != CHUNK_VALUES) {
                throw new IllegalArgumentException("Expected 1024 heights and 1024 textures");
            }
            heights = heights.slice().asReadOnlyBuffer();
            textures = textures.slice().asReadOnlyBuffer();
        }

        public TerrainChunk(int chunkX, int chunkZ, byte[] heights, byte[] textures) {
            this(chunkX, chunkZ, ByteBuffer.wrap(heights), ByteBuffer.wrap(textures));
        }

        @Override public ByteBuffer heights() {
            return heights.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
        }

        @Override public ByteBuffer textures() {
            return textures.asReadOnlyBuffer();
        }
    }

    /** Source pixels are already north-up. Keep the borrowed PNG storage unchanged. */
    public record SatelliteChunk(int chunkX, int chunkZ, int resolution, ByteBuffer png) {
        private static final int MAX_PNG_BYTES = 8 * 1024 * 1024;

        public SatelliteChunk {
            if (resolution != 64 && resolution != 128 && resolution != 256
                    && resolution != 512 && resolution != 1024) {
                throw new IllegalArgumentException("Unsupported satellite resolution: " + resolution);
            }
            if (!png.hasRemaining() || png.remaining() > MAX_PNG_BYTES) {
                throw new IllegalArgumentException("Invalid satellite PNG size");
            }
            png = png.slice().asReadOnlyBuffer();
        }

        public SatelliteChunk(int chunkX, int chunkZ, int resolution, byte[] png) {
            this(chunkX, chunkZ, resolution, ByteBuffer.wrap(png));
        }

        @Override public ByteBuffer png() {
            return png.asReadOnlyBuffer();
        }
    }

    /** Updates one native tile from one to four distinct chunks, preserving other quadrants. */
    public void renderTerrain(TileKey tile, List<TerrainChunk> chunks) throws IOException {
        requireNative(tile, TileKey.Layer.TERRAIN, chunks.size());
        Path destination = worldRoot.resolve(tile.relativePath());
        BufferedImage image = loadBase(destination);
        int[] pixels = pixels(image);
        int offsets = 0;
        for (TerrainChunk chunk : chunks) {
            offsets = includeChunk(tile, chunk.chunkX(), chunk.chunkZ(), offsets);
            paintTerrain(pixels, chunk);
        }
        PngTiles.writeAtomic(destination, image, PNG_QUALITY);
    }

    /** Updates one native tile from one to four distinct chunks, preserving other quadrants. */
    public void renderSatellite(TileKey tile, List<SatelliteChunk> chunks) throws IOException {
        requireNative(tile, TileKey.Layer.SATELLITE, chunks.size());
        Path destination = worldRoot.resolve(tile.relativePath());
        BufferedImage image = loadBase(destination);
        int[] pixels = pixels(image);
        int offsets = 0;
        for (SatelliteChunk chunk : chunks) {
            offsets = includeChunk(tile, chunk.chunkX(), chunk.chunkZ(), offsets);
            paintSatellite(pixels, chunk);
        }
        PngTiles.writeAtomic(destination, image, PNG_QUALITY);
    }

    /** Rebuilds one parent from its immediate children. Missing children are transparent. */
    public void renderParent(TileKey tile) throws IOException {
        if (tile.zoom() == NATIVE_ZOOM) {
            throw new IllegalArgumentException("A native tile has no child tiles: " + tile);
        }

        BufferedImage image = newTile();
        int[] target = pixels(image);
        for (int z = 0; z < 2; z++) {
            for (int x = 0; x < 2; x++) {
                Path child = worldRoot.resolve(tile.child(x, z).relativePath());
                int[] source = PngTiles.readIfPresent(child, TILE_SIZE, 2);
                if (source != null) {
                    placeQuadrant(target, source, CHUNK_PIXELS, x, z);
                }
            }
        }
        PngTiles.writeAtomic(worldRoot.resolve(tile.relativePath()), image, PNG_QUALITY);
    }

    private static void requireNative(TileKey tile, TileKey.Layer layer, int count) {
        if (tile.layer() != layer || tile.zoom() != NATIVE_ZOOM || count < 1 || count > 4) {
            throw new IllegalArgumentException("Expected a native " + layer + " tile and one to four chunks");
        }
    }

    private static int includeChunk(TileKey tile, int chunkX, int chunkZ, int offsets) {
        if (!tile.equals(TileKey.forChunk(tile.layer(), chunkX, chunkZ))) {
            throw new IllegalArgumentException("Chunk belongs to another tile: " + chunkX + ", " + chunkZ);
        }
        int quadrant = 1 << (Math.floorMod(chunkX, 2) + 2 * Math.floorMod(chunkZ, 2));
        if ((offsets & quadrant) != 0) {
            throw new IllegalArgumentException("Duplicate chunk: " + chunkX + ", " + chunkZ);
        }
        return offsets | quadrant;
    }

    private static BufferedImage loadBase(Path path) throws IOException {
        BufferedImage image = newTile();
        int[] existing = PngTiles.readIfPresent(path, TILE_SIZE, 1);
        if (existing != null) {
            System.arraycopy(existing, 0, pixels(image), 0, existing.length);
        }
        return image;
    }

    static BufferedImage newTile() {
        return new BufferedImage(TILE_SIZE, TILE_SIZE, BufferedImage.TYPE_INT_ARGB);
    }

    static int[] pixels(BufferedImage image) {
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }

    static void paintTerrain(int[] target, TerrainChunk chunk) {
        var heights = chunk.heights();
        var textures = chunk.textures();
        int baseX = Math.floorMod(chunk.chunkX(), 2) * CHUNK_PIXELS;
        int baseY = (1 - Math.floorMod(chunk.chunkZ(), 2)) * CHUNK_PIXELS;
        for (int z = 0; z < CHUNK_SIZE; z++) {
            int row = (baseY + (CHUNK_SIZE - 1 - z) * PIXELS_PER_BLOCK) * TILE_SIZE + baseX;
            for (int x = 0; x < CHUNK_SIZE; x++) {
                int color = TerrainPalette.argb(textures.get(), heights.getFloat());
                int start = row + x * PIXELS_PER_BLOCK;
                Arrays.fill(target, start, start + PIXELS_PER_BLOCK, color);
            }
            for (int y = 1; y < PIXELS_PER_BLOCK; y++) {
                System.arraycopy(target, row, target, row + y * TILE_SIZE, CHUNK_PIXELS);
            }
        }
    }

    static void paintSatellite(int[] target, SatelliteChunk chunk) throws IOException {
        // All provider resolutions are powers of two. Decode only the samples the tile uses.
        int step = Math.max(1, chunk.resolution() / CHUNK_PIXELS);
        int[] source = PngTiles.read(chunk.png(), chunk.resolution(), step);
        placeQuadrant(target, source, chunk.resolution() / step, Math.floorMod(chunk.chunkX(), 2),
                Math.floorMod(chunk.chunkZ(), 2));
    }

    static void placeQuadrant(int[] target, int[] source, int size, int offsetX, int offsetZ) {
        int baseX = offsetX * CHUNK_PIXELS;
        int baseY = (1 - offsetZ) * CHUNK_PIXELS;
        for (int y = 0; y < CHUNK_PIXELS; y++) {
            int sourceRow = (y * size / CHUNK_PIXELS) * size;
            int destination = (baseY + y) * TILE_SIZE + baseX;
            if (size == CHUNK_PIXELS) {
                System.arraycopy(source, sourceRow, target, destination, CHUNK_PIXELS);
            } else {
                for (int x = 0; x < CHUNK_PIXELS; x++) {
                    target[destination + x] = source[sourceRow + x * size / CHUNK_PIXELS];
                }
            }
        }
    }
}
