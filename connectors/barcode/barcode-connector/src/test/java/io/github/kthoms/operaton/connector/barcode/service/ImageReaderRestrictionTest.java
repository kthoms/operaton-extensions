/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.junit.jupiter.api.Test;

/**
 * Only the JDK's own image readers are used: a reader that a library on the class path registered with ImageIO, even for
 * a supported format name, is refused, so a codec with its own parser is never exposed to an uploaded image.
 */
class ImageReaderRestrictionTest {

    private static final byte[] MAGIC = {(byte) 0xCA, (byte) 0xFE, (byte) 0xD0, (byte) 0x0D, 1, 2, 3, 4};

    /** Counts the readers that were given an input, which is what a used reader does first. */
    private static final AtomicInteger INPUTS = new AtomicInteger();

    /** A provider outside the JDK that claims the magic number above, under the format name of a supported format. */
    private static final class FakeSpi extends ImageReaderSpi {

        FakeSpi() {
            vendorName = "test";
            version = "1";
            names = new String[] {"png"};
            suffixes = new String[] {"fake"};
            MIMETypes = new String[] {"image/x-fake"};
            pluginClassName = FakeReader.class.getName();
            inputTypes = STANDARD_INPUT_TYPE;
        }

        @Override
        public boolean canDecodeInput(Object source) throws IOException {
            ImageInputStream in = (ImageInputStream) source;
            in.mark();
            try {
                byte[] head = new byte[4];
                in.readFully(head);
                return head[0] == MAGIC[0] && head[1] == MAGIC[1] && head[2] == MAGIC[2] && head[3] == MAGIC[3];
            } finally {
                in.reset();
            }
        }

        @Override
        public ImageReader createReaderInstance(Object extension) {
            return new FakeReader(this);
        }

        @Override
        public String getDescription(Locale locale) {
            return "a reader outside the JDK";
        }
    }

    private static final class FakeReader extends ImageReader {

        FakeReader(ImageReaderSpi spi) {
            super(spi);
        }

        @Override
        public void setInput(Object input, boolean seekForwardOnly, boolean ignoreMetadata) {
            INPUTS.incrementAndGet();
            super.setInput(input, seekForwardOnly, ignoreMetadata);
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
            throw new UnsupportedOperationException("not implemented: the fake reader reads nothing");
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
        public java.awt.image.BufferedImage read(int imageIndex, ImageReadParam param) {
            throw new UnsupportedOperationException("not implemented: the fake reader reads nothing");
        }
    }

    @Test
    void aReaderOutsideTheJdkIsNotUsed() throws IOException {
        FakeSpi spi = new FakeSpi();
        IIORegistry registry = IIORegistry.getDefaultInstance();
        registry.registerServiceProvider(spi);
        try {
            // the fake is registered and ImageIO offers it for the magic number
            try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(MAGIC))) {
                Iterator<ImageReader> offered = ImageIO.getImageReaders(in);
                assertThat(offered.hasNext()).isTrue();
                assertThat(offered.next().getOriginatingProvider()).isSameAs(spi);
            }
            INPUTS.set(0);

            try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
                assertThatThrownBy(() -> service.decode(MAGIC, null, false))
                        .isInstanceOf(BarcodeConnectorException.class)
                        .hasMessage(
                                "'image' is not an image in a supported format" + " (PNG, JPEG, GIF, BMP, TIFF, WBMP)");
            }
            assertThat(INPUTS).hasValue(0);
        } finally {
            registry.deregisterServiceProvider(spi);
        }
    }
}
