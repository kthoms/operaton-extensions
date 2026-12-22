/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.connector.TikaConnector;
import io.github.kthoms.operaton.connector.tika.connector.TikaResponse;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.operaton.connect.ConnectorRequestException;

/** The connector's service and string-variable-limit: defaults, replacement, release, and how failures surface. */
class ConnectorLifecycleTest {

    private static final byte[] EML = Fixtures.eml("Invoice 4711", "Please find the invoice.");

    private static TikaResponse call(TikaConnector connector, Object... keysAndValues) {
        var request = connector.createRequest();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            request.with((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return request.execute();
    }

    private static Object output(TikaResponse response, String name) {
        return response.getResponseParameters().get(name);
    }

    @Test
    void aConnectorWithoutAConfiguredServiceUsesTheDefaultsAndCreatesThemOnFirstUse() {
        TikaConnector connector = new TikaConnector();

        assertThat(output(call(connector, "operation", "DETECT", "document", EML), "mediaType"))
                .isEqualTo("message/rfc822");
        // the default limit of 2000 applies: 2001 characters are refused without a textVariable
        byte[] text = "x".repeat(2001).getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> call(connector, "operation", "EXTRACT_TEXT", "document", text))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("has 2001 characters, more than the string-variable-limit of 2000");
    }

    @Test
    void aConfiguredServiceAndLimitReplaceTheDefaultsAndTheDefaultServiceIsClosed() {
        TikaConnector connector = new TikaConnector();
        call(connector, "operation", "DETECT", "document", EML);
        TikaService configured = new TikaService(TikaService.Settings.defaults());
        connector.setService(configured, 10);

        byte[] text = "x".repeat(11).getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> call(connector, "operation", "EXTRACT_TEXT", "document", text))
                .hasMessageContaining("has 11 characters, more than the string-variable-limit of 10");
        assertThat(output(
                        call(
                                connector,
                                "operation",
                                "EXTRACT_TEXT",
                                "document",
                                "x".repeat(10).getBytes(StandardCharsets.UTF_8)),
                        "text"))
                .isEqualTo("x".repeat(10));
        configured.close();
    }

    @Test
    void aLimitOutsideOneTo4000IsRefused() {
        TikaConnector connector = new TikaConnector();
        TikaService service = new TikaService(TikaService.Settings.defaults());
        assertThatThrownBy(() -> connector.setService(service, 4001))
                .hasMessageContaining("string-variable-limit must be between 1 and 4000");
        service.close();
    }

    @Test
    void aClosedServiceIsTakenBackSoThatAnotherEngineInTheJvmIsNotBroken() {
        TikaConnector connector = new TikaConnector();
        TikaService first = new TikaService(TikaService.Settings.defaults());
        connector.setService(first, 10);
        first.close();
        connector.clearService(first);

        // the defaults apply again, with the default limit
        assertThat(output(call(connector, "operation", "DETECT", "document", EML), "mediaType"))
                .isEqualTo("message/rfc822");
        assertThat(output(
                        call(
                                connector,
                                "operation",
                                "EXTRACT_TEXT",
                                "document",
                                "x".repeat(50).getBytes(StandardCharsets.UTF_8)),
                        "text"))
                .isEqualTo("x".repeat(50));
    }

    @Test
    void clearingAServiceThatIsNotTheCurrentOneChangesNothing() {
        TikaConnector connector = new TikaConnector();
        TikaService current = new TikaService(TikaService.Settings.defaults());
        TikaService other = new TikaService(TikaService.Settings.defaults());
        connector.setService(current, 10);

        connector.clearService(other);

        assertThatThrownBy(() -> call(
                        connector,
                        "operation",
                        "EXTRACT_TEXT",
                        "document",
                        "x".repeat(11).getBytes(StandardCharsets.UTF_8)))
                .hasMessageContaining("string-variable-limit of 10");
        current.close();
        other.close();
    }

    @Test
    void anOperationFailureIsAConnectorRequestExceptionThatKeepsTheCause() {
        TikaConnector connector = new TikaConnector();

        assertThatThrownBy(() -> call(connector, "operation", "DETECT"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessage("Connector 'tika' failed: Parameter 'document' is required")
                .hasCauseInstanceOf(io.github.kthoms.operaton.connector.tika.document.TikaOperationException.class);
    }

    @Test
    void aCheckedExceptionOfAnInterceptorIsWrappedAndARuntimeExceptionPassesAsItIs() {
        TikaConnector connector = new TikaConnector();
        connector.addRequestInterceptor(invocation -> {
            throw new IOException("interceptor failed");
        });
        assertThatThrownBy(() -> call(connector, "operation", "DETECT", "document", EML))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessage("Connector 'tika' failed (IOException)")
                .hasCauseInstanceOf(IOException.class);

        TikaConnector other = new TikaConnector();
        other.addRequestInterceptor(invocation -> {
            throw new IllegalStateException("boom");
        });
        assertThatThrownBy(() -> call(other, "operation", "DETECT", "document", EML))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");
    }

    @Test
    void theConnectorReportsTheSkippedEmbeddedDocumentsAsAnOutput() {
        TikaConnector connector = new TikaConnector();
        byte[] eml = Fixtures.emlWithAttachment("s", "Body", "p.png", "image/png", Fixtures.pngHeader());

        assertThat(output(call(connector, "operation", "EXTRACT_TEXT", "document", eml), "skippedEmbedded"))
                .isEqualTo("image/png=1");
        assertThat(output(call(connector, "operation", "EXTRACT_METADATA", "document", eml), "skippedEmbedded"))
                .isEqualTo("image/png=1");
        assertThat(output(call(connector, "operation", "EXTRACT_TEXT", "document", EML), "skippedEmbedded"))
                .isEqualTo("");
    }
}
