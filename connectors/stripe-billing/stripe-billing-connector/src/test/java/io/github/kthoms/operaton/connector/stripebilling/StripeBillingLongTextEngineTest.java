/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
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
class StripeBillingLongTextEngineTest {

    private static final WireMockServer WIREMOCK = StripeStubs.WIREMOCK;
    private static final int LIMIT = 2000;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deployProcesses() {
        WIREMOCK.resetAll();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("stripe-billing-long-text")
                .addClasspathResource("bpmn/payout-create-delegate-wait.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static ProcessInstance startPayout(boolean includeJson) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("account", "wm");
        variables.put("amount", 1500);
        variables.put("currency", "eur");
        variables.put("description", "Weekly");
        variables.put("includeJson", includeJson);
        return engine.getRuntimeService().startProcessInstanceByKey("payout-create-delegate-wait", variables);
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
        WIREMOCK.stubFor(post("/v1/payouts")
                .willReturn(aResponse().withBody("{\"id\":\"po_6\",\"description\":\"" + text + "\"}")));
        ProcessInstance instance = startPayout(false);

        runJob(instance);

        TypedValue stored = typed(instance, "poDescription");
        assertThat(stored.getValue()).isEqualTo(text);
        if (length <= LIMIT) {
            assertThat(stored.getType()).isEqualTo(ValueType.STRING);
        } else {
            assertThat(stored.getType()).isEqualTo(ValueType.OBJECT);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(typed(instance, "poId").getValue()).isEqualTo("po_6");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "poDescription"))
                .isEqualTo(text);
    }

    @org.junit.jupiter.api.Test
    void theWholeAnswerOfAWriteIsStoredAsAJsonObjectValueWhenItIsLongerThanTheLimit() {
        String text = "y".repeat(LIMIT);
        WIREMOCK.stubFor(post("/v1/payouts")
                .willReturn(aResponse().withBody("{\"id\":\"po_7\",\"description\":\"" + text + "\"}")));
        ProcessInstance instance = startPayout(true);

        runJob(instance);

        TypedValue json = typed(instance, "poResponseJson");
        assertThat(json.getType()).isEqualTo(ValueType.OBJECT);
        assertThat((String) json.getValue()).contains("\"id\":\"po_7\"").contains(text);
        assertThat(typed(instance, "poDescription").getType()).isEqualTo(ValueType.STRING);
    }
}
