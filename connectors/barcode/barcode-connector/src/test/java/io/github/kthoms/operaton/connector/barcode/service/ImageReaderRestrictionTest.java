/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.TestImages;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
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

    /** Counts the header probes of the fake provider: a provider that is only asked has already seen the bytes. */
    private static final AtomicInteger CAN_DECODE = new AtomicInteger();

    /** Counts the readers the fake provider created. */
    private static final AtomicInteger CREATED = new AtomicInteger();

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
            CAN_DECODE.incrementAndGet();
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
            CREATED.incrementAndGet();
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
            CAN_DECODE.set(0);
            CREATED.set(0);

            try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
                assertThatThrownBy(() -> service.decode(MAGIC, null, false))
                        .isInstanceOf(BarcodeConnectorException.class)
                        .hasMessage(
                                "'image' is not an image in a supported format" + " (PNG, JPEG, GIF, BMP, TIFF, WBMP)");
            }
            assertThat(INPUTS).hasValue(0);
            assertThat(CAN_DECODE)
                    .as("the fake provider was asked about the uploaded bytes")
                    .hasValue(0);
            assertThat(CREATED).as("the fake provider created a reader").hasValue(0);

            // a real PNG is still read, by the JDK's reader, without the fake provider being involved
            try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
                byte[] png = service.encode(new BarcodeService.EncodeRequest(
                                BarcodeType.QR_CODE, "still-readable", ImageFormat.PNG, 200, 200, null, null, false))
                        .bytes();
                assertThat(service.decode(png, List.of(), false).text()).isEqualTo("still-readable");
            }
            assertThat(CAN_DECODE).hasValue(0);
            assertThat(CREATED).hasValue(0);
            assertThat(INPUTS).hasValue(0);
        } finally {
            registry.deregisterServiceProvider(spi);
        }
    }
    /** A BMP file header (14 bytes) and a BITMAPINFOHEADER (40 bytes) that declare a 1 × 1 image with the compression. */
    private static byte[] bmpDeclaring(int compression, byte[] payload) {
        java.nio.ByteBuffer b =
                java.nio.ByteBuffer.allocate(54 + payload.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(54 + payload.length).putInt(0).putInt(54);
        b.putInt(40).putInt(1).putInt(1).putShort((short) 1).putShort((short) 0).putInt(compression);
        b.putInt(payload.length).putInt(0).putInt(0).putInt(0).putInt(0);
        b.put(payload);
        return b.array();
    }

    @Test
    void aBmpThatEmbedsAPngOrJpegIsRefused() {
        byte[] png = TestImages.write(
                new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB), "png");
        byte[] jpeg = TestImages.write(
                new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpeg");
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            assertThatThrownBy(() -> service.decode(bmpDeclaring(5, png), List.of(), false))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessageContaining("BMP that embeds a JPEG or PNG image (BI_PNG)");
            assertThatThrownBy(() -> service.decode(bmpDeclaring(4, jpeg), List.of(), false))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessageContaining("BMP that embeds a JPEG or PNG image (BI_JPEG)");
        }
    }

    @Test
    void aTiffWithJpegCompressionIsRefusedAndAPlainBmpAndTiffAreRead() throws IOException {
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            byte[] qr = service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "plain-container", ImageFormat.PNG, 200, 200, null, null, false))
                    .bytes();
            java.awt.image.BufferedImage image = TestImages.read(qr);
            java.awt.image.BufferedImage rgb =
                    new java.awt.image.BufferedImage(200, 200, java.awt.image.BufferedImage.TYPE_INT_RGB);
            rgb.getGraphics().drawImage(image, 0, 0, null);

            assertThat(service.decode(TestImages.write(rgb, "bmp"), List.of(), false)
                            .text())
                    .isEqualTo("plain-container");
            assertThat(service.decode(TestImages.write(rgb, "tiff"), List.of(), false)
                            .text())
                    .isEqualTo("plain-container");

            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageWriter writer =
                    ImageIO.getImageWritersByFormatName("tiff").next();
            javax.imageio.ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionType("JPEG");
            try (javax.imageio.stream.ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
                writer.setOutput(ios);
                writer.write(null, new javax.imageio.IIOImage(rgb, null, null), param);
            } finally {
                writer.dispose();
            }
            assertThatThrownBy(() -> service.decode(out.toByteArray(), List.of(), false))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessageContaining("TIFF with JPEG compression");
        }
    }

    @Test
    void aTruncatedUploadIsReportedAsNotAnImage() {
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            for (byte[] tiny : new byte[][] {{1}, {(byte) 0x89, 'P'}, {'B'}}) {
                assertThatThrownBy(() -> service.decode(tiny, List.of(), false))
                        .isInstanceOf(BarcodeConnectorException.class)
                        .hasMessage(
                                "'image' is not an image in a supported format" + " (PNG, JPEG, GIF, BMP, TIFF, WBMP)");
            }
        }
    }
}
