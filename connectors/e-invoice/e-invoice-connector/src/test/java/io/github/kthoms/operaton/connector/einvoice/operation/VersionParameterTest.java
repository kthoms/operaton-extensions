/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The {@code version} parameter: the XRechnung version, which is 3.0 only; any other value fails the call. */
class VersionParameterTest {

    private final EInvoiceService service = EInvoiceService.withDefaults();

    private Map<String, Object> call(String profile, String version) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("operation", "CREATE_XML");
        parameters.put("invoice", Samples.invoice());
        parameters.put("profile", profile);
        if (version != null) {
            parameters.put("version", version);
        }
        return parameters;
    }

    @Test
    void version30WithTheXRechnungProfileIsWritten() throws Exception {
        Map<String, Object> outputs = EInvoiceAction.execute(service, call("XRECHNUNG", "3.0"), null);

        assertThat(outputs).containsEntry("profile", "XRECHNUNG");
        try (InputStream in = ((FileValue) outputs.get("document")).getValue()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).contains("xrechnung_3.0");
        }
    }

    @Test
    void noVersionMeansTheOneVersionThereIs() {
        assertThat(EInvoiceAction.execute(service, call("XRECHNUNG", null), null))
                .containsEntry("profile", "XRECHNUNG");
    }

    @Test
    void anotherVersionFailsTheCallInsteadOfWritingVersion30() {
        for (String other : new String[] {"2.3", "2.0", "3", "3.0.1", "3.1", "latest"}) {
            assertThatThrownBy(() -> EInvoiceAction.execute(service, call("XRECHNUNG", other), null))
                    .as(other)
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageContaining("Unsupported XRechnung version")
                    .hasMessageContaining("3.0 only");
        }
    }

    @Test
    void theVersionOfAnotherProfileIsACallError() {
        assertThatThrownBy(() -> EInvoiceAction.execute(service, call("EN16931", "3.0"), null))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessage("Parameter 'version' applies only to the profile XRECHNUNG");
    }

    @Test
    void theVersionDoesNotApplyToReadingOperations() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("operation", "PARSE");
        parameters.put("document", Samples.fixture("xrechnung-ubl.xml"));
        parameters.put("version", "3.0");
        assertThatThrownBy(() -> EInvoiceAction.execute(service, parameters, null))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessageContaining("Parameter 'version' does not apply to the operation PARSE");
    }
}
