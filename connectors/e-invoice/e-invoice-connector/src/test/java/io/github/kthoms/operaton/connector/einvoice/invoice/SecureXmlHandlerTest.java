/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.xml.sax.SAXParseException;

/** The error handler of the DOM parse: warnings pass, errors stop the parse, and nothing is printed. */
class SecureXmlHandlerTest {

    private final SAXParseException problem = new SAXParseException("problem", null);

    @Test
    void aWarningIsIgnored() {
        assertThatCode(() -> SecureXml.STRICT.warning(problem)).doesNotThrowAnyException();
    }

    @Test
    void anErrorAndAFatalErrorAreRethrownAsTheyAre() {
        assertThatThrownBy(() -> SecureXml.STRICT.error(problem)).isSameAs(problem);
        assertThatThrownBy(() -> SecureXml.STRICT.fatalError(problem)).isSameAs(problem);
    }

    @Test
    void aMalformedDocumentIsADataErrorAndPrintsNothingToTheStandardErrorStream() {
        PrintStream original = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            assertThatThrownBy(
                            () -> SecureXml.parse("<a><b></a>".getBytes(StandardCharsets.UTF_8), Settings.defaults()))
                    .isInstanceOf(EInvoiceDataException.class);
        } finally {
            System.setErr(original);
        }
        assertThat(captured.toString(StandardCharsets.UTF_8)).doesNotContain("Fatal Error");
    }
}
