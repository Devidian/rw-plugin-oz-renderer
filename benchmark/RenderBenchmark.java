package de.omegazirkel.risingworld.maprenderer.render;

import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.SATELLITE;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.TERRAIN;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.TILE_SIZE;

import ar.com.hjg.pngj.FilterType;
import ar.com.hjg.pngj.ImageInfo;
import ar.com.hjg.pngj.ImageLineInt;
import ar.com.hjg.pngj.PngReader;
import ar.com.hjg.pngj.PngWriter;
import com.sun.management.ThreadMXBean;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import javax.imageio.stream.MemoryCacheImageOutputStream;

public final class RenderBenchmark {
    private static final int RUNS = 5;
    private static final int WARMUPS = 3;
    private static final ThreadMXBean THREADS = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private static volatile Object pixelsSink;

    public static void main(String[] args) throws Exception {
        Path world = Path.of(args[0]);
        System.out.println("Java " + Runtime.version() + ", " + System.getProperty("os.arch")
                + ", max heap " + Runtime.getRuntime().maxMemory());
        System.out.println("case,ops_per_run,wall_p50_ms_op,wall_p95_ms_op,cpu_p50_ms_op,alloc_p50_KiB_op,"
                + "sampled_peak_heap_MiB,gc_count,gc_ms,mean_output_bytes");

        var terrainChunks = new ArrayList<TileRenderer.TerrainChunk>();
        var satelliteChunks = new ArrayList<TileRenderer.SatelliteChunk>();
        for (int i = 0; i < 8; i++) {
            int x = -8 + i % 4;
            int z = -4 + i / 4;
            terrainChunks.add(terrain(x, z));
            int size = 128 << (i % 3);
            byte[] png = imageIoPng(satelliteImage(size, i), 3);
            satelliteChunks.add(new TileRenderer.SatelliteChunk(x, z, size, png));
        }
        var batchA = List.of(0, 1, 4, 5);
        var batchB = List.of(2, 3, 6, 7);
        var terrainFixture = batchA.stream().map(terrainChunks::get).toList();
        var satelliteFixture = batchA.stream().map(satelliteChunks::get).toList();
        var terrain = terrainBase(terrainFixture);
        var satellite = satelliteBase(satelliteFixture);
        int[] sampleChild = TileRenderer.pixels(satellite);
        measure("terrain-base-paint-4", 200, () -> {
            pixelsSink = terrainBase(terrainFixture);
            return 0;
        });
        measure("satellite-base-decode-paint-4", 32, () -> {
            pixelsSink = satelliteBase(satelliteFixture);
            return 0;
        });
        measure("parent-compose-4", 200, () -> {
            var image = TileRenderer.newTile();
            int[] target = TileRenderer.pixels(image);
            for (int z = 0; z < 2; z++) {
                for (int x = 0; x < 2; x++) {
                    TileRenderer.placeQuadrant(target, sampleChild, TILE_SIZE, x, z);
                }
            }
            pixelsSink = image;
            return 0;
        });

        compareCodecs("terrain", terrain);
        compareCodecs("satellite", satellite);

        var renderer = new TileRenderer(world);
        TileKey terrainA = TileKey.forChunk(TERRAIN, -8, -4);
        TileKey terrainB = TileKey.forChunk(TERRAIN, -6, -4);
        TileKey satelliteA = TileKey.forChunk(SATELLITE, -8, -4);
        TileKey satelliteB = TileKey.forChunk(SATELLITE, -6, -4);
        List<TileKey> parents = TileKey.affectedParents(List.of(terrainA, terrainB, satelliteA, satelliteB));
        renderer.renderTerrain(terrainA, batchA.stream().map(terrainChunks::get).toList());
        renderer.renderTerrain(terrainB, batchB.stream().map(terrainChunks::get).toList());
        renderer.renderSatellite(satelliteA, batchA.stream().map(satelliteChunks::get).toList());
        renderer.renderSatellite(satelliteB, batchB.stream().map(satelliteChunks::get).toList());

        var terrainUpdateA = List.of(terrain(-7, -4, 97));
        var terrainUpdateB = List.of(terrain(-6, -3, 98));
        var satelliteUpdateA = List.of(new TileRenderer.SatelliteChunk(-7, -4, 512,
                imageIoPng(satelliteImage(512, 97), 3)));
        var satelliteUpdateB = List.of(new TileRenderer.SatelliteChunk(-6, -3, 64,
                imageIoPng(satelliteImage(64, 98), 3)));
        List<TileKey> allTiles = new ArrayList<>(List.of(terrainA, terrainB, satelliteA, satelliteB));
        allTiles.addAll(parents);
        measure("incremental-files-" + allTiles.size() + "-tiles", 8, () -> {
            renderer.renderTerrain(terrainA, terrainUpdateA);
            renderer.renderTerrain(terrainB, terrainUpdateB);
            renderer.renderSatellite(satelliteA, satelliteUpdateA);
            renderer.renderSatellite(satelliteB, satelliteUpdateB);
            for (TileKey tile : parents) {
                renderer.renderParent(tile);
            }
            long bytes = 0;
            for (TileKey tile : allTiles) {
                bytes += Files.size(world.resolve(tile.relativePath()));
            }
            return bytes;
        });
        if (args.length > 1) {
            Path sources = Path.of(args[1]);
            exportSources(sources.resolve("initial"), terrainChunks, satelliteChunks);
            exportSources(sources.resolve("update"),
                    List.of(terrainUpdateA.getFirst(), terrainUpdateB.getFirst()),
                    List.of(satelliteUpdateA.getFirst(), satelliteUpdateB.getFirst()));
        }
    }

    private static void exportSources(Path directory, List<TileRenderer.TerrainChunk> terrain,
            List<TileRenderer.SatelliteChunk> satellite) throws Exception {
        Files.createDirectories(directory);
        for (var chunk : terrain) {
            String name = chunk.chunkX() + "_" + chunk.chunkZ();
            Files.write(directory.resolve(name + ".heights"), bytes(chunk.heights()));
            Files.write(directory.resolve(name + ".textures"), bytes(chunk.textures()));
        }
        for (var chunk : satellite) {
            String name = chunk.chunkX() + "_" + chunk.chunkZ() + "_" + chunk.resolution();
            Files.write(directory.resolve(name + ".png"), bytes(chunk.png()));
        }
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }

    private static void compareCodecs(String label, BufferedImage image) throws Exception {
        int[] expected = TileRenderer.pixels(image);
        for (int level : new int[] {1, 3, 6}) {
            byte[] jdk = imageIoPng(image, level);
            byte[] pngj = pngjEncode(image, level);
            for (byte[] bytes : List.of(jdk, pngj)) {
                if (!Arrays.equals(expected, PngTiles.read(ByteBuffer.wrap(bytes), TILE_SIZE, 1))
                        || !Arrays.equals(expected, pngjDecode(bytes))) {
                    throw new AssertionError("PNG cross-decode differs: " + label + ", " + level);
                }
            }
            measure(label + "-encode-imageio-" + level, 48, () -> imageIoPng(image, level).length);
            measure(label + "-encode-pngj-" + level, 48, () -> pngjEncode(image, level).length);
            // Both decode profiles consume the same ImageIO output for each level.
            measure(label + "-decode-imageio-" + level, 72, () -> {
                pixelsSink = PngTiles.read(ByteBuffer.wrap(jdk), TILE_SIZE, 1);
                return 0;
            });
            measure(label + "-decode-pngj-" + level, 72, () -> {
                pixelsSink = pngjDecode(jdk);
                return 0;
            });
        }
    }

    private static BufferedImage terrainBase(List<TileRenderer.TerrainChunk> chunks) {
        var image = TileRenderer.newTile();
        for (var chunk : chunks) {
            TileRenderer.paintTerrain(TileRenderer.pixels(image), chunk);
        }
        return image;
    }

    private static BufferedImage satelliteBase(List<TileRenderer.SatelliteChunk> chunks) throws Exception {
        var image = TileRenderer.newTile();
        for (var chunk : chunks) {
            TileRenderer.paintSatellite(TileRenderer.pixels(image), chunk);
        }
        return image;
    }

    private static TileRenderer.TerrainChunk terrain(int x, int z) {
        return terrain(x, z, 11L * x + 3L * z);
    }

    private static TileRenderer.TerrainChunk terrain(int x, int z, long seed) {
        var random = new Random(seed);
        var heights = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        var textures = new byte[1024];
        int[] surface = {4, 6, 17, 25, 41, 46, 105, 212};
        for (int i = 0; i < 1024; i++) {
            heights.putFloat(75 + i / 32 + random.nextInt(8));
            textures[i] = x == -8 && z == -4 && i >= 768
                    ? (byte) i : (byte) surface[(i / 48 + random.nextInt(3)) % surface.length];
        }
        return new TileRenderer.TerrainChunk(x, z, heights.array(), textures);
    }

    private static BufferedImage satelliteImage(int size, int seed) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = TileRenderer.pixels(image);
        var random = new Random(seed);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int noise = random.nextInt(28);
                int terrain = (int) (18 * Math.sin(x / 23.0) + 12 * Math.sin((x + y) / 17.0));
                int gray = 74 + terrain + noise + 65 * y / size;
                int alpha = x < size / 8 && y < size / 3 ? (x + y) % 256 : 255;
                pixels[y * size + x] = (alpha << 24) | ((gray - 18) << 16) | (gray << 8) | (gray - 25);
            }
        }
        return image;
    }

    private static byte[] imageIoPng(BufferedImage image, int level) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(bytes)) {
            PngTiles.write(stream, image, (9 - level) / 9f);
        }
        return bytes.toByteArray();
    }

    private static byte[] pngjEncode(BufferedImage image, int level) {
        var bytes = new ByteArrayOutputStream();
        var info = new ImageInfo(TILE_SIZE, TILE_SIZE, 8, true);
        int[] pixels = TileRenderer.pixels(image);
        var writer = new PngWriter(bytes, info);
        try {
            writer.setCompLevel(level);
            writer.setFilterType(FilterType.FILTER_ADAPTIVE_FAST);
            var line = new ImageLineInt(info);
            int[] rgba = line.getScanline();
            for (int y = 0; y < TILE_SIZE; y++) {
                for (int x = 0; x < TILE_SIZE; x++) {
                    int argb = pixels[y * TILE_SIZE + x];
                    rgba[x * 4] = argb >>> 16 & 255;
                    rgba[x * 4 + 1] = argb >>> 8 & 255;
                    rgba[x * 4 + 2] = argb & 255;
                    rgba[x * 4 + 3] = argb >>> 24;
                }
                writer.writeRow(line);
            }
            writer.end();
        } finally {
            writer.close();
        }
        return bytes.toByteArray();
    }

    private static int[] pngjDecode(byte[] png) {
        int[] pixels = new int[TILE_SIZE * TILE_SIZE];
        var reader = new PngReader(new ByteArrayInputStream(png));
        try {
            for (int y = 0; y < TILE_SIZE; y++) {
                int[] rgba = ((ImageLineInt) reader.readRow()).getScanline();
                for (int x = 0; x < TILE_SIZE; x++) {
                    pixels[y * TILE_SIZE + x] = rgba[x * 4 + 3] << 24 | rgba[x * 4] << 16
                            | rgba[x * 4 + 1] << 8 | rgba[x * 4 + 2];
                }
            }
            reader.end();
        } finally {
            reader.close();
        }
        return pixels;
    }

    private static void measure(String name, int count, Work work) throws Exception {
        for (int i = 0; i < WARMUPS; i++) {
            batch(count, work);
        }
        long[] wall = new long[RUNS];
        long[] cpu = new long[RUNS];
        long[] allocated = new long[RUNS];
        long[] gcBefore = gc();
        long bytes = 0;
        var memory = ManagementFactory.getMemoryMXBean();
        var peak = new AtomicLong(memory.getHeapMemoryUsage().getUsed());
        Thread sampler = Thread.ofPlatform().daemon().start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                peak.accumulateAndGet(memory.getHeapMemoryUsage().getUsed(), Math::max);
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
            }
        });
        try {
            for (int i = 0; i < RUNS; i++) {
                long allocStart = THREADS.getCurrentThreadAllocatedBytes();
                long wallStart = System.nanoTime();
                long cpuStart = THREADS.getCurrentThreadCpuTime();
                bytes += batch(count, work);
                cpu[i] = THREADS.getCurrentThreadCpuTime() - cpuStart;
                wall[i] = System.nanoTime() - wallStart;
                allocated[i] = THREADS.getCurrentThreadAllocatedBytes() - allocStart;
            }
        } finally {
            sampler.interrupt();
            sampler.join();
        }
        long[] gcAfter = gc();
        Arrays.sort(wall);
        Arrays.sort(cpu);
        Arrays.sort(allocated);
        System.out.printf(java.util.Locale.ROOT, "%s,%d,%.4f,%.4f,%.4f,%.1f,%.1f,%d,%d,%.0f%n",
                name, count, wall[RUNS / 2] / (count * 1e6), wall[RUNS - 1] / (count * 1e6),
                cpu[RUNS / 2] / (count * 1e6), allocated[RUNS / 2] / (count * 1024.0),
                peak.get() / 1048576.0, gcAfter[0] - gcBefore[0], gcAfter[1] - gcBefore[1],
                (double) bytes / (RUNS * count));
    }

    private static long[] gc() {
        long count = 0;
        long time = 0;
        for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += collector.getCollectionCount();
            time += collector.getCollectionTime();
        }
        return new long[] {count, time};
    }

    private static long batch(int count, Work work) throws Exception {
        long bytes = 0;
        for (int i = 0; i < count; i++) {
            bytes += work.run();
        }
        return bytes;
    }

    @FunctionalInterface
    private interface Work {
        long run() throws Exception;
    }
}
