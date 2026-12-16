/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * CFG-9 for the receiver, through a real embedded engine (H2) with and without Spin JSON: a mapped text of exactly
 * {@code string-variable-limit} characters is a string variable, one more a JSON object value that reads back as the
 * same string; without a JSON serializer the event is a 500 internal_error (the explanation is in the log under the errorId), and nothing is started.
 */
class StringVariableLimitInboundTest {

    private ProcessEngine engine;

    private CloudEventsHandler handler(boolean spin, int limit) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = "ce-inbound-limit-" + System.nanoTime();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        configuration.setProcessEnginePlugins(plugins);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/starters.bpmn")
                .addClasspathResource("bpmn/waiter.bpmn")
                .deploy();
        return CloudEventsHandler.builder(engine.getRuntimeService(), engine.getRepositoryService())
                .route(CloudEventRoute.builder("placed")
                        .type("com.acme.order.placed")
                        .processDefinitionKey("starter")
                        .variable("note", "data")
                        .variable("kind", "const:ok")
                        .build())
                .route(CloudEventRoute.builder("paid")
                        .type("com.acme.order.paid")
                        .messageName("order_paid")
                        .correlationKey("customer", "$.customer")
                        .variable("kind", "const:ok")
                        .build())
                .idempotencyStore(new InMemoryIdempotencyStore())
                .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                .stringVariableLimit(limit)
                .engineConfiguration((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .build();
    }

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
        }
    }

    private static DeliveryRequest eventWithData(String id, int length) {
        return Events.binary(Events.event(id, "com.acme.order.placed", null, "x".repeat(length))
                        .build())
                .build();
    }

    private TypedValue typed(String instanceId, String variable) {
        return engine.getRuntimeService().getVariableTyped(instanceId, variable);
    }

    @ParameterizedTest(name = "limit {0}: data of {1} characters stored as a string: {2}")
    @CsvSource({
        "10, 9, true",
        "10, 10, true",
        "10, 11, false",
        "10, 500, false",
        "2000, 2000, true",
        "2000, 2001, false",
        "4000, 4000, true",
        "4000, 4001, false"
    })
    void aMappedTextUpToTheLimitIsAStringAndLongerTextAJsonObjectValueThatReadsBackTheSame(
            int limit, int length, boolean string) {
        CloudEventsHandler h = handler(true, limit);

        DeliveryResponse r = h.handle(eventWithData("ev-" + limit + "-" + length, length));

        assertThat(r.status()).isEqualTo(202);
        TypedValue stored = typed(r.processInstanceId(), "note");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo("x".repeat(length));
        assertThat(typed(r.processInstanceId(), "kind"))
                .as("a short text stays a plain string variable")
                .isInstanceOf(StringValue.class);
    }

    @Test
    void withoutAJsonSerializerATextOverTheLimitIsA500WithAnErrorIdAndNothingIsStoredOrClaimed() {
        CloudEventsHandler h = handler(false, 10);

        try (io.github.kthoms.operaton.connector.cloudevents.LogCapture log =
                new io.github.kthoms.operaton.connector.cloudevents.LogCapture()) {
            DeliveryResponse over = h.handle(eventWithData("ev-over", 11));

            assertThat(over.status()).isEqualTo(500);
            assertThat(over.code()).isEqualTo("internal_error");
            assertThat(over.errorId()).isNotBlank();
            assertThat(over.message())
                    .contains(over.errorId())
                    .doesNotContain("Spin")
                    .doesNotContain("spin")
                    .doesNotContain("operaton-")
                    .doesNotContain("xxxxxxxxxx");
            assertThat(log.text())
                    .contains("errorId " + over.errorId())
                    .contains("route 'placed': variable 'note' cannot be stored")
                    .contains("a text of 11 characters (more than 10, the string-variable-limit)")
                    .contains("operaton-spin-dataformat-json-jackson")
                    .doesNotContain("xxxxxxxxxx");
        }
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("no process was started with a half-mapped event")
                .isZero();

        // the failed delivery did not claim the event id: the sender's retry is a fresh delivery, not a duplicate
        assertThat(h.handle(eventWithData("ev-over", 11)).status()).isEqualTo(500);

        // at the limit no serializer is needed
        DeliveryResponse atLimit = h.handle(eventWithData("ev-at", 10));
        assertThat(atLimit.status()).isEqualTo(202);
        assertThat(typed(atLimit.processInstanceId(), "note")).isInstanceOf(StringValue.class);
    }

    /** A correlation key is refused over the limit, with or without Spin, and accepted at it. */
    @ParameterizedTest(name = "spin {0}")
    @ValueSource(booleans = {true, false})
    void aCorrelationKeyOverTheLimitIsA422AndOneAtTheLimitCorrelates(boolean spin) {
        CloudEventsHandler h = handler(spin, 10);
        var runtime = engine.getRuntimeService();
        var waiting = runtime.startProcessInstanceByKey("waiter", Map.of("customer", "c".repeat(10)));

        DeliveryResponse over = h.handle(paidEvent("ck-over", "c".repeat(11)));

        assertThat(over.status()).isEqualTo(422);
        assertThat(over.code()).isEqualTo("unmappable_event");
        assertThat(over.message())
                .contains("correlation key 'customer' has 11 characters, the limit is 10 (string-variable-limit)")
                .doesNotContain("cccccccccc");
        assertThat(runtime.createExecutionQuery()
                        .processInstanceId(waiting.getId())
                        .activityId("Wait")
                        .count())
                .as("the waiting instance was not touched")
                .isEqualTo(1);

        DeliveryResponse atLimit = h.handle(paidEvent("ck-at", "c".repeat(10)));
        assertThat(atLimit.status()).isEqualTo(200);
        assertThat(atLimit.processInstanceId()).isEqualTo(waiting.getId());
    }

    private static DeliveryRequest paidEvent(String id, String customer) {
        return Events.binary(Events.event(id, "com.acme.order.paid", null, "{\"customer\":\"" + customer + "\"}")
                        .build())
                .build();
    }
}
