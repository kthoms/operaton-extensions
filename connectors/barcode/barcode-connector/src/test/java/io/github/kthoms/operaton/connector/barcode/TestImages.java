/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;

/** Images for the tests, generated in memory: no binary fixture is committed. */
public final class TestImages {

    private TestImages() {}

    public static BufferedImage read(byte[] image) {
        try {
            BufferedImage read = ImageIO.read(new ByteArrayInputStream(image));
            if (read == null) {
                throw new IllegalStateException("not an image");
            }
            return read;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] write(BufferedImage image, String format) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, format, out)) {
                throw new IllegalStateException("no writer for " + format);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /**
     * A QR Code whose first mode is FNC1 (a GS1 QR Code, symbology identifier {@code ]Q3}) with the given content as it
     * is: unlike the service, this does not validate the content as element strings.
     */
    public static byte[] qrWithFnc1(String content) {
        java.util.Map<com.google.zxing.EncodeHintType, Object> hints =
                new java.util.EnumMap<>(com.google.zxing.EncodeHintType.class);
        hints.put(com.google.zxing.EncodeHintType.GS1_FORMAT, Boolean.TRUE);
        hints.put(com.google.zxing.EncodeHintType.MARGIN, 0);
        com.google.zxing.common.BitMatrix matrix;
        try {
            matrix = new com.google.zxing.MultiFormatWriter()
                    .encode(content, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (com.google.zxing.WriterException e) {
            throw new IllegalStateException(e);
        }
        int scale = 8;
        int quiet = 4;
        int size = (matrix.getWidth() + 2 * quiet) * scale;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, size, size);
        g.setColor(Color.BLACK);
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                if (matrix.get(x, y)) {
                    g.fillRect((x + quiet) * scale, (y + quiet) * scale, scale, scale);
                }
            }
        }
        g.dispose();
        return write(image, "png");
    }

    /** A white image of the given size. */
    public static byte[] blank(int width, int height, String format) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        return write(image, format);
    }

    /**
     * A scanned page: an A6 page at 150 dpi (620 × 874) in colour, with the barcode image pasted at
     * an offset, lines of print, slightly grey paper, saved as JPEG (lossy, like a scanner).
     */
    public static byte[] scannedPage(byte[] barcodePng, int x, int y) {
        BufferedImage page = new BufferedImage(620, 874, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = page.createGraphics();
        g.setColor(new Color(0xF2, 0xF0, 0xEA));
        g.fillRect(0, 0, page.getWidth(), page.getHeight());
        g.setColor(new Color(0x20, 0x20, 0x30));
        // lines of "text" as dark strokes (no font: headless JVMs on CI may have none)
        for (int line = 0; line < 6; line++) {
            g.fillRect(40, 50 + line * 22, 300 + (line % 3) * 60, 9);
        }
        g.drawImage(read(barcodePng), x, y, null);
        g.dispose();
        return write(page, "jpg");
    }

    /** A PNG with an alpha channel: the barcode in black on a fully transparent background. */
    public static byte[] transparent(byte[] barcodePng) {
        BufferedImage barcode = read(barcodePng);
        BufferedImage image = new BufferedImage(barcode.getWidth(), barcode.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < barcode.getHeight(); y++) {
            for (int x = 0; x < barcode.getWidth(); x++) {
                boolean dark = (barcode.getRGB(x, y) & 0xFF) < 128;
                image.setRGB(x, y, dark ? 0xFF000000 : 0x00000000);
            }
        }
        return write(image, "png");
    }
}
