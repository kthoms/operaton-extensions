/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The payload limits are checked before any call. The connection points at a port nobody listens
 * on: a call that passes the check fails with a transport error, a call above the limit fails with
 * the size error, so the two outcomes tell the check from the send at every boundary.
 */
class LambdaConnectionTest {

    private LambdaRegistry registry;
    private LambdaConnection connection;

    @BeforeEach
    void connect() {
        LambdaConfig config = new LambdaConfig();
        config.setEndpoint("http://127.0.0.1:1");
        config.setAccessKey("AKIATESTACCESS7777");
        config.setSecretKey("s3cr3t-Distinctive-KEY-9f8e7d6c");
        registry = new LambdaRegistry(Map.of("nowhere", config), null);
        connection = registry.connection(null);
    }

    @AfterEach
    void close() {
        registry.close();
    }

    private static InvokeCall call(InvocationType type, int bytes) {
        return new InvokeCall("fn", null, type, new byte[bytes], null, false);
    }

    @Test
    void synchronousPayloadAtTheLimitIsSentAndOneByteMoreIsRefused() {
        int limit = 6 * 1024 * 1024;

        assertThatThrownBy(() -> connection.invoke(call(InvocationType.REQUEST_RESPONSE, limit)))
                .isNotInstanceOf(LambdaPayloadTooLargeException.class)
                .hasMessageContaining("Cannot invoke function 'fn' on Lambda connection 'nowhere'");
        assertThatThrownBy(() -> connection.invoke(call(InvocationType.REQUEST_RESPONSE, limit + 1)))
                .isInstanceOfSatisfying(LambdaPayloadTooLargeException.class, e -> {
                    assertThat(e.getSize()).isEqualTo(limit + 1L);
                    assertThat(e.getLimit()).isEqualTo(limit);
                })
                .hasMessage("Not invoking function 'fn' on Lambda connection 'nowhere': the 6291457 byte payload"
                        + " exceeds the 6291456 byte limit of a RequestResponse invocation");
    }

    @Test
    void asynchronousPayloadAtTheLimitIsSentAndOneByteMoreIsRefused() {
        int limit = 1024 * 1024;

        assertThatThrownBy(() -> connection.invoke(call(InvocationType.EVENT, limit)))
                .isNotInstanceOf(LambdaPayloadTooLargeException.class)
                .hasMessageContaining("Cannot invoke function 'fn'");
        assertThatThrownBy(() -> connection.invoke(call(InvocationType.EVENT, limit + 1)))
                .isInstanceOf(LambdaPayloadTooLargeException.class)
                .hasMessageContaining("exceeds the 1048576 byte limit of an Event invocation");
    }

    @Test
    void theClientCarriesTheWorstCaseAsItsApiCallTimeout() {
        assertThat(connection.apiCallTimeout())
                .isEqualTo(connection.config().worstCaseCall())
                .isEqualTo(java.time.Duration.ofSeconds(250));

        LambdaConfig retrying = new LambdaConfig();
        retrying.setEndpoint("http://127.0.0.1:1");
        retrying.setAccessKey("a");
        retrying.setSecretKey("b");
        retrying.setConnectTimeout(java.time.Duration.ofSeconds(2));
        retrying.setSocketTimeout(java.time.Duration.ofSeconds(30));
        retrying.setMaxAttempts(3);
        try (LambdaRegistry other = new LambdaRegistry(Map.of("retrying", retrying), null)) {
            assertThat(other.connection(null).apiCallTimeout()).isEqualTo(java.time.Duration.ofSeconds(96));
        }
    }

    @Test
    void anAsynchronousPayloadAboveItsLimitIsStillWithinTheSynchronousOne() {
        assertThatThrownBy(() -> connection.invoke(call(InvocationType.REQUEST_RESPONSE, 2 * 1024 * 1024)))
                .isNotInstanceOf(LambdaPayloadTooLargeException.class);
    }

    @Test
    void noPayloadIsNotChecked() {
        assertThatThrownBy(() -> connection.invoke(new InvokeCall("fn", "1", InvocationType.EVENT, null, null, false)))
                .hasMessageContaining("Cannot invoke function 'fn:1' on Lambda connection 'nowhere'");
    }

    @Test
    void transportFailureIsReportedWithoutCredentials() {
        assertThatThrownBy(() -> connection.invoke(call(InvocationType.REQUEST_RESPONSE, 1)))
                .isInstanceOf(LambdaConnectorException.class)
                .hasCauseInstanceOf(software.amazon.awssdk.core.exception.SdkClientException.class)
                .message()
                .doesNotContain("s3cr3t-Distinctive-KEY-9f8e7d6c")
                .doesNotContain("AKIATESTACCESS7777");
    }

    @Test
    void optionsOnlyAvailableToSynchronousCallsAreRefusedForEvents() {
        assertThatThrownBy(() -> connection.invoke(new InvokeCall("fn", null, InvocationType.EVENT, null, null, true)))
                .hasMessageContaining("logTail is only available for RequestResponse");
        assertThatThrownBy(() -> connection.invoke(new InvokeCall("fn", null, InvocationType.EVENT, null, "{}", false)))
                .hasMessageContaining("clientContext is only available for RequestResponse");
    }

    @Test
    void blankFunctionNameIsRefused() {
        assertThatThrownBy(() -> connection.invoke(new InvokeCall(" ", null, InvocationType.EVENT, null, null, false)))
                .hasMessageContaining("a function name is required");
    }

    @Test
    void invocationTypesAreParsedByAwsNameOrAlias() {
        assertThat(InvocationType.parse("RequestResponse")).isEqualTo(InvocationType.REQUEST_RESPONSE);
        assertThat(InvocationType.parse("sync")).isEqualTo(InvocationType.REQUEST_RESPONSE);
        assertThat(InvocationType.parse(" Event ")).isEqualTo(InvocationType.EVENT);
        assertThat(InvocationType.parse("ASYNC")).isEqualTo(InvocationType.EVENT);
        assertThatThrownBy(() -> InvocationType.parse("DryRun"))
                .hasMessageContaining("Unknown invocationType 'DryRun'");
    }
}
