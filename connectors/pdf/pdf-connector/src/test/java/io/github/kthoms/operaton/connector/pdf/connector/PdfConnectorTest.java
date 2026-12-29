/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.PdfConnectorPlugin;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.connect.ConnectorRequestException;

/** The service the connector holds: a lazy default, replaced and closed by a configured one, never silently reset. */
class PdfConnectorTest {

    private static byte[] pdf() {
        return PdfService.withDefaults()
                .generate("<p>connector</p>", null, Map.of(), null, null, null, null)
                .bytes();
    }

    private static PdfResponse extract(PdfConnector connector, byte[] document) {
        PdfRequest request = connector.createRequest();
        request.setRequestParameters(Map.of("operation", "EXTRACT_TEXT", "document", document));
        return connector.execute(request);
    }

    @Test
    void theDefaultServiceIsCreatedOnFirstUseOnly() {
        PdfConnector connector = new PdfConnector();
        assertThat(connector.defaultService()).isNull();

        assertThat(extract(connector, pdf()).getResponseParameters().get("text").toString())
                .contains("connector");
        assertThat(connector.defaultService()).isNotNull();
    }

    @Test
    void aConfiguredServiceReplacesTheDefaultAndClosesIt() {
        PdfConnector connector = new PdfConnector();
        byte[] document = pdf();
        extract(connector, document);
        PdfService defaults = connector.defaultService();

        try (PdfService configured = PdfService.withDefaults()) {
            connector.setService(configured);

            assertThat(connector.defaultService()).isNull();
            assertThatThrownBy(() -> defaults.extractText(document, null, null, null, false))
                    .hasMessage("The PDF service is closed");
            assertThat(extract(connector, document)
                            .getResponseParameters()
                            .get("text")
                            .toString())
                    .contains("connector");
        }
    }

    @Test
    void afterThePluginClosedTheServiceCallsFailInsteadOfFallingBackToDefaults() {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        plugin.setMaxPages(1);
        PdfConnector connector = new PdfConnector();
        connector.setService(plugin.getService());
        byte[] document = pdf();
        assertThat(extract(connector, document).getResponseParameters()).containsKey("text");

        plugin.close();

        assertThatThrownBy(() -> extract(connector, document))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The PDF service is closed");
        // still the closed service, not a fresh default
        assertThat(connector.defaultService()).isNull();
    }
}
