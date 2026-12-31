/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** GS1 element strings: parsing both forms, the separators, and GS1-128, GS1 DataMatrix and GS1 QR Code round trips. */
class Gs1Test {

    static final BarcodeService SERVICE = new BarcodeService(BarcodeService.Settings.defaults());

    /** An SSCC, a GTIN, a best-before date, a batch (variable) and a count (variable). */
    static final String HUMAN = "(00)340123451234567895(01)09501101530003(15)270101(10)AB-123(37)24";

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    @Test
    void theHumanReadableFormIsParsedIntoElements() {
        List<Gs1.Element> elements = Gs1.parse(HUMAN);

        assertThat(Gs1.toMap(elements))
                .containsExactly(
                        entry("00", "340123451234567895"),
                        entry("01", "09501101530003"),
                        entry("15", "270101"),
                        entry("10", "AB-123"),
                        entry("37", "24"));
        assertThat(Gs1.humanReadable(elements)).isEqualTo(HUMAN);
    }

    @Test
    void aSeparatorFollowsOnlyAVariableLengthElementThatIsNotTheLast() {
        String encoded = Gs1.encode(Gs1.parse(HUMAN), Gs1.GS);

        assertThat(encoded)
                .isEqualTo("00340123451234567895" + "0109501101530003" + "15270101" + "10AB-123\u001D" + "3724");
        assertThat(Gs1.toMap(Gs1.parse(encoded))).isEqualTo(Gs1.toMap(Gs1.parse(HUMAN)));
    }

    @Test
    void threeAndFourDigitIdentifiersAreSplitByTheirFirstTwoDigits() {
        // (3103) net weight in kg with 3 decimals has predefined length; (400) the order number and (8020) are variable
        String encoded = "3103001250" + "400PO-77\u001D" + "8020INV-1";

        assertThat(Gs1.humanReadable(Gs1.parse(encoded))).isEqualTo("(3103)001250(400)PO-77(8020)INV-1");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "(01)0950110153000|The data of the application identifier (01) must have 14 characters, it has 13",
                "(01)095011015300031|The data of the application identifier (01) must have 14 characters, it has 15",
                "(1)123|The GS1 application identifier at position 1 must have 2 to 4 digits",
                "(0A)123|The GS1 application identifier at position 1 must have 2 to 4 digits",
                "(010)09501101530003|The GS1 application identifier (010) must have 2 digits: the AIs starting with 01 have 2",
                "(40)PO-1|The GS1 application identifier (40) must have 3 digits: the AIs starting with 40 have 3",
                "(05)123|The GS1 application identifier (05) is not assigned: the GS1 General Specifications assign no AI starting with 05",
                "1012\u001D05123|The GS1 element string has an application identifier starting with 05 at position 5, which the GS1 General Specifications do not assign",
                "(10)|The GS1 application identifier (10) has no data",
                "(10)AB 1|The data of the GS1 application identifier (10) has a character at position 2 that GS1 does not allow (only printable ASCII without space)",
                "(10)A(21)B(10)C|The GS1 element string has the application identifier (10) more than once",
                "(10|The application identifier at position 0 of the GS1 element string has no ')'",
                "0109501101530003X|The GS1 element string ends with an incomplete application identifier at position 16",
                "01095011015300|The data of the application identifier (01) must have 14 characters, it has 12",
                "AB12|The GS1 element string has no application identifier at position 0: an AI is 2 to 4 digits"
            })
    void invalidElementStringsAreRefusedWithTheReason(String text, String message) {
        assertThatThrownBy(() -> Gs1.parse(text))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage(message);
    }

    @Test
    void aMessageNeverQuotesTheUnvalidatedText() {
        String crafted = "SECRET-PAYLOAD";

        assertThatThrownBy(() -> Gs1.parse("(" + crafted + ")123"))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage("The GS1 application identifier at position 1 must have 2 to 4 digits")
                .message()
                .doesNotContain(crafted);
        assertThatThrownBy(() -> Gs1.parse("01095011015300" + "03" + "10" + "1234\u001D" + crafted))
                .isInstanceOf(BarcodeConnectorException.class)
                .message()
                .doesNotContain(crafted);
    }

    @Test
    void anEmptyStringAndATrailingSeparatorAreRefused() {
        assertThatThrownBy(() -> Gs1.parse("")).hasMessage("The GS1 element string is empty");
        assertThatThrownBy(() -> Gs1.parse("10AB\u001D")).hasMessage("The GS1 element string ends with a separator");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CODE_128", "DATA_MATRIX", "QR_CODE"})
    void gs1BarcodesDecodeToTheirElements(String format) {
        BarcodeType type = BarcodeType.valueOf(format);
        BarcodeService.EncodedImage image = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, HUMAN, ImageFormat.PNG, 900, 400, null, null, true));

        BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(type), false);

        assertThat(decoded.found()).isTrue();
        assertThat(decoded.type()).isEqualTo(type);
        assertThat(decoded.gs1()).isTrue();
        assertThat(decoded.gs1Text()).isEqualTo(HUMAN);
        assertThat(decoded.text()).isEqualTo(Gs1.encode(Gs1.parse(HUMAN), Gs1.GS));
        assertThat(decoded.gs1Elements())
                .containsExactly(
                        entry("00", "340123451234567895"),
                        entry("01", "09501101530003"),
                        entry("15", "270101"),
                        entry("10", "AB-123"),
                        entry("37", "24"));
    }

    /**
     * A QR Code reader turns a single '%' of alphanumeric-mode data into the GS separator once FNC1 is in effect, so the
     * writer has to double it there (ISO 18004). Byte mode (lower case, a GS between elements) and numeric mode never
     * touch it.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "QR_CODE|(10)AB%2112|10|AB%2112",
                "QR_CODE|(10)LOT%1|10|LOT%1",
                "QR_CODE|(10)A%%B|10|A%%B",
                "QR_CODE|(10)%|10|%",
                "QR_CODE|(10)ab%1|10|ab%1",
                "QR_CODE|(10)A%B(21)X|10|A%B",
                "DATA_MATRIX|(10)AB%2112|10|AB%2112",
                "DATA_MATRIX|(10)LOT%1|10|LOT%1",
                "CODE_128|(10)LOT%1|10|LOT%1"
            })
    void aPercentSignInGs1DataSurvivesTheRoundTrip(String format, String content, String ai, String data) {
        BarcodeType type = BarcodeType.valueOf(format);
        BarcodeService.EncodedImage image = SERVICE.encode(
                new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, 600, 600, null, null, true));

        BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(type), false);

        assertThat(decoded.gs1Error()).isNull();
        assertThat(decoded.gs1()).isTrue();
        assertThat(decoded.gs1Elements()).containsEntry(ai, data);
        assertThat(decoded.gs1Text()).isEqualTo(content);
    }

    @Test
    void theEncodedFormWithSeparatorsIsAcceptedAsContentToo() {
        BarcodeService.EncodedImage image = SERVICE.encode(new BarcodeService.EncodeRequest(
                BarcodeType.CODE_128, "10A(1)\u001D21X", ImageFormat.PNG, 600, 100, null, null, true));

        BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(BarcodeType.CODE_128), false);

        assertThat(decoded.gs1Elements()).containsExactly(entry("10", "A(1)"), entry("21", "X"));
    }

    @Test
    void aPlainBarcodeIsNotGs1EvenWhenItsTextLooksLikeElementStrings() {
        BarcodeService.EncodedImage image =
                SERVICE.encode(BarcodeService.EncodeRequest.of(BarcodeType.CODE_128, "0109501101530003"));

        BarcodeService.Decoded decoded = SERVICE.decode(image.bytes(), List.of(BarcodeType.CODE_128), false);

        assertThat(decoded.gs1()).isFalse();
        assertThat(decoded.text()).isEqualTo("0109501101530003");
        assertThat(decoded.gs1Elements()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"EAN_13", "PDF_417", "AZTEC", "CODE_39"})
    void gs1IsRefusedForFormatsWithoutIt(String format) {
        assertThatThrownBy(() -> SERVICE.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.valueOf(format), "(01)09501101530003", null, null, null, null, null, true)))
                .isInstanceOf(BarcodeConnectorException.class)
                .hasMessage("'gs1' is not an option of " + format
                        + "; CODE_128, DATA_MATRIX and QR_CODE carry GS1 element strings");
    }

    @Test
    void decodedTextIsNeverTakenForTheHumanReadableForm() {
        // a GS1 QR Code (FNC1 in first position) whose content is not element strings but starts with '('
        String secret = "(secret-4711)payload";
        byte[] image = io.github.kthoms.operaton.connector.barcode.TestImages.qrWithFnc1(secret);

        BarcodeService.Decoded decoded = SERVICE.decode(image, List.of(BarcodeType.QR_CODE), false);

        assertThat(decoded.found()).isTrue();
        assertThat(decoded.gs1()).isFalse();
        assertThat(decoded.gs1Error()).isEqualTo("GS1_INVALID");
        assertThat(decoded.gs1Text()).isNull();
        assertThat(decoded.gs1Elements()).isNull();
        assertThat(decoded.text()).isEqualTo(secret);
        assertThat(decoded.gs1Error()).doesNotContain("secret");
    }

    @Test
    void parseDecodedRefusesTheHumanReadableFormWithoutQuotingIt() {
        assertThatThrownBy(() -> Gs1.parseDecoded("(secret-4711)payload"))
                .isInstanceOf(BarcodeConnectorException.class)
                .message()
                .doesNotContain("secret")
                .doesNotContain("payload");
        // the same text is the human-readable form for the encoding side
        assertThatThrownBy(() -> Gs1.parse("(secret-4711)payload"))
                .isInstanceOf(BarcodeConnectorException.class)
                .message()
                .doesNotContain("secret");
    }

    @Test
    void aGs1BarcodeThatCannotBeParsedIsFoundWithAnErrorCodeAndNoFailure() {
        // an AI that GS1 does not assign: 'found' and the text are the symbol's, gs1 is false
        byte[] image = io.github.kthoms.operaton.connector.barcode.TestImages.qrWithFnc1("1912345");

        BarcodeService.Decoded decoded = SERVICE.decode(image, List.of(BarcodeType.QR_CODE), false);

        assertThat(decoded)
                .isEqualTo(new BarcodeService.Decoded(
                        true, "1912345", BarcodeType.QR_CODE, false, null, null, "GS1_INVALID"));
    }
}
