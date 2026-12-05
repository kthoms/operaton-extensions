/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import io.github.kthoms.operaton.connector.cloudevents.LogCapture;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Receiver edges against a real engine: spec versions, optional sources, values the engine cannot store. */
@Deployment(resources = {"bpmn/starters.bpmn"})
class HandlerHardeningTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private RuntimeService runtime;

    @BeforeEach
    void setUp() {
        runtime = engine.getProcessEngine().getRuntimeService();
        runtime.createProcessInstanceQuery().list().forEach(pi -> runtime.deleteProcessInstance(pi.getId(), "test"));
    }

    private CloudEventsHandler.Builder builder(CloudEventRoute route) {
        return CloudEventsHandler.builder(runtime, engine.getProcessEngine().getRepositoryService())
                .route(route)
                .idempotencyStore(new InMemoryIdempotencyStore())
                .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                .allowedOrigins(List.of("trusted.example.com"));
    }

    private static CloudEventRoute.Builder placed() {
        return CloudEventRoute.builder("placed").type("com.acme.order.placed").processDefinitionKey("starter");
    }

    @Test
    void anEventOfAnotherSpecVersionIsRefusedWithItsOwnCode() {
        DeliveryRequest request = DeliveryRequest.builder()
                .header("ce-specversion", "0.3")
                .header("ce-id", "old-1")
                .header("ce-type", "com.acme.order.placed")
                .header("ce-source", "/orders-service")
                .header("Authorization", "Bearer " + Events.TOKEN)
                .build();

        DeliveryResponse r = builder(placed().build()).build().handle(request);

        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("unsupported_specversion");
        assertThat(r.message()).contains("specversion 1.0");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void anOptionalJsonSourceOfAnEventWithoutDataStartsTheProcessWithoutThatVariable() {
        CloudEventsHandler h = builder(placed().variable("note", "$.note?")
                        .variable("kind", "type")
                        .build())
                .build();

        DeliveryResponse withoutData = h.handle(Events.binary(
                        Events.event("o-1", "com.acme.order.placed", null, null).build())
                .build());

        assertThat(withoutData.status()).isEqualTo(202);
        String instance = withoutData.processInstanceId();
        assertThat(runtime.getVariable(instance, "kind")).isEqualTo("com.acme.order.placed");
        assertThat(runtime.getVariable(instance, "note")).isNull();
    }

    @Test
    void aRequiredJsonSourceOfAnEventWithoutDataIsStillA422() {
        CloudEventsHandler h =
                builder(placed().variable("note", "$.note").build()).build();

        DeliveryResponse r = h.handle(Events.binary(
                        Events.event("o-2", "com.acme.order.placed", null, null).build())
                .build());

        assertThat(r.status()).isEqualTo(422);
    }

    @Test
    void theDefaultVariableCannotOverflowTheEnginesStringColumn() {
        // the premise: the engine cannot store a string this long. Pinned on every Operaton minor of the matrix, so a
        // minor that lifts the limit is noticed.
        String large = "x".repeat(CloudEventsHandler.DEFAULT_MAX_VARIABLE_LENGTH + 1);
        String json = "{\"blob\":\"" + large + "\"}";
        DeliveryRequest request = Events.binary(Events.event("big-1", "com.acme.order.placed", null, json)
                        .build())
                .build();

        CloudEventsHandler unlimited = builder(placed().build())
                .maxVariableLength(CloudEventsHandler.DEFAULT_MAX_VARIABLE_LENGTH * 10)
                .build();
        DeliveryResponse engineRefusal = unlimited.handle(request);
        assertThat(engineRefusal.status()).isEqualTo(500);
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();

        // the default: refused up front with a 422 that names the variable and the lengths, never the value
        DeliveryResponse refused = builder(placed().build()).build().handle(request);
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.code()).isEqualTo("unmappable_event");
        assertThat(refused.message())
                .contains("'cloudEventData'")
                .contains(String.valueOf(json.length()))
                .contains("4000")
                .doesNotContain("xxxxx");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void dataAtTheLimitIsStoredAsIs() {
        String json = "x".repeat(CloudEventsHandler.DEFAULT_MAX_VARIABLE_LENGTH);
        DeliveryResponse r = builder(placed().build())
                .build()
                .handle(Events.binary(Events.event("big-2", "com.acme.order.placed", null, json)
                                .build())
                        .build());

        assertThat(r.status()).isEqualTo(202);
        assertThat((String) runtime.getVariable(r.processInstanceId(), "cloudEventData"))
                .hasSize(CloudEventsHandler.DEFAULT_MAX_VARIABLE_LENGTH);
    }

    @Test
    void aLongBusinessKeyIsRefusedBeforeTheEngineSeesIt() {
        CloudEventsHandler h = builder(placed().businessKey("subject").build()).build();

        DeliveryResponse r = h.handle(Events.binary(Events.event("bk-1", "com.acme.order.placed", "k".repeat(256), "{}")
                        .build())
                .build());

        assertThat(r.status()).isEqualTo(422);
        assertThat(r.message()).contains("business key").contains("256").contains("255");
    }

    @Test
    void anEndpointWithoutAllowedOriginsWarnsAtStartup() {
        try (LogCapture log = new LogCapture()) {
            CloudEventsHandler.builder(runtime, engine.getProcessEngine().getRepositoryService())
                    .route(placed().build())
                    .idempotencyStore(new InMemoryIdempotencyStore())
                    .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                    .build();

            assertThat(log.events()).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getFormattedMessage())
                        .contains("no allowed origins")
                        .contains("ANY origin");
            });
        }
    }

    @Test
    void anEndpointWithAllowedOriginsDoesNotWarn() {
        try (LogCapture log = new LogCapture()) {
            builder(placed().build()).build();

            assertThat(log.events())
                    .noneSatisfy(
                            event -> assertThat(event.getFormattedMessage()).contains("no allowed origins"));
        }
    }

    @Test
    void theOriginHandshakeStillHonoursTheAllowList() {
        CloudEventsHandler h = builder(placed().build()).build();

        DeliveryResponse ok = h.handle(DeliveryRequest.builder()
                .method("OPTIONS")
                .header("WebHook-Request-Origin", "trusted.example.com")
                .build());
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.headers()).containsEntry("WebHook-Allowed-Origin", "trusted.example.com");

        DeliveryResponse refused = h.handle(DeliveryRequest.builder()
                .method("OPTIONS")
                .header("WebHook-Request-Origin", "evil.example.com")
                .build());
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.code()).isEqualTo("origin_not_allowed");
    }
}
