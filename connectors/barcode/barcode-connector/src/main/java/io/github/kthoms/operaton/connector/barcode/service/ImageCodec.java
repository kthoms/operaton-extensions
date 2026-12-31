/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import com.google.zxing.GrayscaleLuminanceSource;
import com.google.zxing.LuminanceSource;
import com.google.zxing.common.BitMatrix;
import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.SampleModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.spi.ImageReaderWriterSpi;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Turns a barcode's module matrix into a PNG or SVG image, and an image into the luminance the decoder reads. Images are
 * read and written through memory-cached streams, never through ImageIO's file cache. Stateless apart from the
 * immutable settings; thread-safe.
 */
final class ImageCodec {

    /**
     * The decoded image of a decoding may take this many bytes per pixel of {@code max-image-pixels}; the luminance
     * copy takes one more. The default of {@code max-image-pixels} is thus a budget of 64 MiB for the decoded image.
     */
    static final int MAX_BYTES_PER_PIXEL_OF_LIMIT = 4;

    private final BarcodeService.Settings settings;
    private final Predicate<ImageReaderWriterSpi> trustedProvider;

    ImageCodec(BarcodeService.Settings settings) {
        this(settings, ImageCodec::fromJdk);
    }

    /** A codec that uses the readers of the providers the predicate accepts; for tests. */
    ImageCodec(BarcodeService.Settings settings, Predicate<ImageReaderWriterSpi> trustedProvider) {
        this.settings = settings;
        this.trustedProvider = trustedProvider;
    }

    /**
     * The reading of one image, so that a call that gave up can stop it: an image reader does not react to an
     * interrupt, but to {@link ImageReader#abort()}.
     */
    static final class Reading {
        private ImageReader reader;
        private boolean aborted;

        /** Makes the reading stop as soon as the reader notices, and every later step fail. */
        synchronized void abort() {
            aborted = true;
            if (reader != null) {
                reader.abort();
            }
        }

        synchronized void attach(ImageReader attached) {
            reader = attached;
            if (aborted) {
                attached.abort();
            }
        }

        synchronized void detach() {
            reader = null;
        }

        synchronized boolean aborted() {
            return aborted;
        }

        void checkNotAborted() {
            if (aborted() || Thread.currentThread().isInterrupted()) {
                throw new BarcodeConnectorException("The reading of the image was aborted: the operation gave up");
            }
        }
    }

    /**
     * Where the modules go in the image: module {@code (column, row)} covers the pixels from
     * {@code (x0 + column * scaleX, y0 + row * scaleY)} on, {@code scaleX} wide and {@code scaleY} high.
     */
    private record Layout(BitMatrix modules, int width, int height, int x0, int y0, int scaleX, int scaleY) {}

    /**
     * Renders the minimal module matrix (one pixel per module, no quiet zone) into an image of exactly
     * {@code width} × {@code height} pixels: scaled by the largest whole factor that leaves {@code margin} modules of
     * quiet zone on every side and centred. A linear barcode is scaled horizontally only and its bars take the full
     * height.
     *
     * @throws BarcodeConnectorException when the size is too small for the barcode and its quiet zone
     */
    BarcodeService.EncodedImage render(
            BitMatrix modules, BarcodeType type, int margin, int width, int height, ImageFormat format) {
        int needWidth = modules.getWidth() + 2 * margin;
        int scaleX = width / needWidth;
        Layout layout;
        if (type.linear()) {
            if (scaleX < 1) {
                throw tooSmall(type, margin, needWidth + " pixels wide");
            }
            layout = new Layout(modules, width, height, (width - modules.getWidth() * scaleX) / 2, 0, scaleX, height);
        } else {
            int needHeight = modules.getHeight() + 2 * margin;
            int scale = Math.min(scaleX, height / needHeight);
            if (scale < 1) {
                throw tooSmall(type, margin, needWidth + " × " + needHeight + " pixels");
            }
            layout = new Layout(
                    modules,
                    width,
                    height,
                    (width - modules.getWidth() * scale) / 2,
                    (height - modules.getHeight() * scale) / 2,
                    scale,
                    scale);
        }
        byte[] bytes = format == ImageFormat.PNG ? png(layout) : svg(layout);
        return new BarcodeService.EncodedImage(bytes, format, width, height);
    }

    private static BarcodeConnectorException tooSmall(BarcodeType type, int margin, String needed) {
        return new BarcodeConnectorException(
                "The image is too small for this %s: with a margin of %d modules it needs at least %s; raise 'width'"
                                .formatted(type, margin, needed)
                        + " and 'height', or lower 'margin'");
    }

    /** A 1-bit PNG; in the default palette of a binary image a set bit is white. */
    private static byte[] png(Layout layout) {
        BufferedImage image = new BufferedImage(layout.width(), layout.height(), BufferedImage.TYPE_BYTE_BINARY);
        byte[] data = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
        int stride = (layout.width() + 7) / 8;
        Arrays.fill(data, (byte) 0xFF);
        BitMatrix modules = layout.modules();
        byte[] rowBits = new byte[stride];
        for (int row = 0; row < modules.getHeight(); row++) {
            Arrays.fill(rowBits, (byte) 0xFF);
            for (int column = 0; column < modules.getWidth(); column++) {
                if (modules.get(column, row)) {
                    int from = layout.x0() + column * layout.scaleX();
                    for (int x = from; x < from + layout.scaleX(); x++) {
                        rowBits[x >> 3] &= (byte) ~(0x80 >> (x & 7));
                    }
                }
            }
            int y0 = layout.y0() + row * layout.scaleY();
            for (int y = y0; y < y0 + layout.scaleY(); y++) {
                System.arraycopy(rowBits, 0, data, y * stride, stride);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter writer = jdkPngWriter();
        try (ImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(image);
        } catch (IOException e) {
            throw BarcodeConnectorException.libraryFailure("The PNG image cannot be written", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /** An SVG document with one path: a rectangle per horizontal run of dark modules. */
    private static byte[] svg(Layout layout) {
        StringBuilder svg = new StringBuilder(256);
        svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<svg xmlns=\"http://www.w3.org/2000/svg\" version=\"1.1\" width=\"")
                .append(layout.width())
                .append("\" height=\"")
                .append(layout.height())
                .append("\" viewBox=\"0 0 ")
                .append(layout.width())
                .append(' ')
                .append(layout.height())
                .append("\" shape-rendering=\"crispEdges\">\n")
                .append("<rect width=\"")
                .append(layout.width())
                .append("\" height=\"")
                .append(layout.height())
                .append("\" fill=\"#ffffff\"/>\n<path fill=\"#000000\" d=\"");
        BitMatrix modules = layout.modules();
        for (int row = 0; row < modules.getHeight(); row++) {
            int column = 0;
            while (column < modules.getWidth()) {
                if (!modules.get(column, row)) {
                    column++;
                    continue;
                }
                int start = column;
                while (column < modules.getWidth() && modules.get(column, row)) {
                    column++;
                }
                int runWidth = (column - start) * layout.scaleX();
                svg.append('M')
                        .append(layout.x0() + start * layout.scaleX())
                        .append(' ')
                        .append(layout.y0() + row * layout.scaleY())
                        .append('h')
                        .append(runWidth)
                        .append('v')
                        .append(layout.scaleY())
                        .append('h')
                        .append(-runWidth)
                        .append('z');
            }
        }
        svg.append("\"/>\n</svg>\n");
        return svg.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Reads an image into one luminance byte per pixel. The size the image's header declares is checked against the
     * pixel limit before any pixel is decoded, so a small file that declares a huge image (a decompression bomb) costs
     * nothing. Transparent pixels count as white, the paper colour.
     *
     * @throws BarcodeConnectorException for an image that is not in a supported raster format, is malformed, or
     *     declares more pixels than {@code max-image-pixels}
     */
    LuminanceSource luminance(byte[] bytes) {
        return luminance(bytes, new Reading());
    }

    /** As {@link #luminance(byte[])}; the reading can be aborted through the handle. */
    LuminanceSource luminance(byte[] bytes, Reading reading) {
        BufferedImage image = read(bytes, reading);
        reading.checkNotAborted();
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] luminance = new byte[width * height];
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            reading.checkNotAborted();
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int x = 0; x < width; x++) {
                int argb = row[x];
                int alpha = argb >>> 24;
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                // ITU-R BT.601 weights in fixed point, as ZXing's own image sources compute them
                int gray = (306 * r + 601 * g + 117 * b + 0x200) >> 10;
                // composite onto white: a transparent pixel is the paper colour
                gray = (gray * alpha + 255 * (255 - alpha)) / 255;
                luminance[y * width + x] = (byte) gray;
            }
        }
        return new GrayscaleLuminanceSource(width, height, luminance);
    }

    private BufferedImage read(byte[] bytes, Reading reading) {
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            ImageReader reader = trustedReader(in);
            if (reader == null) {
                throw new BarcodeConnectorException(
                        looksLikeSvg(bytes)
                                ? "'image' is an SVG document; only raster images can be decoded (PNG, JPEG, GIF, BMP, TIFF, WBMP)"
                                : "'image' is not an image in a supported format (PNG, JPEG, GIF, BMP, TIFF, WBMP)");
            }
            try {
                reader.setInput(in, true, true);
                long width = reader.getWidth(0);
                long height = reader.getHeight(0);
                if (width < 1 || height < 1) {
                    throw new BarcodeConnectorException(
                            "'image' declares a size of %d × %d pixels".formatted(width, height));
                }
                if (width * height > settings.maxImagePixels()) {
                    throw new BarcodeConnectorException(
                            "'image' has %d × %d = %d pixels, more than the limit of %d (max-image-pixels)"
                                    .formatted(width, height, width * height, settings.maxImagePixels()));
                }
                requireMemoryBudget(reader, width, height);
                reading.attach(reader);
                try {
                    return reader.read(0);
                } finally {
                    reading.detach();
                }
            } finally {
                reader.dispose();
            }
        } catch (BarcodeConnectorException e) {
            throw e;
        } catch (IIOException e) {
            throw BarcodeConnectorException.classified("'image' is malformed and cannot be read", e);
        } catch (IOException | RuntimeException e) {
            throw BarcodeConnectorException.libraryFailure("'image' cannot be read", e);
        }
    }

    /**
     * Refuses an image whose decoded form, in the type the reader decodes to, takes more than
     * {@value #MAX_BYTES_PER_PIXEL_OF_LIMIT} bytes per pixel of the pixel limit. The type is the first the reader
     * offers, which is the one {@code read(0)} produces.
     */
    private void requireMemoryBudget(ImageReader reader, long width, long height) throws IOException {
        Iterator<ImageTypeSpecifier> types = reader.getImageTypes(0);
        if (!types.hasNext()) {
            throw new BarcodeConnectorException("'image' has no type that can be decoded");
        }
        SampleModel model = types.next().getSampleModel();
        long bytesPerPixel =
                Math.max(1, (long) model.getNumDataElements() * DataBuffer.getDataTypeSize(model.getDataType()) / 8);
        long pixels = width * height;
        long budget = settings.maxImagePixels() * MAX_BYTES_PER_PIXEL_OF_LIMIT;
        if (pixels * bytesPerPixel > budget) {
            throw new BarcodeConnectorException(
                    ("'image' needs %d × %d pixels × %d bytes = %d bytes of memory to decode, more than the budget of %d"
                                    + " bytes (%d bytes per pixel of max-image-pixels)")
                            .formatted(
                                    width,
                                    height,
                                    bytesPerPixel,
                                    pixels * bytesPerPixel,
                                    budget,
                                    MAX_BYTES_PER_PIXEL_OF_LIMIT));
        }
    }

    /** The formats the connector documents; a reader of any other format is not used. */
    private static final Set<String> SUPPORTED_FORMATS = Set.of("png", "jpeg", "gif", "bmp", "tiff", "wbmp");

    /** Only the JDK's own image codecs are used, never a reader a library on the classpath registered with ImageIO. */
    private static final String JDK_MODULE = "java.desktop";

    static boolean fromJdk(ImageReaderWriterSpi provider) {
        return provider != null
                && JDK_MODULE.equals(provider.getClass().getModule().getName());
    }

    private static boolean supportedFormat(String[] formatNames) {
        for (String name : formatNames) {
            if (SUPPORTED_FORMATS.contains(name.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** The first JDK reader for a supported format that accepts the stream, or {@code null}; others are disposed. */
    private ImageReader trustedReader(ImageInputStream in) {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
        while (readers.hasNext()) {
            ImageReader candidate = readers.next();
            ImageReaderSpi provider = candidate.getOriginatingProvider();
            if (trustedProvider.test(provider) && supportedFormat(provider.getFormatNames())) {
                return candidate;
            }
            candidate.dispose();
        }
        return null;
    }

    private static ImageWriter jdkPngWriter() {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("png");
        while (writers.hasNext()) {
            ImageWriter candidate = writers.next();
            if (fromJdk(candidate.getOriginatingProvider())) {
                return candidate;
            }
            candidate.dispose();
        }
        throw new BarcodeConnectorException("The JDK's PNG image writer is not available");
    }

    private static boolean looksLikeSvg(byte[] bytes) {
        String start = new String(bytes, 0, Math.min(bytes.length, 512), StandardCharsets.UTF_8)
                .stripLeading()
                .toLowerCase(Locale.ROOT);
        return start.startsWith("<svg") || (start.startsWith("<?xml") && start.contains("<svg"));
    }
}
