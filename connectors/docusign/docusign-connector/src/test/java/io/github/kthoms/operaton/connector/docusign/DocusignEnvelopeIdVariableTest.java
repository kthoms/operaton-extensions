/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.docusign.delegate.GetEnvelopeStatusDelegate;
import io.github.kthoms.operaton.connector.docusign.delegate.VoidEnvelopeDelegate;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The envelope id is a 36-character GUID that the Connect handler matches as a string: it is stored as a plain string
 * variable even when {@code string-variable-limit} is below 36, where the other texts become JSON object values.
 */
class DocusignEnvelopeIdVariableTest extends AbstractEngineTest {

    @Override
    protected List<ProcessEnginePlugin> otherPlugins() {
        return List.of(new SpinProcessEnginePlugin());
    }

    @Override
    protected void customise(DocusignConfig config) {
        config.setStringVariableLimit(10);
    }

    @Test
    void anEnvelopeIdLongerThanTheLimitStaysAStringAndAConnectEventCorrelatesToIt() {
        FailOnceDelegate.CALLS.set(1); // no simulated failure
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/signing.bpmn")
                .deploy();
        server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                .willReturn(aResponse().withStatus(200).withBody("{\"resultSetSize\":\"0\"}")));
        server.stubFor(post(urlPathEqualTo(api("/envelopes")))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE
                                + "\",\"status\":\"sent\",\"statusDateTime\":\"2026-12-23T10:00:01Z\"}")));
        Map<String, Object> signer = new LinkedHashMap<>(Map.of("roleName", "Signer", "name", "Ada", "email", "a@b.c"));
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "signing",
                        Map.of("templateId", TestSupport.TEMPLATE, "signers", new ArrayList<>(List.of(signer))));
        Job create = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().executeJob(create.getId());

        TypedValue id = engine.getRuntimeService().getVariableTyped(instance.getId(), "docusignEnvelopeId");
        assertThat(id.getType()).isEqualTo(ValueType.STRING);
        assertThat(id.getValue()).isEqualTo(ENVELOPE);
        assertThat(ENVELOPE.length()).isGreaterThan(10);
        // a text longer than the limit is still a JSON object value: the limit is in force
        assertThat(engine.getRuntimeService()
                        .getVariableTyped(instance.getId(), "docusignStatusDateTime")
                        .getType())
                .isNotEqualTo(ValueType.STRING);

        byte[] body = TestSupport.event(
                        "envelope-completed", ENVELOPE, Instant.now().toString())
                .getBytes(StandardCharsets.UTF_8);
        DocusignConnectHandler.Response response = plugin.connectHandler()
                .handle(Map.of("X-DocuSign-Signature-1", List.of(TestSupport.sign(TestSupport.HMAC_KEY, body))), body);

        assertThat(response.status()).isEqualTo(200);
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .activityId("download")
                        .count())
                .isEqualTo(1);
    }

    private ProcessInstance runDelegate(
            Class<? extends org.operaton.bpm.engine.delegate.JavaDelegate> delegate, String... inputs) {
        var task = Bpmn.createExecutableProcess("op")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("t")
                .operatonClass(delegate);
        for (int i = 0; i < inputs.length; i += 2) {
            task.operatonInputParameter(inputs[i], inputs[i + 1]);
        }
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("op.bpmn", task.userTask("hold").endEvent().done())
                .deploy();
        return engine.getRuntimeService().startProcessInstanceByKey("op");
    }

    private void stubEnvelope(String status) {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"" + status
                                + "\",\"statusChangedDateTime\":\"2026-12-23T10:00:05Z\"}")));
    }

    private void assertPlainStringEnvelopeId(ProcessInstance instance) {
        TypedValue id = engine.getRuntimeService().getVariableTyped(instance.getId(), "docusignEnvelopeId");
        assertThat(id.getType()).isEqualTo(ValueType.STRING);
        assertThat(id.getValue()).isEqualTo(ENVELOPE);
        assertThat(ENVELOPE.length()).isGreaterThan(10);
    }

    @Test
    void theGetStatusDelegateStoresTheEnvelopeIdAsAStringAtALowLimit() {
        stubEnvelope("sent");

        ProcessInstance instance = runDelegate(GetEnvelopeStatusDelegate.class, "envelopeId", ENVELOPE);

        assertPlainStringEnvelopeId(instance);
    }

    @Test
    void theVoidDelegateStoresTheEnvelopeIdAsAStringAtALowLimit() {
        stubEnvelope("sent");
        server.stubFor(put(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        ProcessInstance instance =
                runDelegate(VoidEnvelopeDelegate.class, "envelopeId", ENVELOPE, "reason", "superseded");

        assertPlainStringEnvelopeId(instance);
    }
}
