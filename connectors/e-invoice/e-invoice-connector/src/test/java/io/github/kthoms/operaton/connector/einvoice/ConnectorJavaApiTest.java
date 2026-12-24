/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceConnector;
import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceResponse;
import org.junit.jupiter.api.Test;
import org.operaton.connect.ConnectorRequestException;

/** The connector used from Java, through the fluent request: {@code operation} and {@code with}. */
class ConnectorJavaApiTest {

    private final EInvoiceConnector connector = new EInvoiceConnector();

    @Test
    void aRequestBuiltWithOperationAndWithRunsTheOperation() {
        EInvoiceResponse response = connector
                .createRequest()
                .operation("VALIDATE")
                .with("document", Samples.fixture("xrechnung-ubl.xml"))
                .execute();

        assertThat(response.getResponseParameters())
                .containsEntry("operation", "VALIDATE")
                .containsEntry("valid", true)
                .containsEntry("errorCount", 0)
                .containsEntry("syntax", "UBL");
    }

    @Test
    void aRequestForAnUnknownParameterFailsNamingIt() {
        assertThatThrownBy(() -> connector
                        .createRequest()
                        .operation("PARSE")
                        .with("document", Samples.fixture("xrechnung-ubl.xml"))
                        .with("documnt", "x")
                        .execute())
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Unknown parameter 'documnt'");
    }
}
