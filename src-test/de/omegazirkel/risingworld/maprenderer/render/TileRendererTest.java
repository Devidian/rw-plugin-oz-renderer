package de.omegazirkel.risingworld.maprenderer.render;

import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.SATELLITE;
import static de.omegazirkel.risingworld.maprenderer.render.TileKey.Layer.TERRAIN;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TileRendererTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void terrainUsesSchemaSixPaletteHeightAndNorthUpOrientation() throws IOException {
        Path root = temporary.getRoot().toPath();
        var renderer = new TileRenderer(root);
        TileKey tile = TileKey.forChunk(TERRAIN, -1, -2);
        byte[] heights = new byte[4096];
        byte[] textures = new byte[1024];
        fill(heights, textures, 41);
        sample(heights, textures, 0, 0, 90, 25);
        sample(heights, textures, 1, 0, 90.01f, 105);
        sample(heights, textures, 2, 0, 100, 255);
        sample(heights, textures, 3, 0, Float.NaN, 141);
        sample(heights, textures, 4, 0, 100, 99);
        sample(heights, textures, 0, 31, 100, 25);

        renderer.renderTerrain(tile, List.of(new TileRenderer.TerrainChunk(-1, -2, heights, textures)));
        BufferedImage image = read(root, tile);
        assertEquals(Path.of("8", "-1", "-1.png"), tile.relativePath());
        assertEquals(256, image.getWidth());
        assertEquals(0xff496f73, image.getRGB(128, 255));
        assertEquals(0xff496f73, image.getRGB(131, 252));
        assertEquals(0xff77784b, image.getRGB(132, 255));
        assertEquals(0xffcfdada, image.getRGB(136, 255));
        assertEquals(0xff607545, image.getRGB(140, 255));
        assertEquals(0xff7a7468, image.getRGB(144, 255));
        assertEquals(0xffedf2f2, image.getRGB(128, 128));
        assertEquals(0xff52763b, image.getRGB(128, 132));
        assertEquals(0, image.getRGB(127, 255));
        assertEquals(0, image.getRGB(128, 127));
    }

    @Test
    public void terrainUpdatesPreservePreviouslyPublishedQuadrants() throws IOException {
        Path root = temporary.getRoot().toPath();
        var renderer = new TileRenderer(root);
        TileKey tile = TileKey.forChunk(TERRAIN, 0, 0);
        renderer.renderTerrain(tile, List.of(terrain(0, 0, 17), terrain(1, 0, 1)));
        renderer.renderTerrain(tile, List.of(terrain(0, 1, 25), terrain(0, 0, 41)));

        BufferedImage image = read(root, tile);
        assertEquals(0xffedf2f2, image.getRGB(0, 0));
        assertEquals(0, image.getRGB(255, 0));
        assertEquals(0xff52763b, image.getRGB(0, 255));
        assertEquals(0xff777b78, image.getRGB(255, 255));
    }

    @Test
    public void satelliteResamplesAllProviderSizesAndKeepsStraightAlpha() throws IOException {
        Path root = temporary.getRoot().toPath();
        var renderer = new TileRenderer(root);
        TileKey tile = TileKey.forChunk(SATELLITE, -2, 1);
        for (int size : new int[] {64, 128, 256, 512, 1024}) {
            BufferedImage source = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            source.setRGB(0, 0, 0x00123456);
            source.setRGB(17 * size / 128, 31 * size / 128, 0x7f234567);
            source.setRGB(127 * size / 128, 127 * size / 128, 0xffc0b0a0);
            renderer.renderSatellite(tile, List.of(new TileRenderer.SatelliteChunk(-2, 1, size, png(source))));
            BufferedImage result = read(root, tile);
            assertEquals(Path.of("satellite", "8", "-1", "0.png"), tile.relativePath());
            assertEquals(0x00123456, result.getRGB(0, 0));
            assertEquals(0x7f234567, result.getRGB(17, 31));
            assertEquals(0xffc0b0a0, result.getRGB(127, 127));
            assertEquals(0, result.getRGB(0, 128));
        }

        BufferedImage gray = new BufferedImage(64, 64, BufferedImage.TYPE_USHORT_GRAY);
        gray.getRaster().setSample(0, 0, 0, 32768);
        renderer.renderSatellite(tile, List.of(new TileRenderer.SatelliteChunk(-1, 0, 64, png(gray))));
        BufferedImage result = read(root, tile);
        assertEquals(0xff808080, result.getRGB(128, 128));
        assertEquals(0x7f234567, result.getRGB(17, 31));
    }

    @Test
    public void rebuildsSparseParentsForBothLayersInDescendingOrder() throws IOException {
        Path root = temporary.getRoot().toPath();
        var renderer = new TileRenderer(root);
        var baseTiles = new ArrayList<TileKey>();
        for (TileKey.Layer layer : TileKey.Layer.values()) {
            for (int[] coordinate : new int[][] {{-2, -2}, {-1, -2}, {-2, -1}}) {
                var base = new TileKey(layer, 8, coordinate[0], coordinate[1]);
                BufferedImage child = TileRenderer.newTile();
                child.setRGB(4, 6, 0x7f234567);
                child.setRGB(5, 6, 0xffff0000);
                child.setRGB(254, 254, 0xff123456);
                child.setRGB(0, 0, 0xff010203);
                write(root, base, child);
                baseTiles.add(base);
            }
        }
        baseTiles.add(baseTiles.getFirst());
        List<TileKey> parents = TileKey.affectedParents(baseTiles);
        assertEquals(16, parents.size());
        for (int i = 0; i < parents.size(); i++) {
            TileKey parent = parents.get(i);
            assertEquals(7 - i / 2, parent.zoom());
            assertEquals(-1, parent.x());
            assertEquals(-1, parent.z());
            renderer.renderParent(parent);
        }

        for (TileKey.Layer layer : TileKey.Layer.values()) {
            BufferedImage image = read(root, new TileKey(layer, 7, -1, -1));
            assertEquals(0x7f234567, image.getRGB(2, 3));
            assertEquals(0x7f234567, image.getRGB(2, 131));
            assertEquals(0x7f234567, image.getRGB(130, 131));
            assertEquals(0xff123456, image.getRGB(127, 127));
            assertEquals(0, image.getRGB(130, 3));
            assertEquals(0xff010203, read(root, new TileKey(layer, 0, -1, -1)).getRGB(254, 0));
            assertFalse(Files.exists(root.resolve(new TileKey(layer, 7, 0, -1).relativePath())));
        }
    }

    @Test
    public void failuresPreservePublishedBaseAndParentFiles() throws IOException {
        Path root = temporary.getRoot().toPath();
        var renderer = new TileRenderer(root);
        TileKey base = TileKey.forChunk(SATELLITE, 0, 0);
        var image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        var good = new TileRenderer.SatelliteChunk(0, 0, 64, png(image));
        renderer.renderSatellite(base, List.of(good));
        byte[] before = Files.readAllBytes(root.resolve(base.relativePath()));
        var bad = new TileRenderer.SatelliteChunk(1, 0, 128, good.png());
        assertThrows(IOException.class, () -> renderer.renderSatellite(base, List.of(good, bad)));
        assertThrows(IllegalArgumentException.class, () -> renderer.renderSatellite(base, List.of(good, good)));
        assertArrayEquals(before, Files.readAllBytes(root.resolve(base.relativePath())));

        TileKey parent = base.parent();
        renderer.renderParent(parent);
        Path path = root.resolve(parent.relativePath());
        byte[] parentBefore = Files.readAllBytes(path);
        Files.write(root.resolve(base.relativePath()), new byte[] {1, 2, 3});
        assertThrows(IOException.class, () -> renderer.renderParent(parent));
        assertArrayEquals(parentBefore, Files.readAllBytes(path));

        // A missing child is transparent. A directory at a child path remains an I/O failure.
        Files.delete(root.resolve(base.relativePath()));
        Files.createDirectory(root.resolve(base.relativePath()));
        assertThrows(IOException.class, () -> renderer.renderParent(parent));
        assertArrayEquals(parentBefore, Files.readAllBytes(path));
    }

    @Test
    public void rejectsWrongLayerAndOutOfTileChunks() {
        var renderer = new TileRenderer(temporary.getRoot().toPath());
        TileKey base = TileKey.forChunk(TERRAIN, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> renderer.renderParent(base));
        assertThrows(IllegalArgumentException.class, () -> renderer.renderTerrain(base.parent(), List.of(terrain(0, 0, 1))));
        assertThrows(IllegalArgumentException.class, () -> renderer.renderTerrain(base, List.of(terrain(-1, 0, 1))));
        assertThrows(IllegalArgumentException.class, () -> renderer.renderSatellite(base, List.of()));
        assertThrows(IllegalArgumentException.class, () -> TileKey.affectedParents(List.of(base.parent())));
    }

    @Test
    public void consumesRemainingProviderBuffersWithoutMovingTheirPositions() throws IOException {
        Path root = temporary.getRoot().toPath();
        var renderer = new TileRenderer(root);
        var heights = ByteBuffer.allocateDirect(4098);
        heights.position(2);
        var textures = ByteBuffer.allocateDirect(1025);
        textures.position(1);
        TileKey terrain = TileKey.forChunk(TERRAIN, 0, 0);
        var chunk = new TileRenderer.TerrainChunk(0, 0, heights.asReadOnlyBuffer(), textures);
        assertEquals(2, heights.position());
        assertEquals(1, textures.position());
        chunk.heights().getFloat();
        renderer.renderTerrain(terrain, List.of(chunk));
        assertEquals(0xff496f73, read(root, terrain).getRGB(0, 255));

        BufferedImage source = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(0, 0, 0xff012345);
        byte[] data = png(source);
        var buffer = ByteBuffer.allocateDirect(data.length + 2);
        buffer.position(2).put(data).position(2);
        var satellite = new TileRenderer.SatelliteChunk(0, 1, 64, buffer.asReadOnlyBuffer());
        satellite.png().get();
        TileKey satelliteTile = TileKey.forChunk(SATELLITE, 0, 1);
        renderer.renderSatellite(satelliteTile, List.of(satellite));
        assertEquals(0xff012345, read(root, satelliteTile).getRGB(0, 0));
        assertEquals(2, buffer.position());
    }

    @Test
    public void normalizesPngTransparencyKeysLikeExternalRenderer() throws IOException {
        BufferedImage rgb = new BufferedImage(64, 64, BufferedImage.TYPE_3BYTE_BGR);
        rgb.setRGB(0, 0, 0xff123456);
        rgb.setRGB(1, 0, 0xff123457);
        var key = new IIOMetadataNode("tRNS_RGB");
        key.setAttribute("red", "18");
        key.setAttribute("green", "52");
        key.setAttribute("blue", "86");
        int[] pixels = PngTiles.read(ByteBuffer.wrap(pngWithTransparencyKey(rgb, key)), 64, 1);
        assertEquals(0, pixels[0]);
        assertEquals(0xff123457, pixels[1]);

        BufferedImage gray = new BufferedImage(64, 64, BufferedImage.TYPE_BYTE_GRAY);
        gray.getRaster().setSample(0, 0, 0, 127);
        gray.getRaster().setSample(1, 0, 0, 128);
        key = new IIOMetadataNode("tRNS_Grayscale");
        key.setAttribute("gray", "127");
        pixels = PngTiles.read(ByteBuffer.wrap(pngWithTransparencyKey(gray, key)), 64, 1);
        assertEquals(0, pixels[0]);
        assertEquals(0xff808080, pixels[1]);
    }

    private static byte[] pngWithTransparencyKey(BufferedImage image, IIOMetadataNode key) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(bytes)) {
            var writer = ImageIO.getImageWritersByFormatName("PNG").next();
            try {
                var params = writer.getDefaultWriteParam();
                var metadata = writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), params);
                var root = new IIOMetadataNode(metadata.getNativeMetadataFormatName());
                var trns = new IIOMetadataNode("tRNS");
                trns.appendChild(key);
                root.appendChild(trns);
                metadata.mergeTree(root.getNodeName(), root);
                writer.setOutput(stream);
                writer.write(null, new IIOImage(image, null, metadata), params);
            } finally {
                writer.dispose();
            }
        }
        return bytes.toByteArray();
    }

    private static TileRenderer.TerrainChunk terrain(int x, int z, int texture) {
        byte[] heights = new byte[4096];
        byte[] textures = new byte[1024];
        fill(heights, textures, texture);
        return new TileRenderer.TerrainChunk(x, z, heights, textures);
    }

    private static void fill(byte[] heights, byte[] textures, int texture) {
        var floats = ByteBuffer.wrap(heights).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < textures.length; i++) {
            floats.putFloat(100f);
            textures[i] = (byte) texture;
        }
    }

    private static void sample(byte[] heights, byte[] textures, int x, int z, float height, int texture) {
        int index = z * 32 + x;
        textures[index] = (byte) texture;
        ByteBuffer.wrap(heights).order(ByteOrder.LITTLE_ENDIAN).putFloat(index * Float.BYTES, height);
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "PNG", output);
        return output.toByteArray();
    }

    private static void write(Path root, TileKey tile, BufferedImage image) throws IOException {
        Path path = root.resolve(tile.relativePath());
        Files.createDirectories(path.getParent());
        Files.write(path, png(image));
    }

    private static BufferedImage read(Path root, TileKey tile) throws IOException {
        return ImageIO.read(root.resolve(tile.relativePath()).toFile());
    }
}
