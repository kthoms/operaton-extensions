/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.TestImages;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * The SVG output is a valid SVG document of the requested size whose rectangles cover exactly the dark pixels of the
 * PNG of the same request: drawn back into an image, it decodes to the same text.
 */
class SvgTest {

    static final BarcodeService SERVICE = new BarcodeService(BarcodeService.Settings.defaults());

    private static final Pattern RUN = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v(\\d+)h-(\\d+)z");

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    @ParameterizedTest
    @EnumSource(BarcodeType.class)
    void theSvgPaintsTheSamePixelsAsThePngAndDecodes(BarcodeType type) throws Exception {
        String content = switch (type) {
            case EAN_13 -> "4006381333931";
            case EAN_8 -> "96385074";
            case UPC_A -> "036000291452";
            default -> "SVG-4711";
        };
        BarcodeService.EncodedImage svg = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, content, ImageFormat.SVG, 500, 250, null, null, false));
        BarcodeService.EncodedImage png = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, 500, 250, null, null, false));

        Document document = parse(svg.bytes());
        Element root = document.getDocumentElement();
        assertThat(root.getNamespaceURI()).isEqualTo("http://www.w3.org/2000/svg");
        assertThat(root.getLocalName()).isEqualTo("svg");
        assertThat(root.getAttribute("width")).isEqualTo("500");
        assertThat(root.getAttribute("height")).isEqualTo("250");
        assertThat(root.getAttribute("viewBox")).isEqualTo("0 0 500 250");
        Element path = (Element) document.getElementsByTagNameNS("http://www.w3.org/2000/svg", "path")
                .item(0);

        BufferedImage drawn = draw(path.getAttribute("d"), 500, 250);
        BufferedImage reference = TestImages.read(png.bytes());
        for (int y = 0; y < 250; y++) {
            for (int x = 0; x < 500; x++) {
                assertThat(drawn.getRGB(x, y) & 0xFFFFFF)
                        .as("pixel %d,%d", x, y)
                        .isEqualTo(reference.getRGB(x, y) & 0xFFFFFF);
            }
        }
        assertThat(SERVICE.decode(TestImages.write(drawn, "png"), List.of(type), false)
                        .text())
                .isEqualTo(content);
    }

    @Test
    void anSvgImageIsRefusedForDecodingWithAnExplanation() {
        byte[] svg = SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.QR_CODE, "4711", ImageFormat.SVG, null, null, null, null, false))
                .bytes();

        assertThatThrownBy(() -> SERVICE.decode(svg, null, true))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage("'image' is an SVG document; only raster images can be decoded (PNG, JPEG, GIF, BMP, TIFF,"
                        + " WBMP)");
    }

    @Test
    void theSvgIsUtf8Xml() {
        byte[] svg = SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.QR_CODE, "4711", ImageFormat.SVG, null, null, null, null, false))
                .bytes();

        assertThat(new String(svg, StandardCharsets.UTF_8)).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
    }

    private static Document parse(byte[] svg) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(svg));
    }

    private static BufferedImage draw(String d, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, 0xFFFFFF);
            }
        }
        Matcher run = RUN.matcher(d);
        int end = 0;
        while (run.find()) {
            assertThat(run.start()).as("only runs in the path").isEqualTo(end);
            end = run.end();
            int x0 = Integer.parseInt(run.group(1));
            int y0 = Integer.parseInt(run.group(2));
            int w = Integer.parseInt(run.group(3));
            int h = Integer.parseInt(run.group(4));
            assertThat(run.group(5)).isEqualTo(run.group(3));
            for (int y = y0; y < y0 + h; y++) {
                for (int x = x0; x < x0 + w; x++) {
                    image.setRGB(x, y, 0);
                }
            }
        }
        assertThat(end).isEqualTo(d.length());
        return image;
    }
}
