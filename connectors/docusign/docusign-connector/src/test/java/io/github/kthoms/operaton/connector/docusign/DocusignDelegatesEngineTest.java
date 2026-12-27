/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.docusign.delegate.GetEnvelopeStatusDelegate;
import io.github.kthoms.operaton.connector.docusign.delegate.VoidEnvelopeDelegate;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.builder.ServiceTaskBuilder;

/** GetEnvelopeStatusDelegate and VoidEnvelopeDelegate in a real engine, with and without resultPrefix. */
class DocusignDelegatesEngineTest extends AbstractEngineTest {

    private ProcessInstance run(
            Class<? extends org.operaton.bpm.engine.delegate.JavaDelegate> delegate, String[][] inputs) {
        ServiceTaskBuilder task = Bpmn.createExecutableProcess("op")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("t")
                .operatonClass(delegate);
        for (String[] input : inputs) {
            task.operatonInputParameter(input[0], input[1]);
        }
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("op.bpmn", task.userTask("hold").endEvent().done())
                .deploy();
        return engine.getRuntimeService().startProcessInstanceByKey("op");
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private void stubEnvelope(String status, String voidedReason) {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"" + status
                                + "\",\"statusChangedDateTime\":\"2026-12-23T10:00:05Z\""
                                + (voidedReason == null ? "" : ",\"voidedReason\":\"" + voidedReason + "\"") + "}")));
    }

    @Test
    void getEnvelopeStatusWritesTheDefaultNamedVariables() {
        stubEnvelope("sent", null);

        ProcessInstance instance = run(GetEnvelopeStatusDelegate.class, new String[][] {{"envelopeId", ENVELOPE}});

        assertThat(variable(instance, "docusignEnvelopeId")).isEqualTo(ENVELOPE);
        assertThat(variable(instance, "docusignStatus")).isEqualTo("sent");
        assertThat(variable(instance, "docusignStatusDateTime")).isEqualTo("2026-12-23T10:00:05Z");
        assertThat(variable(instance, "docusignVoidedReason")).isNull();
    }

    @Test
    void getEnvelopeStatusHonoursResultPrefixAndReportsTheVoidedReason() {
        stubEnvelope("voided", "wrong template");

        ProcessInstance instance = run(
                GetEnvelopeStatusDelegate.class,
                new String[][] {{"envelopeId", ENVELOPE}, {"resultPrefix", "contract"}});

        assertThat(variable(instance, "contractEnvelopeId")).isEqualTo(ENVELOPE);
        assertThat(variable(instance, "contractStatus")).isEqualTo("voided");
        assertThat(variable(instance, "contractStatusDateTime")).isEqualTo("2026-12-23T10:00:05Z");
        assertThat(variable(instance, "contractVoidedReason")).isEqualTo("wrong template");
        assertThat(variable(instance, "docusignStatus")).isNull();
    }

    @Test
    void voidEnvelopeVoidsAnOpenEnvelopeAndHonoursResultPrefix() {
        stubEnvelope("sent", null);
        server.stubFor(put(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        ProcessInstance instance = run(
                VoidEnvelopeDelegate.class,
                new String[][] {{"envelopeId", ENVELOPE}, {"reason", "superseded"}, {"resultPrefix", "withdrawn"}});

        assertThat(variable(instance, "withdrawnEnvelopeId")).isEqualTo(ENVELOPE);
        assertThat(variable(instance, "withdrawnStatus")).isEqualTo("voided");
        assertThat(variable(instance, "docusignStatus")).isNull();
        server.verify(putRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .withRequestBody(equalToJson("{\"status\":\"voided\",\"voidedReason\":\"superseded\"}")));
    }

    @Test
    void voidEnvelopeOnAnAlreadyVoidedEnvelopeSucceedsWithoutAPut() {
        stubEnvelope("voided", "earlier");

        ProcessInstance instance =
                run(VoidEnvelopeDelegate.class, new String[][] {{"envelopeId", ENVELOPE}, {"reason", "again"}});

        assertThat(variable(instance, "docusignStatus")).isEqualTo("voided");
        server.verify(0, putRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void voidEnvelopeOnACompletedEnvelopeFailsTheTask() {
        stubEnvelope("completed", null);

        assertThatThrownBy(() ->
                        run(VoidEnvelopeDelegate.class, new String[][] {{"envelopeId", ENVELOPE}, {"reason", "x"}}))
                .hasStackTraceContaining("completed and cannot be voided");
    }

    @Test
    void aMissingRequiredInputFailsTheTaskNamingTheParameter() {
        assertThatThrownBy(() -> run(VoidEnvelopeDelegate.class, new String[][] {{"envelopeId", ENVELOPE}}))
                .hasStackTraceContaining("input parameter 'reason' is required");
        server.verify(0, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void aLocalVariableNamedLikeACredentialOrEndpointIsRefusedNamingItNeverItsValue() {
        stubEnvelope("sent", null);
        for (String name : new String[] {
            "token", "Password", "SECRET", "privateKey", "hmacKeys", "url", "baseUrl", "host", "accessToken"
        }) {
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "op.bpmn",
                            Bpmn.createExecutableProcess("op")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .serviceTask("t")
                                    .operatonClass(GetEnvelopeStatusDelegate.class)
                                    .operatonInputParameter("envelopeId", ENVELOPE)
                                    .operatonInputParameter(name, "value-that-must-not-leak")
                                    .endEvent()
                                    .done())
                    .deploy();

            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("op"))
                    .hasStackTraceContaining("local variable '" + name + "' is not accepted")
                    .satisfies(e ->
                            assertThat(e.getMessage() + " " + e.getCause()).doesNotContain("value-that-must-not-leak"));
        }
        server.verify(0, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void otherLocalVariablesBelongToTheModellerAndAreIgnored() {
        stubEnvelope("sent", null);

        ProcessInstance instance = run(
                GetEnvelopeStatusDelegate.class,
                new String[][] {{"envelopeId", ENVELOPE}, {"customerName", "Ada"}, {"retries", "3"}});

        assertThat(variable(instance, "docusignStatus")).isEqualTo("sent");
    }
}
