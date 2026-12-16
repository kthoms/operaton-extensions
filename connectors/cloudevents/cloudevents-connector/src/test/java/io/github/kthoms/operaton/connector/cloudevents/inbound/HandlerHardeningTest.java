/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import io.github.kthoms.operaton.connector.cloudevents.LogCapture;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.internal.LongText;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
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
                .engineConfiguration((ProcessEngineConfigurationImpl)
                        engine.getProcessEngine().getProcessEngineConfiguration())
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
    void theLargestAllowedLimitIsTheWidthOfTheEnginesStringColumn() {
        // the premise of the 4000 maximum: the engine's text column (H2 here; PostgreSQL, MySQL, MariaDB, SQL Server
        // and DB2 alike, Oracle 2000) holds 4000 characters and not one more. Pinned on every Operaton minor of the
        // matrix, so a minor that changes the column is noticed.
        String atLimit = "x".repeat(LongText.MAX_STRING_VARIABLE_LIMIT);
        assertThat(runtime.startProcessInstanceByKey("starter", java.util.Map.of("text", atLimit))
                        .getId())
                .isNotNull();
        String overLimit = atLimit + "x";
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("starter", java.util.Map.of("text", overLimit)))
                .hasStackTraceContaining("TEXT_");
    }

    /** The data of an event whose single mapped variable, cloudEventData, has exactly {@code length} characters. */
    private static DeliveryRequest eventWithData(String id, int length) {
        return Events.binary(Events.event(id, "com.acme.order.placed", null, "x".repeat(length))
                        .build())
                .build();
    }

    @ParameterizedTest(name = "string-variable-limit {0}: data of {1} characters answers {2}")
    @CsvSource({"default, 2000, 202", "default, 2001, 422", "4000, 4000, 202", "4000, 4001, 422"})
    void dataUpToTheLimitIsStoredAsIsAndLongerDataNeedsAJsonSerializerThisEngineLacks(
            String limit, int length, int status) {
        CloudEventsHandler.Builder builder = builder(placed().build());
        if (!"default".equals(limit)) {
            builder.stringVariableLimit(Integer.parseInt(limit));
        }
        int expectedLimit = "default".equals(limit) ? 2000 : Integer.parseInt(limit);

        DeliveryResponse r = builder.build().handle(eventWithData("len-" + limit + "-" + length, length));

        assertThat(r.status()).isEqualTo(status);
        if (status == 202) {
            assertThat((String) runtime.getVariable(r.processInstanceId(), "cloudEventData"))
                    .hasSize(length);
        } else {
            // the engine has no JSON serializer: refused with a 422 that names the variable and the lengths, never the
            // value
            assertThat(r.code()).isEqualTo("unmappable_event");
            assertThat(r.message())
                    .contains("'cloudEventData'")
                    .contains("cannot be stored")
                    .contains(String.valueOf(length))
                    .contains(String.valueOf(expectedLimit))
                    .doesNotContain("xxxxx");
            assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        assertThatThrownBy(() ->
                        builder(placed().build()).stringVariableLimit(limit).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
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
