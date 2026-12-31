/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.Result;
import com.google.zxing.ResultPoint;
import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.TestImages;
import java.awt.image.BufferedImage;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every format is encoded and decoded again; the options of each format change the image as documented. */
class RoundTripTest {

    static final BarcodeService SERVICE = new BarcodeService(BarcodeService.Settings.defaults());

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    static Stream<Arguments> contents() {
        return Stream.of(
                Arguments.of(BarcodeType.QR_CODE, "https://example.org/track/4711?carrier=acme"),
                Arguments.of(BarcodeType.DATA_MATRIX, "PARCEL-4711/2026"),
                Arguments.of(BarcodeType.PDF_417, "Shipment 4711; 3 pallets; ACME Logistics"),
                Arguments.of(BarcodeType.AZTEC, "TICKET 2026-03-04 ROW 12 SEAT 7"),
                Arguments.of(BarcodeType.CODE_128, "PARCEL-4711-de"),
                Arguments.of(BarcodeType.CODE_39, "PARCEL-4711"),
                Arguments.of(BarcodeType.EAN_13, "4006381333931"),
                Arguments.of(BarcodeType.EAN_8, "96385074"),
                Arguments.of(BarcodeType.UPC_A, "036000291452"));
    }

    @ParameterizedTest
    @MethodSource("contents")
    void everyFormatDecodesToTheEncodedText(BarcodeType type, String content) {
        BarcodeService.EncodedImage image = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, 600, 300, null, null, false));

        assertThat(image.width()).isEqualTo(600);
        assertThat(image.height()).isEqualTo(300);
        BufferedImage png = TestImages.read(image.bytes());
        assertThat(png.getWidth()).isEqualTo(600);
        assertThat(png.getHeight()).isEqualTo(300);

        BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(), false);
        assertThat(decoded.found()).isTrue();
        assertThat(decoded.text()).isEqualTo(content);
        assertThat(decoded.type()).isEqualTo(type);
        assertThat(decoded.gs1()).isFalse();
        assertThat(decoded.gs1Text()).isNull();
        assertThat(decoded.gs1Elements()).isNull();
    }

    @Test
    void theCheckDigitOfAnEanIsAddedWhenItIsLeftOut() {
        BarcodeService.EncodedImage image =
                SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.EAN_13, "400638133393"));

        assertThat(SERVICE.decode(image.bytes(), List.of(BarcodeType.EAN_13), false)
                        .text())
                .isEqualTo("4006381333931");
    }

    @Test
    void code39ContentWithPlusAndPercentRoundTripsExactlyByDefault() {
        // '+' and '%' are plain Code 39 characters; they must not be taken for the escapes of Extended Code 39
        for (String content : List.of("A+B", "PRICE $5.00 / 10%", "+A", "%U", "$A /B")) {
            BarcodeService.EncodedImage image = SERVICE.encode(new BarcodeService.EncodeRequest(
                    BarcodeType.CODE_39, content, ImageFormat.PNG, 1600, 200, null, null, false));

            BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(BarcodeType.CODE_39), false);

            assertThat(decoded.found()).isTrue();
            assertThat(decoded.type()).isEqualTo(BarcodeType.CODE_39);
            assertThat(decoded.text()).as(content).isEqualTo(content);
        }
    }

    @Test
    void lowerCaseCode39ContentIsRefusedOnEncoding() {
        assertThatThrownBy(() -> SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.CODE_39, "Parcel-4711")))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessageContaining("position 1 that CODE_39 cannot encode: only 0-9, A-Z (upper case)")
                .hasMessageContaining("use CODE_128");
    }

    @Test
    void anExtendedCode39SymbolIsReadAsItIsByDefaultAndAsExtendedOnRequest() {
        // a symbol written in Extended Code 39 by ZXing's own writer (which the connector's encoder no longer offers):
        // 'a' is the pair '+A' in the symbol
        BarcodeService.EncodedImage image = extendedSymbol("Parcel-4711 de");

        BarcodeService.Decoded plain = SERVICE.decode(image.bytes(), List.of(BarcodeType.CODE_39), false);
        assertThat(plain.text()).isEqualTo("P+A+R+C+E+L-4711 +D+E");

        BarcodeService.Decoded extended = SERVICE.decode(image.bytes(), List.of(BarcodeType.CODE_39), false, true);
        assertThat(extended.found()).isTrue();
        assertThat(extended.text()).isEqualTo("Parcel-4711 de");
    }

    @Test
    void theExtendedReadingKeepsTheSymbolWhenItIsNoValidExtendedCode39() {
        // '+1' is no pair of Extended Code 39
        BarcodeService.EncodedImage image = SERVICE.encode(new BarcodeService.EncodeRequest(
                BarcodeType.CODE_39, "A+1", ImageFormat.PNG, 1600, 200, null, null, false));
        assertThat(SERVICE.decode(image.bytes(), List.of(BarcodeType.CODE_39), false, true)
                        .text())
                .isEqualTo("A+1");

        // '+B' is one: the opt-in documents that it reads it as a lower-case b
        BarcodeService.EncodedImage pair = SERVICE.encode(new BarcodeService.EncodeRequest(
                BarcodeType.CODE_39, "A+B", ImageFormat.PNG, 1600, 200, null, null, false));
        assertThat(SERVICE.decode(pair.bytes(), List.of(BarcodeType.CODE_39), false, true)
                        .text())
                .isEqualTo("Ab");
    }

    /** A Code 39 symbol with the lower-case letters in extended mode, as ZXing's writer produces it. */
    private static BarcodeService.EncodedImage extendedSymbol(String content) {
        try {
            com.google.zxing.common.BitMatrix modules = new com.google.zxing.MultiFormatWriter()
                    .encode(content, BarcodeFormat.CODE_39, 0, 0, java.util.Map.of());
            java.awt.image.BufferedImage image =
                    new java.awt.image.BufferedImage(1600, 200, java.awt.image.BufferedImage.TYPE_BYTE_BINARY);
            java.awt.Graphics2D g = image.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, 1600, 200);
            g.setColor(java.awt.Color.BLACK);
            int scale = 1500 / modules.getWidth();
            int x0 = (1600 - modules.getWidth() * scale) / 2;
            for (int x = 0; x < modules.getWidth(); x++) {
                if (modules.get(x, 0)) {
                    g.fillRect(x0 + x * scale, 20, scale, 160);
                }
            }
            g.dispose();
            return new BarcodeService.EncodedImage(TestImages.write(image, "png"), ImageFormat.PNG, 1600, 200);
        } catch (com.google.zxing.WriterException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void anEan13WithALeadingZeroIsReportedAsEan13WhenOnlyEan13IsAskedFor() {
        BarcodeService.EncodedImage image =
                SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.EAN_13, "012345678901"));

        BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(BarcodeType.EAN_13), false);

        assertThat(decoded.found()).isTrue();
        assertThat(decoded.type()).isEqualTo(BarcodeType.EAN_13);
        assertThat(decoded.text()).isEqualTo("0123456789012");
    }

    @Test
    void aUpcAResultIsRestoredToEan13OnlyWhenUpcAWasNotAskedFor() {
        Result upcA = new Result("123456789012", null, new ResultPoint[0], BarcodeFormat.UPC_A);

        BarcodeService.Decoded asEan = BarcodeService.decoded(upcA, Set.of(BarcodeType.EAN_13));
        assertThat(asEan.type()).isEqualTo(BarcodeType.EAN_13);
        assertThat(asEan.text()).isEqualTo("0123456789012");
        BarcodeService.Decoded both = BarcodeService.decoded(upcA, EnumSet.allOf(BarcodeType.class));
        assertThat(both.type()).isEqualTo(BarcodeType.UPC_A);
        assertThat(both.text()).isEqualTo("123456789012");
    }

    @Test
    void aResultWithoutMetadataIsNotGs1() {
        Result plain = new Result("4711", null, new ResultPoint[0], BarcodeFormat.CODE_128);

        BarcodeService.Decoded decoded = BarcodeService.decoded(plain, Set.of(BarcodeType.CODE_128));

        assertThat(decoded)
                .isEqualTo(new BarcodeService.Decoded(true, "4711", BarcodeType.CODE_128, false, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"QR_CODE", "DATA_MATRIX", "PDF_417", "AZTEC"})
    void twoDimensionalFormatsCarryTextBeyondLatin1(String format) {
        String content = "Grüße aus Köln – Paket № 4711 📦 東京";
        BarcodeType type = BarcodeType.valueOf(format);

        BarcodeService.EncodedImage image = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, 800, 800, null, null, false));

        assertThat(SERVICE.decode(image.bytes(), List.of(type), false).text()).isEqualTo(content);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QR_CODE", "DATA_MATRIX", "PDF_417", "AZTEC"})
    void latin1TextRoundTripsWithoutAnEci(String format) {
        String content = "Straße 12, Müller & Söhne";
        BarcodeType type = BarcodeType.valueOf(format);

        BarcodeService.EncodedImage image = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, 800, 800, null, null, false));

        assertThat(SERVICE.decode(image.bytes(), List.of(type), false).text()).isEqualTo(content);
    }

    @ParameterizedTest
    @ValueSource(strings = {"L", "M", "Q", "H", "h"})
    void everyQrErrorCorrectionLevelRoundTrips(String level) {
        BarcodeService.EncodedImage image = SERVICE.encode(new BarcodeService.EncodeRequest(
                BarcodeType.QR_CODE, "LEVEL-" + level, ImageFormat.PNG, 400, 400, null, level, false));

        assertThat(SERVICE.decode(image.bytes(), List.of(BarcodeType.QR_CODE), false)
                        .text())
                .isEqualTo("LEVEL-" + level);
    }

    @Test
    void aHigherQrErrorCorrectionNeedsMoreModules() {
        String content = "https://example.org/track/4711";
        assertThat(modules(BarcodeType.QR_CODE, content, "H"))
                .isGreaterThan(modules(BarcodeType.QR_CODE, content, "L"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "4", "8"})
    void pdf417ErrorCorrectionLevelsRoundTrip(String level) {
        BarcodeService.EncodedImage image = SERVICE.encode(new BarcodeService.EncodeRequest(
                BarcodeType.PDF_417, "PDF417 level " + level, ImageFormat.PNG, 800, 400, null, level, false));

        assertThat(SERVICE.decode(image.bytes(), List.of(BarcodeType.PDF_417), false)
                        .text())
                .isEqualTo("PDF417 level " + level);
    }

    @ParameterizedTest
    @ValueSource(strings = {"5", "50", "95"})
    void aztecErrorCorrectionPercentagesRoundTrip(String percent) {
        BarcodeService.EncodedImage image = SERVICE.encode(new BarcodeService.EncodeRequest(
                BarcodeType.AZTEC, "AZTEC " + percent, ImageFormat.PNG, 400, 400, null, percent, false));

        assertThat(SERVICE.decode(image.bytes(), List.of(BarcodeType.AZTEC), false)
                        .text())
                .isEqualTo("AZTEC " + percent);
    }

    @Test
    void errorCorrectionOutsideTheRangeOfTheFormatIsRefused() {
        assertThatThrownBy(() -> SERVICE.encode(errorCorrection(BarcodeType.QR_CODE, "X")))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage("'errorCorrection' of a QR_CODE must be L, M, Q or H, was 'X'");
        assertThatThrownBy(() -> SERVICE.encode(errorCorrection(BarcodeType.PDF_417, "9")))
                .hasMessage("'errorCorrection' of PDF_417 must be a number from 0 to 8, was '9'");
        assertThatThrownBy(() -> SERVICE.encode(errorCorrection(BarcodeType.PDF_417, "-1")))
                .hasMessage("'errorCorrection' of PDF_417 must be a number from 0 to 8, was '-1'");
        assertThatThrownBy(() -> SERVICE.encode(errorCorrection(BarcodeType.AZTEC, "4")))
                .hasMessage("'errorCorrection' of AZTEC must be a number from 5 to 95, was '4'");
        assertThatThrownBy(() -> SERVICE.encode(errorCorrection(BarcodeType.AZTEC, "high")))
                .hasMessage("'errorCorrection' of AZTEC must be a number from 5 to 95, was 'high'");
        for (BarcodeType type :
                EnumSet.complementOf(EnumSet.of(BarcodeType.QR_CODE, BarcodeType.PDF_417, BarcodeType.AZTEC))) {
            assertThatThrownBy(() -> SERVICE.encode(errorCorrection(type, "1")))
                    .as(type.name())
                    .hasMessage(
                            "'errorCorrection' is not an option of " + type + "; QR_CODE, PDF_417 and AZTEC have it");
        }
    }

    private static BarcodeService.EncodeRequest errorCorrection(BarcodeType type, String value) {
        String content = type == BarcodeType.EAN_13
                ? "4006381333931"
                : type == BarcodeType.EAN_8 ? "96385074" : type == BarcodeType.UPC_A ? "036000291452" : "ABC";
        return new BarcodeService.EncodeRequest(type, content, null, null, null, null, value, false);
    }

    @Test
    void theMarginIsTheQuietZoneInModules() {
        // a QR code's top left module is dark (finder pattern): with no margin it is the image's corner
        BufferedImage none = TestImages.read(SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.QR_CODE, "4711", ImageFormat.PNG, 21, 21, 0, "L", false))
                .bytes());
        assertThat(none.getRGB(0, 0) & 0xFFFFFF).isZero();
        // version 1 at level L is 21 modules: with 4 modules on each side it needs 29 pixels, and 29 fit exactly
        BufferedImage four = TestImages.read(SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.QR_CODE, "4711", ImageFormat.PNG, 29, 29, 4, "L", false))
                .bytes());
        assertThat(four.getRGB(3, 3) & 0xFFFFFF).isEqualTo(0xFFFFFF);
        assertThat(four.getRGB(4, 4) & 0xFFFFFF).isZero();
        assertThatThrownBy(() -> SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.QR_CODE, "4711", ImageFormat.PNG, 28, 28, 4, "L", false)))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage("The image is too small for this QR_CODE: with a margin of 4 modules it needs at least"
                        + " 29 × 29 pixels; raise 'width' and 'height', or lower 'margin'");
    }

    @Test
    void aMarginOutsideZeroToOneHundredIsRefused() {
        for (int margin : new int[] {-1, 101}) {
            assertThatThrownBy(() -> SERVICE.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "4711", null, null, null, margin, null, false)))
                    .hasMessage("'margin' must be between 0 and 100 modules, was " + margin);
        }
        SERVICE.encode(
                new BarcodeService.EncodeRequest(BarcodeType.QR_CODE, "4711", null, 4000, 4000, 100, null, false));
    }

    @Test
    void theBarsOfALinearBarcodeTakeTheFullHeight() {
        BufferedImage png = TestImages.read(SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.CODE_128, "4711", ImageFormat.PNG, 400, 80, null, null, false))
                .bytes());
        int column = firstDarkColumn(png, 40);
        assertThat(png.getRGB(column, 0) & 0xFFFFFF).isZero();
        assertThat(png.getRGB(column, 79) & 0xFFFFFF).isZero();
        // the quiet zone of 10 modules stays white on the left
        assertThat(column).isGreaterThanOrEqualTo(10);
    }

    @Test
    void decodingLooksForTheRequestedFormatsOnly() {
        byte[] qr = SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "4711"))
                .bytes();

        BarcodeService.Decoded wrongFormat = SERVICE.decode(qr, Set.of(BarcodeType.CODE_128, BarcodeType.EAN_13), true);

        assertThat(wrongFormat).isEqualTo(new BarcodeService.Decoded(false, null, null, false, null, null));
        assertThat(SERVICE.decode(qr, Set.of(BarcodeType.QR_CODE), false).text())
                .isEqualTo("4711");
    }

    @Test
    void anImageWithoutBarcodeIsNotFoundRatherThanAnError() {
        BarcodeService.Decoded decoded = SERVICE.decode(TestImages.blank(400, 300, "png"), null, true);

        assertThat(decoded.found()).isFalse();
        assertThat(decoded.text()).isNull();
        assertThat(decoded.type()).isNull();
    }

    @Test
    void aBarcodeOnAScannedJpegPageIsFoundWithTryHarder() {
        byte[] label = SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.CODE_128, "SHIPMENT-4711", ImageFormat.PNG, 360, 90, null, null, false))
                .bytes();
        byte[] page = TestImages.scannedPage(label, 120, 600);

        BarcodeService.Decoded decoded = SERVICE.decode(page, List.of(BarcodeType.CODE_128), true);

        assertThat(decoded.found()).isTrue();
        assertThat(decoded.text()).isEqualTo("SHIPMENT-4711");
    }

    @Test
    void aTransparentBackgroundCountsAsWhitePaper() {
        byte[] qr = SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "4711"))
                .bytes();

        assertThat(SERVICE.decode(TestImages.transparent(qr), List.of(BarcodeType.QR_CODE), false)
                        .text())
                .isEqualTo("4711");
    }

    @ParameterizedTest
    @ValueSource(strings = {"gif", "bmp", "tiff"})
    void otherRasterFormatsAreDecoded(String format) {
        byte[] png = SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.DATA_MATRIX, "4711"))
                .bytes();

        byte[] other = TestImages.write(TestImages.read(png), format);

        assertThat(SERVICE.decode(other, List.of(BarcodeType.DATA_MATRIX), false)
                        .text())
                .isEqualTo("4711");
    }

    @Test
    void theConfiguredDefaultsApplyWhenTheCallNamesNone() {
        BarcodeService service = new BarcodeService(
                new BarcodeService.Settings(ImageFormat.SVG, 200, 120, 4096, 4096, 1024, 1024, 5000, 1));
        try {
            BarcodeService.EncodedImage image =
                    service.encode(BarcodeService.EncodeRequest.of(BarcodeType.CODE_128, "4711"));
            assertThat(image.format()).isEqualTo(ImageFormat.SVG);
            assertThat(image.width()).isEqualTo(200);
            assertThat(image.height()).isEqualTo(120);
        } finally {
            service.close();
        }
    }

    private static int modules(BarcodeType type, String content, String level) {
        // the smallest square image a QR code fits in with no margin is its module count
        for (int size = 21; size < 200; size++) {
            try {
                SERVICE.encode(
                        new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, size, size, 0, level, false));
                return size;
            } catch (BarcodeConnectorException e) {
                assertThat(e).hasMessageContaining("too small");
            }
        }
        throw new AssertionError("no size found");
    }

    private static int firstDarkColumn(BufferedImage image, int y) {
        for (int x = 0; x < image.getWidth(); x++) {
            if ((image.getRGB(x, y) & 0xFFFFFF) == 0) {
                return x;
            }
        }
        throw new AssertionError("no dark pixel in row " + y);
    }
}
