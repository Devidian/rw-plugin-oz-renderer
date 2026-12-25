package de.omegazirkel.risingworld.maprenderer.render;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.FileImageOutputStream;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageInputStreamImpl;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class PngTiles {
    private static final int IHDR_COLOR_TYPE_OFFSET = 25;
    private static final int GRAYSCALE = 0;
    private static final int RGB = 2;

    private PngTiles() {
    }

    static int[] readIfPresent(Path path, int size, int step) throws IOException {
        try (var stream = Files.newInputStream(path);
                var input = new MemoryCacheImageInputStream(stream)) {
            return read(input, size, step);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    static int[] read(ByteBuffer png, int size, int step) throws IOException {
        try (var input = new BufferImageInputStream(png)) {
            return read(input, size, step);
        }
    }

    /** ImageIO can seek directly in the borrowed payload without a second compressed copy. */
    private static final class BufferImageInputStream extends ImageInputStreamImpl {
        private final ByteBuffer bytes;

        private BufferImageInputStream(ByteBuffer bytes) {
            this.bytes = bytes.slice();
        }

        @Override public int read() throws IOException {
            checkClosed();
            bitOffset = 0;
            return streamPos >= length() ? -1 : Byte.toUnsignedInt(bytes.get((int) streamPos++));
        }

        @Override public int read(byte[] target, int offset, int length) throws IOException {
            checkClosed();
            Objects.checkFromIndexSize(offset, length, target.length);
            bitOffset = 0;
            if (length == 0) {
                return 0;
            }
            if (streamPos >= length()) {
                return -1;
            }
            int count = (int) Math.min(length, length() - streamPos);
            bytes.get((int) streamPos, target, offset, count);
            streamPos += count;
            return count;
        }

        @Override public long length() {
            return bytes.limit();
        }
    }

    private static int[] read(ImageInputStream input, int size, int step) throws IOException {
        input.seek(IHDR_COLOR_TYPE_OFFSET);
        int colorType = input.readUnsignedByte();
        input.seek(0);
        ImageReader reader = ImageIO.getImageReadersByFormatName("PNG").next();
        try {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) != size || reader.getHeight(0) != size) {
                throw new IOException("Expected a " + size + "x" + size + " PNG");
            }
            var params = reader.getDefaultReadParam();
            params.setSourceSubsampling(step, step, 0, 0);
            BufferedImage image = reader.read(0, params);
            int[] pixels;
            if (image.getType() == BufferedImage.TYPE_4BYTE_ABGR) {
                pixels = rawAbgr(image);
            } else if (image.getColorModel().getNumColorComponents() == 1) {
                pixels = rawGrayscale(image);
            } else {
                pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
            }
            if ((colorType == GRAYSCALE || colorType == RGB) && image.getColorModel().hasAlpha()) {
                // pngjs clears RGB for a tRNS key. Explicit alpha and palette entries keep their RGB.
                for (int i = 0; i < pixels.length; i++) {
                    if ((pixels[i] >>> 24) == 0) {
                        pixels[i] = 0;
                    }
                }
            }
            return pixels;
        } finally {
            reader.dispose();
        }
    }

    private static int[] rawAbgr(BufferedImage image) {
        var buffer = (DataBufferByte) image.getRaster().getDataBuffer();
        byte[] bytes = buffer.getData();
        int[] pixels = new int[image.getWidth() * image.getHeight()];
        int index = buffer.getOffset();
        for (int i = 0; i < pixels.length; i++) {
            int alpha = Byte.toUnsignedInt(bytes[index++]);
            int blue = Byte.toUnsignedInt(bytes[index++]);
            int green = Byte.toUnsignedInt(bytes[index++]);
            int red = Byte.toUnsignedInt(bytes[index++]);
            pixels[i] = (alpha << 24) | (red << 16) | (green << 8) | blue;
        }
        return pixels;
    }

    // pngjs scales grayscale sample values directly instead of applying a color-space conversion.
    private static int[] rawGrayscale(BufferedImage image) {
        Raster raster = image.getRaster();
        int grayMax = (1 << raster.getSampleModel().getSampleSize(0)) - 1;
        int alphaMax = image.getColorModel().hasAlpha()
                ? (1 << raster.getSampleModel().getSampleSize(1)) - 1 : 0;
        int[] pixels = new int[image.getWidth() * image.getHeight()];
        int index = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int gray = scaleSample(raster.getSample(x, y, 0), grayMax);
                int alpha = alphaMax == 0 ? 255 : scaleSample(raster.getSample(x, y, 1), alphaMax);
                pixels[index++] = (alpha << 24) | (gray << 16) | (gray << 8) | gray;
            }
        }
        return pixels;
    }

    private static int scaleSample(int sample, int max) {
        return (sample * 255 + max / 2) / max;
    }

    static void writeAtomic(Path destination, BufferedImage image, float quality) throws IOException {
        Path directory = destination.getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".tile-", ".tmp");
        try {
            try (var output = new FileImageOutputStream(temporary.toFile())) {
                write(output, image, quality);
            }
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void write(ImageOutputStream output, BufferedImage image, float quality) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("PNG").next();
        try {
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(quality);
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), params);
        } finally {
            writer.dispose();
        }
    }
}
