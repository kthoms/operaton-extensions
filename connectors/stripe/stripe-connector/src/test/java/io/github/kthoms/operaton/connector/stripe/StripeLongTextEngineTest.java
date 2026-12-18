/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * CFG-9 through the real engine (operaton.cfg.xml: Spin JSON, string-variable-limit 2000): a result text of exactly
 * the limit is a String variable, one character more is a JSON object value that reads back as the same String.
 */
class StripeLongTextEngineTest {

    private static final WireMockServer WIREMOCK = StripeStubs.WIREMOCK;
    private static final int LIMIT = 2000;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deployProcesses() {
        WIREMOCK.resetAll();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("stripe-long-text")
                .addClasspathResource("bpmn/payment-intent-delegate-wait.bpmn")
                .addClasspathResource("bpmn/customer-retrieve-delegate.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static ProcessInstance startPayment(boolean includeJson) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("account", "wm");
        variables.put("amount", 1500);
        variables.put("currency", "eur");
        variables.put("description", "Order 1");
        variables.put("includeSecret", false);
        variables.put("includeJson", includeJson);
        return engine.getRuntimeService().startProcessInstanceByKey("payment-intent-delegate-wait", variables);
    }

    private static void runJob(ProcessInstance instance) {
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());
    }

    private static TypedValue typed(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariableTyped(instance.getId(), name);
    }

    @ParameterizedTest
    @ValueSource(ints = {LIMIT, LIMIT + 1})
    void aWritesResultTextAtTheLimitIsAStringAndOneMoreIsAJsonObjectValueThatReadsBackTheSame(int length) {
        String text = "x".repeat(length);
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withBody("{\"id\":\"pi_6\",\"description\":\"" + text + "\"}")));
        ProcessInstance instance = startPayment(false);

        runJob(instance);

        TypedValue stored = typed(instance, "piDescription");
        assertThat(stored.getValue()).isEqualTo(text);
        if (length <= LIMIT) {
            assertThat(stored.getType()).isEqualTo(ValueType.STRING);
        } else {
            assertThat(stored.getType()).isEqualTo(ValueType.OBJECT);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        // a text of the limit is no reason to lose the short ones
        assertThat(typed(instance, "piId").getValue()).isEqualTo("pi_6");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "piDescription"))
                .isEqualTo(text);
    }

    @Test
    void theWholeAnswerOfAWriteIsStoredAsAJsonObjectValueWhenItIsLongerThanTheLimit() {
        String text = "y".repeat(LIMIT);
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withBody("{\"id\":\"pi_7\",\"description\":\"" + text + "\"}")));
        ProcessInstance instance = startPayment(true);

        runJob(instance);

        TypedValue json = typed(instance, "piResponseJson");
        assertThat(json.getType()).isEqualTo(ValueType.OBJECT);
        assertThat((String) json.getValue()).contains("\"id\":\"pi_7\"").contains(text);
        assertThat(typed(instance, "piDescription").getType()).isEqualTo(ValueType.STRING);
    }

    @ParameterizedTest
    @ValueSource(ints = {LIMIT, LIMIT + 1})
    void aReadsResultTextAtTheLimitIsAStringAndOneMoreIsAJsonObjectValue(int length) {
        String text = "z".repeat(length);
        WIREMOCK.stubFor(get("/v1/customers/cus_42")
                .willReturn(aResponse().withBody("{\"id\":\"cus_42\",\"description\":\"" + text + "\"}")));
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("customer-retrieve-delegate", Map.of("account", "wm"));

        runJob(instance);

        TypedValue stored = typed(instance, "cuDescription");
        assertThat(stored.getValue()).isEqualTo(text);
        assertThat(stored.getType()).isEqualTo(length <= LIMIT ? ValueType.STRING : ValueType.OBJECT);
    }
}
