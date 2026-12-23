/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.FileValue;

/** The delegates in a real process: create, wait for Connect, download; and a job retry without a second envelope. */
class DocusignEngineTest extends AbstractEngineTest {

    @BeforeEach
    void deploy() {
        FailOnceDelegate.CALLS.set(0);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/signing.bpmn")
                .deploy();
    }

    private ProcessInstance start() {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "signing",
                        Map.of(
                                "templateId",
                                TestSupport.TEMPLATE,
                                "signers",
                                new java.util.ArrayList<>(List.of(new java.util.LinkedHashMap<>(
                                        Map.of("roleName", "Signer", "name", "Ada", "email", "ada@example.test"))))));
    }

    private void stubCreate() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                .inScenario("e2e")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(200).withBody("{\"resultSetSize\":\"0\"}")));
        server.stubFor(post(urlPathEqualTo(api("/envelopes")))
                .inScenario("e2e")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE
                                + "\",\"status\":\"sent\",\"statusDateTime\":\"2026-12-23T10:00:01Z\"}"))
                .willSetStateTo("created"));
        server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                .inScenario("e2e")
                .whenScenarioStateIs("created")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"resultSetSize\":\"1\",\"envelopes\":[{\"envelopeId\":\"" + ENVELOPE
                                + "\",\"status\":\"sent\"}]}")));
    }

    private void runJob(ProcessInstance instance) {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        try {
            engine.getManagementService().executeJob(job.getId());
        } catch (RuntimeException e) {
            // the job failed: the engine decremented the retries, as it does in production
            assertThat(e).hasStackTraceContaining("simulated failure");
        }
    }

    @Test
    void createWaitForConnectAndDownloadTheSignedPdf() throws Exception {
        stubCreate();
        byte[] pdf = "%PDF-1.7 signed".getBytes(StandardCharsets.UTF_8);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))
                .willReturn(aResponse().withStatus(200).withBody(pdf)));
        FailOnceDelegate.CALLS.set(1); // no simulated failure in this test
        ProcessInstance instance = start();

        runJob(instance);

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignEnvelopeId"))
                .isEqualTo(ENVELOPE);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignStatus"))
                .isEqualTo("sent");
        byte[] body = TestSupport.event(
                        "envelope-completed", ENVELOPE, Instant.now().toString())
                .getBytes(StandardCharsets.UTF_8);
        DocusignConnectHandler.Response response = plugin.connectHandler()
                .handle(Map.of("X-DocuSign-Signature-1", List.of(TestSupport.sign(TestSupport.HMAC_KEY, body))), body);
        assertThat(response.status()).isEqualTo(200);
        // the download is asyncBefore: it runs in its own job, never inside DocuSign's Connect request
        assertThat(server.findAll(
                        getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))))
                .isEmpty();
        Job download = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .activityId("download")
                .singleResult();
        assertThat(download).isNotNull();
        engine.getManagementService().executeJob(download.getId());

        HistoricProcessInstance finished = engine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(finished.getState()).isEqualTo("COMPLETED");
        FileValue file = (FileValue) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("docusignDocument")
                .singleResult()
                .getTypedValue();
        assertThat(file.getFilename()).isEqualTo(ENVELOPE + ".pdf");
        assertThat(file.getMimeType()).isEqualTo("application/pdf");
        try (InputStream in = file.getValue()) {
            assertThat(in.readAllBytes()).isEqualTo(pdf);
        }
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("docusignDocumentBytes")
                        .singleResult()
                        .getValue())
                .isEqualTo((long) pdf.length);
    }

    @Test
    void aFailingDownloadAfterTheConnectEventIsAJobFailureNotAFailedConnectAnswer() {
        stubCreate();
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))
                .willReturn(aResponse().withStatus(400).withBody("{\"errorCode\":\"BROKEN\"}")));
        FailOnceDelegate.CALLS.set(1);
        ProcessInstance instance = start();
        runJob(instance);
        byte[] body = TestSupport.event(
                        "envelope-completed", ENVELOPE, Instant.now().toString())
                .getBytes(StandardCharsets.UTF_8);

        DocusignConnectHandler.Response response = plugin.connectHandler()
                .handle(Map.of("X-DocuSign-Signature-1", List.of(TestSupport.sign(TestSupport.HMAC_KEY, body))), body);

        assertThat(response.status()).isEqualTo(200);
        Job download = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .activityId("download")
                .singleResult();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> engine.getManagementService().executeJob(download.getId()))
                .hasStackTraceContaining("DocuSign answered 400 BROKEN");
        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(download.getId())
                .singleResult();
        assertThat(failed.getRetries()).isEqualTo(2);
        assertThat(failed.getExceptionMessage()).contains("DocuSign answered 400");
    }

    @Test
    void aRetriedJobCreatesNoSecondEnvelope() {
        stubCreate();
        ProcessInstance instance = start();

        runJob(instance); // creates the envelope, then the next task fails: the transaction rolls back
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignEnvelopeId"))
                .isNull();
        runJob(instance); // the retry finds the envelope by its transaction id

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignEnvelopeId"))
                .isEqualTo(ENVELOPE);
        server.verify(1, postRequestedFor(urlPathEqualTo(api("/envelopes"))));
    }

    @Test
    void aCreateOutsideAJobHasNoDerivedKeyAndFailsLoudly() {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "direct.bpmn",
                        org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("direct")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .serviceTask("t")
                                .operatonClass(
                                        io.github.kthoms.operaton.connector.docusign.delegate.CreateEnvelopeDelegate
                                                .class)
                                .operatonInputParameter("templateId", TestSupport.TEMPLATE)
                                .operatonInputParameter("signers", "${signers}")
                                .endEvent()
                                .done())
                .deploy();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("direct", Map.of("signers", new java.util.ArrayList<>())))
                .hasMessageContaining("asyncBefore")
                .hasMessageContaining("idempotencyKey");
        server.verify(0, postRequestedFor(urlPathEqualTo(api("/envelopes"))));
    }

    @Test
    void aMissingPluginFailsTheTaskWithAClearMessage() {
        org.operaton.bpm.engine.ProcessEngine bare =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration() {
                    {
                        setProcessEngineName("bare-" + java.util.UUID.randomUUID());
                        setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID());
                    }
                }.buildProcessEngine();
        try {
            bare.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/signing.bpmn")
                    .deploy();
            bare.getRuntimeService()
                    .startProcessInstanceByKey(
                            "signing",
                            Map.of("templateId", TestSupport.TEMPLATE, "signers", new java.util.ArrayList<>()));
            Job job = bare.getManagementService().createJobQuery().singleResult();
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> bare.getManagementService().executeJob(job.getId()))
                    .hasStackTraceContaining("DocusignPlugin is not registered");
        } finally {
            bare.close();
        }
    }

    @Test
    void anInvalidConfigurationStopsTheEngineAtStartup() {
        DocusignConfig bad = new DocusignConfig();
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("bad-" + java.util.UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + java.util.UUID.randomUUID());
        configuration.getProcessEnginePlugins().add(new DocusignPlugin(bad));
        org.assertj.core.api.Assertions.assertThatThrownBy(configuration::buildProcessEngine)
                .hasStackTraceContaining("account-id is required");
    }
}
