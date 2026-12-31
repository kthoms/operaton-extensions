/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.TestImages;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.io.IOException;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import org.junit.jupiter.api.Test;

/**
 * The bounds of a decoding: a call that gave up aborts the image reader (which ignores interrupts) and returns its slot,
 * and the memory the decoded image takes is bounded by the bytes per pixel of its type, not only by its pixel count.
 */
class ImageDecodingBoundsTest {

    private static final byte[] SLOW_MAGIC = {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 9, 9, 9, 9};

    /** Whether the slow reader was aborted, and whether it ever returned from read(). */
    private static final AtomicBoolean ABORT_SEEN = new AtomicBoolean();

    private static final AtomicInteger READS_STARTED = new AtomicInteger();

    /** A provider outside the JDK; the codec of the test is told to trust it. */
    private static final class SlowSpi extends ImageReaderSpi {

        SlowSpi() {
            vendorName = "test";
            version = "1";
            names = new String[] {"png"};
            suffixes = new String[] {"slow"};
            MIMETypes = new String[] {"image/x-slow"};
            pluginClassName = SlowReader.class.getName();
            inputTypes = STANDARD_INPUT_TYPE;
        }

        @Override
        public boolean canDecodeInput(Object source) throws IOException {
            ImageInputStream in = (ImageInputStream) source;
            in.mark();
            try {
                byte[] head = new byte[4];
                in.readFully(head);
                return head[0] == SLOW_MAGIC[0] && head[1] == SLOW_MAGIC[1] && head[2] == SLOW_MAGIC[2];
            } finally {
                in.reset();
            }
        }

        @Override
        public ImageReader createReaderInstance(Object extension) {
            return new SlowReader(this);
        }

        @Override
        public String getDescription(Locale locale) {
            return "a reader that never ends unless aborted";
        }
    }

    /** Reads until it is aborted, ignoring interrupts, as a native decoder working on a hostile image does. */
    private static final class SlowReader extends ImageReader {

        SlowReader(ImageReaderSpi spi) {
            super(spi);
        }

        @Override
        public int getNumImages(boolean allowSearch) {
            return 1;
        }

        @Override
        public int getWidth(int imageIndex) {
            return 1;
        }

        @Override
        public int getHeight(int imageIndex) {
            return 1;
        }

        @Override
        public Iterator<ImageTypeSpecifier> getImageTypes(int imageIndex) {
            return List.of(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_BYTE_GRAY))
                    .iterator();
        }

        @Override
        public IIOMetadata getStreamMetadata() {
            return null;
        }

        @Override
        public IIOMetadata getImageMetadata(int imageIndex) {
            return null;
        }

        @Override
        public BufferedImage read(int imageIndex, ImageReadParam param) {
            READS_STARTED.incrementAndGet();
            while (!abortRequested()) {
                try {
                    // a reader that ignores interrupts and only polls the abort flag, like a slow
                    // JDK codec; the sleep paces the polling, it does not wait for a result
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    // ignored on purpose: this reader does not react to interrupts
                    continue;
                }
            }
            ABORT_SEEN.set(true);
            return new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY);
        }
    }

    private static BarcodeService.Settings settings(long maxImagePixels, long timeoutMillis, int slots) {
        BarcodeService.Settings d = BarcodeService.Settings.defaults();
        return new BarcodeService.Settings(
                d.defaultImageFormat(),
                d.defaultWidth(),
                d.defaultHeight(),
                d.maxImageWidth(),
                d.maxImageHeight(),
                d.maxImageBytes(),
                maxImagePixels,
                timeoutMillis,
                slots);
    }

    @Test
    void aDecodingThatTimedOutAbortsItsReaderAndReturnsTheSlot() {
        SlowSpi spi = new SlowSpi();
        IIORegistry registry = IIORegistry.getDefaultInstance();
        registry.registerServiceProvider(spi);
        ExecutorService workers = Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r, "slow-test");
            thread.setDaemon(true);
            return thread;
        });
        ABORT_SEEN.set(false);
        READS_STARTED.set(0);
        BarcodeService.Settings settings = settings(1_000_000, 300, 1);
        try (BarcodeService service =
                new BarcodeService(settings, workers, new ImageCodec(settings, provider -> provider == spi))) {
            assertThatThrownBy(() -> service.decode(SLOW_MAGIC, null, false))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessageContaining("took longer than the operation timeout of 300 ms");

            assertThat(READS_STARTED).hasValue(1);
            // the reader was told to stop although it ignores the interrupt, so the slot is free again
            await().atMost(Duration.ofSeconds(5)).untilTrue(ABORT_SEEN);
            await().atMost(Duration.ofSeconds(5)).until(() -> service.availableSlots() == 1);
        } finally {
            registry.deregisterServiceProvider(spi);
            workers.shutdownNow();
        }
    }

    /** A PNG with 16 bits per sample and an alpha channel: 8 bytes per pixel once decoded. */
    private static byte[] rgba16(int size) {
        ComponentColorModel colorModel = new ComponentColorModel(
                ColorSpace.getInstance(ColorSpace.CS_sRGB),
                true,
                false,
                Transparency.TRANSLUCENT,
                DataBuffer.TYPE_USHORT);
        BufferedImage image =
                new BufferedImage(colorModel, colorModel.createCompatibleWritableRaster(size, size), false, null);
        return TestImages.write(image, "png");
    }

    private static byte[] rgba8(int size) {
        return TestImages.write(new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB), "png");
    }

    @Test
    void theMemoryOfTheDecodedImageIsBoundedByItsBytesPerPixelNotOnlyByItsPixels() {
        // 25 × 25 = 625 pixels are under the pixel limit of 1000; the budget is 4 bytes per pixel of the limit = 4000
        try (BarcodeService service = new BarcodeService(settings(1000, 10_000, 2))) {
            // 8-bit RGBA: 4 bytes per pixel, 2500 bytes: decoded, no barcode in it
            assertThat(service.decode(rgba8(25), null, false).found()).isFalse();

            // 16-bit RGBA: 8 bytes per pixel, 5000 bytes: refused before the pixels are decoded
            assertThatThrownBy(() -> service.decode(rgba16(25), null, false))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("'image' needs 25 × 25 pixels × 8 bytes = 5000 bytes of memory to decode, more than the"
                            + " budget of 4000 bytes (4 bytes per pixel of max-image-pixels)");
            // within the budget: 20 × 20 × 8 = 3200
            assertThat(service.decode(rgba16(20), null, false).found()).isFalse();
        }
    }
}
