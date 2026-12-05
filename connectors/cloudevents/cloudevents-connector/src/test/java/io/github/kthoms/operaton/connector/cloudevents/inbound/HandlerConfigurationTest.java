/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** An endpoint that is not configured safely does not start. */
class HandlerConfigurationTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static CloudEventRoute route(String id) {
        return CloudEventRoute.builder(id).type("t").processDefinitionKey("p").build();
    }

    private static CloudEventsHandler.Builder builder() {
        RuntimeService runtime = engine.getProcessEngine().getRuntimeService();
        return CloudEventsHandler.builder(runtime, engine.getProcessEngine().getRepositoryService())
                .idempotencyStore(new InMemoryIdempotencyStore());
    }

    @Test
    void anEndpointNeedsAnAuthenticationDecision() {
        assertThatThrownBy(() -> builder().route(route("a")).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no authentication");
        assertThatThrownBy(() -> builder()
                        .route(route("a"))
                        .verifier(TokenVerifier.builder().token("t").build())
                        .allowUnauthenticated(true)
                        .build())
                .hasMessageContaining("both unauthenticated and have a token");
        assertThat(builder()
                        .route(route("a"))
                        .allowUnauthenticated(true)
                        .build()
                        .routes())
                .hasSize(1);
    }

    @Test
    void routesAndLimitsAreValidated() {
        assertThatThrownBy(() -> builder().allowUnauthenticated(true).build())
                .hasMessageContaining("at least one CloudEvents route");
        assertThatThrownBy(() -> builder()
                        .routes(java.util.List.of(route("a"), route("a")))
                        .allowUnauthenticated(true)
                        .build())
                .hasMessageContaining("route 'a' is defined twice");
        assertThatThrownBy(() -> builder()
                        .route(route("a"))
                        .allowUnauthenticated(true)
                        .maxBodySize(0)
                        .build())
                .hasMessageContaining("maxBodySize");
        assertThatThrownBy(() -> builder()
                        .route(route("a"))
                        .allowUnauthenticated(true)
                        .processingTimeout(Duration.ZERO)
                        .build())
                .hasMessageContaining("processingTimeout");
        assertThatThrownBy(() -> builder()
                        .route(route("a"))
                        .allowUnauthenticated(true)
                        .idempotencyTtl(Duration.ofSeconds(-1))
                        .build())
                .hasMessageContaining("idempotencyTtl");
    }

    @Test
    void theTokenVerifierRefusesEmptyTokens() {
        assertThatThrownBy(() -> TokenVerifier.builder().build()).hasMessageContaining("at least one token");
        assertThatThrownBy(() -> TokenVerifier.builder().token("").build()).hasMessageContaining("must not be empty");
    }

    @Test
    void rotatedTokensAreBothAccepted() {
        TokenVerifier verifier =
                TokenVerifier.builder().token("new-token").token("old-token").build();
        verifier.verify(DeliveryRequest.builder()
                .header("Authorization", "Bearer new-token")
                .build());
        verifier.verify(DeliveryRequest.builder()
                .header("Authorization", "bearer old-token")
                .build());
        assertThatThrownBy(() -> verifier.verify(DeliveryRequest.builder()
                        .header("Authorization", "Bearer other")
                        .build()))
                .isInstanceOf(RequestRejectedException.class)
                .hasMessageNotContaining("other");
        assertThat(verifier.toString()).doesNotContain("new-token").doesNotContain("old-token");
    }

    @Test
    void theBodyReaderStopsOneByteAfterTheLimit() throws Exception {
        CloudEventsHandler handler = builder()
                .route(route("a"))
                .allowUnauthenticated(true)
                .maxBodySize(10)
                .build();

        byte[] read = handler.readBody(new java.io.ByteArrayInputStream(new byte[1000]));

        assertThat(read).hasSize(11);
    }
}
