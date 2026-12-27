/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Hostile documents: no entity is resolved, nothing unbounded is read, and messages never echo the document. */
class HostileXmlTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    private static String ubl() {
        return new String(Samples.fixture("xrechnung-ubl.xml"), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void aDoctypeIsRefusedAndTheExternalEntityIsNeverRead() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY secret SYSTEM \"file:///etc/passwd\">]>"
                + ubl().substring(ubl().indexOf("<ubl:Invoice")).replace("RE-2026-0043", "&secret;");
        assertThatThrownBy(() -> service.parse(bytes(xxe)))
                .isInstanceOf(EInvoiceDataException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("passwd", "root:"));
    }

    @Test
    void aBillionLaughsDocumentIsRefused() {
        String bomb =
                "<?xml version=\"1.0\"?><!DOCTYPE lolz [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;\">]><lolz>&b;&b;&b;</lolz>";
        assertThatThrownBy(() -> service.parse(bytes(bomb))).isInstanceOf(EInvoiceDataException.class);
    }

    @Test
    void deepNestingIsRefusedAtTheConfiguredDepth() {
        EInvoiceService small = new EInvoiceService(new Settings(1_000_000, 4, 1_000_000, 100));
        assertThatThrownBy(() -> small.parse(Samples.fixture("xrechnung-ubl.xml")))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("maxXmlDepth");
    }

    @Test
    void tooManyElementsAreRefusedAtTheConfiguredCount() {
        EInvoiceService small = new EInvoiceService(new Settings(1_000_000, 32, 10, 100));
        assertThatThrownBy(() -> small.parse(Samples.fixture("xrechnung-ubl.xml")))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("maxXmlElements");
    }

    @Test
    void aDocumentOverTheSizeLimitIsRefusedBeforeParsing() {
        EInvoiceService small = new EInvoiceService(new Settings(100, 32, 1_000_000, 100));
        assertThatThrownBy(() -> small.parse(Samples.fixture("xrechnung-ubl.xml")))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("maxDocumentBytes");
    }

    @Test
    void moreLinesThanTheLimitAreRefusedWhenReading() {
        StringBuilder lines = new StringBuilder();
        for (int i = 2; i <= 6; i++) {
            lines.append("<cac:InvoiceLine><cbc:ID>").append(i).append("</cbc:ID></cac:InvoiceLine>");
        }
        String many = ubl().replace("</ubl:Invoice>", lines + "</ubl:Invoice>");
        EInvoiceService small = new EInvoiceService(new Settings(1_000_000, 32, 1_000_000, 3));
        assertThatThrownBy(() -> small.parse(bytes(many)))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessageContaining("maxLines");
    }

    @Test
    void aMalformedDocumentFailsWithoutQuotingIt() {
        String broken =
                "<ubl:Invoice xmlns:ubl=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"><secret-partner-data>";
        assertThatThrownBy(() -> service.parse(bytes(broken)))
                .isInstanceOf(EInvoiceDataException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-partner-data"))
                .satisfies(e -> assertThat(e.getCause()).isInstanceOf(EInvoiceOperationException.LibraryFailure.class))
                .satisfies(e ->
                        assertThat(String.valueOf(e.getCause().getMessage())).doesNotContain("secret-partner-data"));
    }

    @Test
    void anEncryptedOrBrokenPdfFailsLoudlyWithoutTheLibraryMessage() {
        byte[] notReallyAPdf = bytes("%PDF-1.7\nthis is not a pdf with secret-partner-data");
        assertThatThrownBy(() -> service.parse(notReallyAPdf))
                .isInstanceOf(EInvoiceDataException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-partner-data"));
    }
}
