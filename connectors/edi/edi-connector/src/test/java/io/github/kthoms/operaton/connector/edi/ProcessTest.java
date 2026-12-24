/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi;

import static io.github.kthoms.operaton.connector.edi.Samples.ORDERS;
import static io.github.kthoms.operaton.connector.edi.Samples.PURCHASE_ORDER;
import static io.github.kthoms.operaton.connector.edi.Samples.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;

/**
 * The operations used from BPMN on a real embedded engine, in three rounds: the happy path of connector and delegate,
 * bad input, and failing jobs that are retried.
 */
class ProcessTest {

    static final EdiConnectorPlugin PLUGIN = new EdiConnectorPlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static String content(FileValue file, java.nio.charset.Charset charset) {
        try (InputStream in = file.getValue()) {
            return new String(in.readAllBytes(), charset);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static VariableMap order(String document) {
        return Variables.putValueTyped(
                "order",
                Variables.fileValue("order.edi")
                        .file(bytes(document))
                        .mimeType("application/edifact")
                        .create());
    }

    /** The schema is a file variable: its text exceeds the string variable limit. */
    private static FileValue schema() {
        return Variables.fileValue("orders.xml").file(Samples.ordersSchema()).create();
    }

    // ---- round 1: happy path

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void connectorParsesAnOrderIntoAnInterchangeMap() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("parse-connector", order(ORDERS));

        @SuppressWarnings("unchecked")
        Map<String, Object> interchange = (Map<String, Object>) variable(instance, "interchange");
        assertThat(interchange).containsEntry("standard", "EDIFACT").containsEntry("controlNumber", "IC-1001");
        assertThat(variable(instance, "orderControlNumber")).isEqualTo("IC-1001");
        assertThat(variable(instance, "senderId")).isEqualTo("4012345000009");
        assertThat(variable(instance, "transactionCount")).isEqualTo(1);
        assertThat(variable(instance, "transactionTypes")).isEqualTo(List.of("ORDERS"));
    }

    @Test
    @Deployment(resources = "bpmn/parse-delegate.bpmn")
    void delegateParsesAnX12DocumentAndExposesPrefixedOutputs() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("parse-delegate", order(PURCHASE_ORDER));

        assertThat(variable(instance, "valid")).isEqualTo(true);
        assertThat(variable(instance, "errorCount")).isEqualTo(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> interchange = (Map<String, Object>) variable(instance, "interchange");
        assertThat(interchange).containsEntry("standard", "X12");
    }

    @Test
    @Deployment(resources = "bpmn/parse-delegate.bpmn")
    void notStrictParseHandsTheProblemsToTheProcess() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("parse-delegate", order(ORDERS.replace("UNT+12+1", "UNT+9+1")));

        assertThat(variable(instance, "valid")).isEqualTo(false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) variable(instance, "errors");
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0))
                .containsEntry("code", "CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT")
                .containsEntry("segmentTag", "UNT")
                .containsEntry("category", "ENVELOPE");
    }

    @Test
    @Deployment(resources = "bpmn/validate-connector.bpmn")
    void connectorValidatesAgainstASchemaFromAVariable() {
        String noParties = ORDERS.replace("NAD+BY+4012345000009::9'", "")
                .replace("NAD+SU+4098765000008::9'", "")
                .replace("UNT+12", "UNT+10");

        ProcessInstance good = engine.getRuntimeService()
                .startProcessInstanceByKey("validate-connector", order(ORDERS).putValue("schema", schema()));
        ProcessInstance bad = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "validate-connector", order(noParties).putValue("schema", schema()));

        assertThat(variable(good, "valid")).isEqualTo(true);
        assertThat(variable(bad, "valid")).isEqualTo(false);
        assertThat(variable(bad, "errorCount")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/write-delegate.bpmn")
    void delegateWritesAnInterchangeFromAMapAndStoresTheFile() {
        Map<String, Object> reply =
                new java.util.LinkedHashMap<>(io.github.kthoms.operaton.connector.edi.message.EdiService.withDefaults()
                        .parse(bytes(ORDERS), StandardCharsets.UTF_8, null, true, true)
                        .interchanges()
                        .get(0));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "write-delegate", Variables.createVariables().putValue("reply", reply));

        FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "replyFile");
        assertThat(file.getFilename()).isEqualTo("ordrsp.edi");
        assertThat(file.getMimeType()).isEqualTo("application/edifact");
        assertThat(file.getEncoding()).isEqualTo("ISO-8859-1");
        assertThat(content(file, StandardCharsets.ISO_8859_1)).isEqualTo(ORDERS);
        assertThat(variable(instance, "replySize")).isEqualTo((long) ORDERS.length());
        assertThat(variable(instance, "replyTransactions")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/acknowledge-connector.bpmn")
    void connectorAcknowledgesAnOrderAndStoresTheFile() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("acknowledge-connector", order(ORDERS));

        FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "ackFile");
        assertThat(file.getFilename()).isEqualTo("acknowledgement.edi");
        assertThat(content(file, StandardCharsets.UTF_8))
                .contains("UNB+UNOC:3+4098765000008:14+4012345000009:14+261224:0915+ACK-77'")
                .contains("UCI+IC-1001+4012345000009:14+4098765000008:14+7'");
        assertThat(variable(instance, "accepted")).isEqualTo(true);
        assertThat(variable(instance, "acknowledgementType")).isEqualTo("CONTRL");
    }

    // ---- round 2: bad input

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void anInvalidDocumentFailsTheTaskNamingThePlaceAndNotTheValue() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector", order(ORDERS.replace("UNZ+1+IC-1001", "UNZ+1+SECRET-9"))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining(
                        "Connector 'edi' failed: The document has 1 validation error; first: CONTROL_REFERENCE_MISMATCH in segment UNZ")
                .hasMessageNotContaining("SECRET-9");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void aMissingVariableAndAnUndecodableDocumentFailTheTask() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("parse-connector"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The process variable 'order' does not exist");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "order",
                                        Variables.fileValue("o.edi")
                                                .file(new byte[] {'U', 'N', 'A', (byte) 0xe4})
                                                .create())))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is not valid UTF-8 text");
    }

    @Test
    @Deployment(resources = "bpmn/parse-error-delegate.bpmn")
    void delegateWithABpmnErrorCodeRoutesAnInvalidOrderToTheErrorBoundaryEvent() {
        assertRouting("parse-error-delegate");
    }

    @Test
    @Deployment(resources = "bpmn/parse-error-connector.bpmn")
    void connectorWithABpmnErrorCodeRoutesAnInvalidOrderToTheErrorBoundaryEvent() {
        assertRouting("parse-error-connector");
    }

    private void assertRouting(String key) {
        ProcessInstance bad = engine.getRuntimeService().startProcessInstanceByKey(key, order("not an interchange"));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(bad.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Ask the partner for a new order");
        ProcessInstance good = engine.getRuntimeService().startProcessInstanceByKey(key, order(ORDERS));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(good.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Process the order");
    }

    // ---- round 3: failing jobs and retries

    @Test
    @Deployment(resources = "bpmn/parse-async.bpmn")
    void aJobThatFailsOnABadOrderCanBeRetriedAfterTheFixWithoutDuplicates() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("parse-async", order("broken"));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("validation error");
        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isEqualTo(1);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "transactionCount"))
                .isNull();

        engine.getRuntimeService()
                .setVariable(instance.getId(), "order", order(ORDERS).getValueTyped("order"));
        engine.getManagementService().executeJob(job.getId());

        assertThat(variable(instance, "transactionCount")).isEqualTo(1);
        assertThat(engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("task")
                        .list())
                .hasSize(1);
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/parse-async.bpmn")
    void aJobThatKeepsFailingCreatesAnIncidentWithoutTheOrderContent() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("parse-async", order(ORDERS.replace("UNZ+1+IC-1001", "UNZ+1+SECRET-NO-9")));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()));
        }

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage())
                .contains("CONTROL_REFERENCE_MISMATCH")
                .doesNotContain("SECRET-NO-9");
        assertThat(engine.getManagementService().getJobExceptionStacktrace(job.getId()))
                .doesNotContain("SECRET-NO-9")
                .doesNotContain("4012345000009");
    }

    @Test
    @Deployment(resources = "bpmn/acknowledge-connector.bpmn")
    void acknowledgingTheSameOrderTwiceGivesTheSameFile() {
        ProcessInstance first =
                engine.getRuntimeService().startProcessInstanceByKey("acknowledge-connector", order(ORDERS));
        ProcessInstance second =
                engine.getRuntimeService().startProcessInstanceByKey("acknowledge-connector", order(ORDERS));
        assertThat(content(
                        engine.getRuntimeService().<FileValue>getVariableTyped(first.getId(), "ackFile"),
                        StandardCharsets.UTF_8))
                .isEqualTo(content(
                        engine.getRuntimeService().<FileValue>getVariableTyped(second.getId(), "ackFile"),
                        StandardCharsets.UTF_8));
    }
}
