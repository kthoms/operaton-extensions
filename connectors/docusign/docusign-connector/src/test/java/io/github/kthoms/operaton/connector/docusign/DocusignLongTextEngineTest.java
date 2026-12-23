/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.docusign.delegate.GetEnvelopeStatusDelegate;
import io.github.kthoms.operaton.connector.docusign.internal.Json;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit in a real engine: a DocuSign text of exactly the limit stays a string variable, one
 * character more becomes a JSON object value that reads back as the same string (with Spin), or fails the task with
 * an explanation (without Spin), never at flush time with a database error.
 */
class DocusignLongTextEngineTest {

    static final int LIMIT = 120;

    static void deployAndStub(
            ProcessEngine engine, com.github.tomakehurst.wiremock.WireMockServer server, String reason) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "status.bpmn",
                        Bpmn.createExecutableProcess("status")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .serviceTask("read")
                                .operatonClass(GetEnvelopeStatusDelegate.class)
                                .operatonInputParameter("envelopeId", ENVELOPE)
                                .userTask("wait")
                                .endEvent()
                                .done())
                .deploy();
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("envelopeId", ENVELOPE);
        answer.put("status", "voided");
        answer.put("statusChangedDateTime", "2026-12-23T10:00:00Z");
        answer.put("voidedReason", reason);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withBody(Json.write(answer))));
    }

    @Nested
    class WithSpin extends AbstractEngineTest {

        @Override
        protected List<ProcessEnginePlugin> otherPlugins() {
            return List.of(new SpinProcessEnginePlugin());
        }

        @Override
        protected void customise(DocusignConfig config) {
            config.setStringVariableLimit(LIMIT);
        }

        private TypedValue voidedReason(String reason) {
            deployAndStub(engine, server, reason);
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("status");
            return engine.getRuntimeService().getVariableTyped(instance.getId(), "docusignVoidedReason", true);
        }

        @Test
        void aTextOfExactlyTheLimitStaysAStringVariable() {
            String reason = "r".repeat(LIMIT);
            TypedValue value = voidedReason(reason);
            assertThat(value.getType()).isEqualTo(ValueType.STRING);
            assertThat(value.getValue()).isEqualTo(reason);
        }

        @Test
        void aTextOneCharacterOverTheLimitIsAJsonObjectValueThatReadsBackAsTheSameString() {
            String reason = "r".repeat(LIMIT + 1);
            TypedValue value = voidedReason(reason);
            assertThat(value).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) value).getSerializationDataFormat())
                    .isEqualTo(Variables.SerializationDataFormats.JSON.getName());
            assertThat(value.getValue()).isEqualTo(reason);
        }
    }

    @Nested
    class WithoutSpin extends AbstractEngineTest {

        @Override
        protected void customise(DocusignConfig config) {
            config.setStringVariableLimit(LIMIT);
        }

        @Test
        void aTextOverTheLimitFailsTheTaskWithAnExplanation() {
            deployAndStub(engine, server, "r".repeat(LIMIT + 1));
            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("status"))
                    .isInstanceOf(DocusignException.class)
                    .hasMessageContaining("a text of " + (LIMIT + 1) + " characters (more than " + LIMIT)
                    .hasMessageContaining("operaton-engine-plugin-spin")
                    .hasMessageContaining("string-variable-limit");
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }

        @Test
        void aTextOfExactlyTheLimitNeedsNoSpin() {
            deployAndStub(engine, server, "r".repeat(LIMIT));
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("status");
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignVoidedReason"))
                    .isEqualTo("r".repeat(LIMIT));
        }
    }
}
