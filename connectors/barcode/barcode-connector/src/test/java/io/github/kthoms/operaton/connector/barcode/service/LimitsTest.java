/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.TestImages;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The size limits at their boundaries: the encoded image, the content, the image bytes and its declared pixels. */
class LimitsTest {

    private static BarcodeService service(int maxWidth, int maxHeight, long maxBytes, long maxPixels) {
        return new BarcodeService(new BarcodeService.Settings(
                ImageFormat.PNG, 1, 1, maxWidth, maxHeight, maxBytes, maxPixels, 10_000, 2));
    }

    @Test
    void theImageMayBeExactlyAsLargeAsTheLimitButNotLarger() {
        try (BarcodeService service = service(500, 400, 10_000_000, 10_000_000)) {
            BarcodeService.EncodedImage image = service.encode(new BarcodeService.EncodeRequest(
                    BarcodeType.QR_CODE, "4711", ImageFormat.PNG, 500, 400, null, null, false));
            assertThat(TestImages.read(image.bytes()).getWidth()).isEqualTo(500);

            assertThatThrownBy(() -> service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "4711", null, 501, 400, null, null, false)))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("'width' must be between 1 and 500 pixels (max-image-width), was 501");
            assertThatThrownBy(() -> service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "4711", null, 400, 401, null, null, false)))
                    .hasMessage("'height' must be between 1 and 400 pixels (max-image-height), was 401");
            assertThatThrownBy(() -> service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "4711", null, 0, 400, null, null, false)))
                    .hasMessage("'width' must be between 1 and 500 pixels (max-image-width), was 0");
            assertThatThrownBy(() -> service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.QR_CODE, "4711", null, 400, -1, null, null, false)))
                    .hasMessage("'height' must be between 1 and 400 pixels (max-image-height), was -1");
        }
    }

    @Test
    void contentThatNeedsMoreModulesThanTheImageHasPixelsIsRefused() {
        try (BarcodeService service = service(4096, 4096, 10_000_000, 10_000_000)) {
            assertThatThrownBy(() -> service.encode(new BarcodeService.EncodeRequest(
                            BarcodeType.CODE_128, "A".repeat(200), null, 300, 100, null, null, false)))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessageStartingWith("The image is too small for this CODE_128: with a margin of 10 modules it"
                            + " needs at least ");
        }
    }

    @Test
    void theContentMayHaveTenThousandCharactersButNotMore() {
        try (BarcodeService service = service(4096, 4096, 10_000_000, 10_000_000)) {
            // 10 000 characters pass the limit and reach the format, where they are too many for a QR code
            assertThatThrownBy(() ->
                            service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1".repeat(10_000))))
                    .hasMessage("'content' cannot be encoded as QR_CODE: it is too long for the symbol, or it has"
                            + " characters the format does not allow");
            assertThatThrownBy(() ->
                            service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1".repeat(10_001))))
                    .hasMessage("'content' has 10001 characters, more than the limit of 10000");
        }
    }

    @Test
    void anImageMayHaveExactlyTheByteLimitButNotOneByteMore() {
        byte[] png = TestImages.blank(50, 50, "png");
        try (BarcodeService exact = service(4096, 4096, png.length, 10_000_000)) {
            assertThat(exact.decode(png, null, false).found()).isFalse();
        }
        try (BarcodeService below = service(4096, 4096, png.length - 1, 10_000_000)) {
            assertThatThrownBy(() -> below.decode(png, null, false))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("'image' has %d bytes, more than the limit of %d (max-image-size)"
                            .formatted(png.length, png.length - 1));
        }
    }

    @ParameterizedTest
    @CsvSource({"100,100,true", "100,101,false", "1,10000,true", "10001,1,false"})
    void theDeclaredPixelsAreCheckedAgainstTheLimitBeforeDecoding(int width, int height, boolean accepted) {
        byte[] png = TestImages.blank(width, height, "png");
        try (BarcodeService service = service(4096, 4096, 10_000_000, 10_000)) {
            if (accepted) {
                assertThat(service.decode(png, null, false).found()).isFalse();
            } else {
                assertThatThrownBy(() -> service.decode(png, null, false))
                        .isInstanceOf(BarcodeConnectorException.class)
                        .hasMessage("'image' has %d × %d = %d pixels, more than the limit of 10000 (max-image-pixels)"
                                .formatted(width, height, (long) width * height));
            }
        }
    }

    @Test
    void aSmallFileDeclaringAHugeImageIsRefusedWithoutDecodingItsPixels() {
        // a 1-bit white PNG of 20000 × 20000 compresses to a few kilobytes but would decode to 400 million pixels
        byte[] bomb = TestImages.blank(20_000, 20_000, "png");
        assertThat(bomb.length).isLessThan(200_000);
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            assertThatThrownBy(() -> service.decode(bomb, null, true))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("'image' has 20000 × 20000 = 400000000 pixels, more than the limit of 16777216"
                            + " (max-image-pixels)");
        }
    }

    @Test
    void bytesThatAreNoImageAndAMalformedImageFailLoudly() {
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            assertThatThrownBy(() ->
                            service.decode("%PDF-1.7 not an image".getBytes(StandardCharsets.US_ASCII), null, true))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("'image' is not an image in a supported format (PNG, JPEG, GIF, BMP, TIFF, WBMP)");
            byte[] png = TestImages.blank(100, 100, "png");
            byte[] truncated = java.util.Arrays.copyOf(png, 40);
            assertThatThrownBy(() -> service.decode(truncated, null, true))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessageStartingWith("'image' ")
                    .satisfies(
                            e -> assertThat(e.getCause()).isInstanceOf(BarcodeConnectorException.LibraryFailure.class));
            assertThatThrownBy(() -> service.decode(new byte[0], null, true)).hasMessage("'image' is empty");
        }
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "EAN_13|40063813339|'content' of EAN_13 must be 12 digits, or 13 digits with the check digit",
                "EAN_13|40063813339312|'content' of EAN_13 must be 12 digits, or 13 digits with the check digit",
                "EAN_13|400638133393X|'content' of EAN_13 must be 12 digits, or 13 digits with the check digit",
                "EAN_13|4006381333932|'content' of EAN_13 has a wrong check digit: the last digit must be 1",
                "EAN_8|96385075|'content' of EAN_8 has a wrong check digit: the last digit must be 4",
                "UPC_A|036000291453|'content' of UPC_A has a wrong check digit: the last digit must be 2",
                "UPC_A|0360002914|'content' of UPC_A must be 11 digits, or 12 digits with the check digit",
                "CODE_128|Größe|'content' has a character at position 2 that CODE_128 cannot encode: only ASCII characters",
                "CODE_39|Ä1|'content' has a character at position 0 that CODE_39 cannot encode: only 0-9, A-Z (upper case), space and - . $ / + %; use CODE_128 for other characters",
                "CODE_39|PARCEL-4711 de|'content' has a character at position 12 that CODE_39 cannot encode: only 0-9, A-Z (upper case), space and - . $ / + %; use CODE_128 for other characters"
            })
    void contentAFormatCannotEncodeIsRefusedWithoutQuotingIt(String format, String content, String message) {
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            assertThatThrownBy(
                            () -> service.encode(BarcodeService.EncodeRequest.of(BarcodeType.valueOf(format), content)))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage(message);
        }
    }

    @Test
    void missingContentIsRefused() {
        try (BarcodeService service = new BarcodeService(BarcodeService.Settings.defaults())) {
            assertThatThrownBy(() -> service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, null)))
                    .hasMessage("'content' is required and must not be empty");
            assertThatThrownBy(() -> service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "")))
                    .hasMessage("'content' is required and must not be empty");
        }
    }

    @Test
    void everySettingOutsideItsBoundsIsRefusedWithItsName() {
        Object[][] invalid = {
            {new Object[] {null, 1, 1, 1, 1, 1L, 1L, 1L, 1}, "defaultImageFormat must be set (PNG or SVG)"},
            {
                new Object[] {ImageFormat.PNG, 300, 300, 0, 4096, 1L, 1L, 1L, 1},
                "maxImageWidth must be between 1 and 10000, got 0"
            },
            {
                new Object[] {ImageFormat.PNG, 300, 300, 4096, 10_001, 1L, 1L, 1L, 1},
                "maxImageHeight must be between 1 and 10000, got 10001"
            },
            {
                new Object[] {ImageFormat.PNG, 4097, 300, 4096, 4096, 1L, 1L, 1L, 1},
                "defaultWidth must be between 1 and 4096, got 4097"
            },
            {
                new Object[] {ImageFormat.PNG, 300, 0, 4096, 4096, 1L, 1L, 1L, 1},
                "defaultHeight must be between 1 and 4096, got 0"
            },
            {
                new Object[] {ImageFormat.PNG, 300, 300, 4096, 4096, 0L, 1L, 1L, 1},
                "maxImageBytes must be between 1 and 2147483638, got 0"
            },
            {
                new Object[] {ImageFormat.PNG, 300, 300, 4096, 4096, 1L, 100_000_001L, 1L, 1},
                "maxImagePixels must be between 1 and 100000000, got 100000001"
            },
            {
                new Object[] {ImageFormat.PNG, 300, 300, 4096, 4096, 1L, 1L, 0L, 1},
                "operationTimeoutMillis must be between 1 and 9223372036854775807, got 0"
            },
            {
                new Object[] {ImageFormat.PNG, 300, 300, 4096, 4096, 1L, 1L, 1L, 0},
                "maxConcurrentOperations must be between 1 and 1000, got 0"
            }
        };
        for (Object[] row : invalid) {
            Object[] v = (Object[]) row[0];
            assertThatThrownBy(() -> new BarcodeService.Settings(
                            (ImageFormat) v[0],
                            (int) v[1],
                            (int) v[2],
                            (int) v[3],
                            (int) v[4],
                            (long) v[5],
                            (long) v[6],
                            (long) v[7],
                            (int) v[8]))
                    .as((String) row[1])
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage((String) row[1]);
        }
        new BarcodeService.Settings(
                ImageFormat.SVG,
                10_000,
                10_000,
                10_000,
                10_000,
                Integer.MAX_VALUE - 9L,
                100_000_000L,
                Long.MAX_VALUE,
                1);
        assertThat(List.of(BarcodeService.Settings.defaults().maxImagePixels())).containsExactly(16_777_216L);
    }

    private static BarcodeService.Settings slots(int maxConcurrentOperations) {
        return new BarcodeService.Settings(
                ImageFormat.PNG, 300, 300, 4096, 4096, 1024, 1024, 10_000, maxConcurrentOperations);
    }

    @Test
    void oneThousandConcurrentOperationsAreAcceptedAndCloseCompletes() {
        BarcodeService service = new BarcodeService(slots(1000));
        assertThat(service.availableSlots()).isEqualTo(1000);
        assertThat(service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1"))
                        .bytes())
                .isNotEmpty();
        // close() releases its wake-up permits on top of the 1000: they must fit into the semaphore's int
        service.close();
        service.close();
        assertThatThrownBy(() -> service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1")))
                .hasMessage("The barcode service is closed");
        BarcodeService one = new BarcodeService(slots(1));
        one.close();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1001, Integer.MAX_VALUE, 0, -1})
    void moreThanOneThousandConcurrentOperationsAreRefused(int value) {
        assertThatThrownBy(() -> slots(value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentOperations must be between 1 and 1000, got " + value);
    }
}
