/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Reading CII and UBL, and the rules of EN 16931 and XRechnung that the validator implements. */
class ReadValidateTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    private static byte[] bytes(String xml) {
        return xml.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] ubl() {
        return Samples.fixture("xrechnung-ubl.xml");
    }

    private static String ublText() {
        return new String(ubl(), StandardCharsets.UTF_8);
    }

    private List<Finding> errors(byte[] doc) {
        return service.validate(doc).findings().stream()
                .filter(Finding::isError)
                .toList();
    }

    @Test
    void aUblInvoiceIsRead() {
        EInvoiceService.Parsed parsed = service.parse(ubl());

        assertThat(parsed.syntax()).isEqualTo(Syntax.UBL);
        assertThat(parsed.profile()).isEqualTo(Profile.XRECHNUNG);
        EInvoice invoice = parsed.invoice();
        assertThat(invoice.number()).isEqualTo("RE-2026-0043");
        assertThat(invoice.seller().vatId()).isEqualTo("DE123456789");
        assertThat(invoice.lines()).hasSize(1);
        assertThat(invoice.lines().get(0).unitPrice()).isEqualByComparingTo("125.00");
        assertThat(invoice.totals().grandTotal()).isEqualByComparingTo("1190.00");
    }

    @Test
    void theUblSampleIsValid() {
        EInvoiceService.Validation validation = service.validate(ubl());
        assertThat(validation.findings()).filteredOn(Finding::isError).isEmpty();
        assertThat(validation.valid()).isTrue();
    }

    @Test
    void aWrongSumIsReportedWithTheRuleAndNoValue() {
        String broken = ublText()
                .replace(
                        "<cbc:TaxInclusiveAmount currencyID=\"EUR\">1190.00",
                        "<cbc:TaxInclusiveAmount currencyID=\"EUR\">1191.00");
        List<Finding> errors = errors(bytes(broken));
        assertThat(errors).extracting(Finding::rule).contains("BR-CO-15");
        assertThat(errors).allSatisfy(f -> assertThat(f.message()).doesNotContain("1191"));
    }

    @Test
    void aMissingBuyerReferenceBreaksTheXRechnungRule() {
        String broken = ublText().replaceAll("(?s)<cbc:BuyerReference>.*?</cbc:BuyerReference>", "");
        assertThat(errors(bytes(broken))).extracting(Finding::rule).contains("BR-DE-15");
    }

    @Test
    void aMissingSellerContactBreaksTheXRechnungRule() {
        String broken = ublText().replaceAll("(?s)<cac:Contact>.*?</cac:Contact>", "");
        assertThat(errors(bytes(broken))).extracting(Finding::rule).contains("BR-DE-2");
    }

    @Test
    void aBadCurrencyAndCountryAreFindings() {
        String broken = ublText()
                .replace("<cbc:DocumentCurrencyCode>EUR", "<cbc:DocumentCurrencyCode>EURO")
                .replace(
                        "<cbc:IdentificationCode>DE</cbc:IdentificationCode></cac:Country>\n      </cac:PostalAddress>\n      <cac:PartyTaxScheme>",
                        "<cbc:IdentificationCode>XX</cbc:IdentificationCode></cac:Country>\n      </cac:PostalAddress>\n      <cac:PartyTaxScheme>");
        assertThat(errors(bytes(broken))).extracting(Finding::rule).contains("BR-CL-04", "BR-CL-14");
    }

    @Test
    void aNonInvoiceXmlIsOneSyntaxFindingNotAnException() {
        EInvoiceService.Validation validation = service.validate(bytes("<order><id>1</id></order>"));
        assertThat(validation.valid()).isFalse();
        assertThat(validation.findings()).singleElement().satisfies(f -> {
            assertThat(f.rule()).isEqualTo("SYNTAX-1");
            assertThat(f.isError()).isTrue();
        });
        assertThat(validation.syntax()).isNull();
    }

    @Test
    void parsingANonInvoiceFails() {
        assertThatThrownBy(() -> service.parse(bytes("<order><id>1</id></order>")))
                .isInstanceOf(EInvoiceDataException.class);
        assertThatThrownBy(() -> service.parse(bytes("plain text"))).isInstanceOf(EInvoiceDataException.class);
        assertThatThrownBy(() -> service.parse(new byte[0])).isInstanceOf(EInvoiceDataException.class);
    }

    @Test
    void aZeroRatedLineWithoutAnExemptionReasonIsReported() {
        String zero = ublText()
                .replace("<cbc:Percent>19</cbc:Percent>", "<cbc:Percent>0</cbc:Percent>")
                .replace("<cbc:ID>S</cbc:ID>", "<cbc:ID>E</cbc:ID>");
        assertThat(errors(bytes(zero))).extracting(Finding::rule).contains("BR-E-10");
    }

    @Test
    void aMissingNumberAndIssueDateAreReported() {
        String broken = ublText()
                .replaceAll("(?s)<cbc:ID>RE-2026-0043</cbc:ID>", "")
                .replaceAll("(?s)<cbc:IssueDate>.*?</cbc:IssueDate>", "");
        assertThat(errors(bytes(broken))).extracting(Finding::rule).contains("BR-02", "BR-03");
    }

    @Test
    void theTotalsMustMatchExactlyOneCentOffEitherWayIsABreak() {
        // BR-CO-16 has no tolerance: 1190.00 is valid, one cent more or less is not
        assertThat(errors(ubl())).isEmpty();
        for (String payable : new String[] {"1190.01", "1189.99"}) {
            String off = ublText()
                    .replace(
                            "<cbc:PayableAmount currencyID=\"EUR\">1190.00",
                            "<cbc:PayableAmount currencyID=\"EUR\">" + payable);
            assertThat(errors(bytes(off))).as(payable).extracting(Finding::rule).contains("BR-CO-16");
        }
    }

    @Test
    void anAmountWithAHugeExponentIsRefusedWithoutBlowingUp() {
        String hostile = ublText()
                .replace(
                        "<cbc:PriceAmount currencyID=\"EUR\">125.00",
                        "<cbc:PriceAmount currencyID=\"EUR\">1E999999999");
        assertThat(service.validate(bytes(hostile)).valid()).isFalse();
        assertThatThrownBy(() -> service.parse(bytes(hostile))).isInstanceOf(EInvoiceDataException.class);
    }
}
