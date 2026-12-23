/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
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

    static final Iso20022ConnectorPlugin PLUGIN = new Iso20022ConnectorPlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static String content(FileValue file) {
        try (InputStream in = file.getValue()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static VariableMap payment() {
        Map<String, Object> run = Samples.creditTransfer();
        return Variables.createVariables()
                .putValue("runId", run.get("messageId"))
                .putValue("debtor", run.get("debtor"))
                .putValue("executionDate", run.get("requestedExecutionDate"))
                .putValue("payments", run.get("payments"));
    }

    private static FileValue file(String name, byte[] content) {
        return Variables.fileValue(name)
                .file(content)
                .mimeType("application/xml")
                .create();
    }

    // ---- round 1: happy path

    @Test
    @Deployment(resources = "bpmn/generate-connector.bpmn")
    void connectorGeneratesAPain001FileVariableFromProcessVariables() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("generate-connector", payment());

        FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "paymentFile");
        assertThat(file.getFilename()).isEqualTo("sepa-run.xml");
        assertThat(file.getMimeType()).isEqualTo("application/xml");
        assertThat(file.getEncoding()).isEqualTo("UTF-8");
        String xml = content(file);
        assertThat(xml)
                .contains("urn:iso:std:iso:20022:tech:xsd:pain.001.001.09")
                .contains("<MsgId>RUN-2026-12</MsgId>")
                .contains("<EndToEndId>INV-2026-1004</EndToEndId>")
                .contains("<CtrlSum>1649.90</CtrlSum>");
        assertThat(variable(instance, "controlSum")).isEqualTo(new BigDecimal("1649.90"));
        assertThat(variable(instance, "paymentCount")).isEqualTo(4);
    }

    @Test
    @Deployment(resources = "bpmn/generate-delegate.bpmn")
    void delegateGeneratesAPain008AndExposesPrefixedOutputs() {
        Map<String, Object> debit = Samples.directDebit();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "generate-delegate",
                        Variables.createVariables()
                                .putValue("creditor", debit.get("creditor"))
                                .putValue("collections", debit.get("collections")));

        FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "collectionFile");
        assertThat(file.getFilename()).isEqualTo("pain.008.xml");
        assertThat(content(file)).contains("pain.008.001.08").contains("<MndtId>MANDATE-0042</MndtId>");
        assertThat(variable(instance, "controlSum")).isEqualTo(new BigDecimal("180.00"));
        assertThat((Long) variable(instance, "size")).isEqualTo(content(file).getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void connectorParsesACamt053IntoAListOfEntriesWithBigDecimalAmounts() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-connector",
                        Variables.putValueTyped("statement", file("camt053.xml", fixture("camt053-month-end.xml"))));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) variable(instance, "entries");
        assertThat(entries).hasSize(6);
        assertThat(entries.get(0))
                .containsEntry("endToEndId", "INV-2026-1001")
                .containsEntry("amount", new BigDecimal("1250.00"))
                .containsEntry("creditDebit", "DEBIT")
                .containsEntry("bookingDate", "2026-12-28");
        assertThat(variable(instance, "entryCount")).isEqualTo(6);
        assertThat(variable(instance, "statementMessageId")).isEqualTo("STMT-20261231-000417");
        assertThat(variable(instance, "accountIbans")).isEqualTo(List.of("DE89370400440532013000"));
    }

    @Test
    @Deployment(resources = "bpmn/parse-delegate.bpmn")
    void delegateParsesACamt054() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-delegate",
                        Variables.putValueTyped(
                                "notification", file("camt054.xml", fixture("camt054-notification.xml"))));

        assertThat(variable(instance, "entryCount")).isEqualTo(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) variable(instance, "entries");
        assertThat(entries.get(1)).containsEntry("reversal", true);
    }

    // ---- round 2: bad input

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void aHostileStatementFailsTheTaskAndLeavesNoProcessInstance() {
        String hostile = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8)
                .replace("<Document ", "<!DOCTYPE Document [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><Document ");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "statement", file("evil.xml", hostile.getBytes(StandardCharsets.UTF_8)))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Connector 'iso20022' failed: The message contains a DOCTYPE declaration")
                .hasMessageNotContaining("root:");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void anUnparseableOrWrongStatementAndAMissingVariableFailTheTask() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "statement", file("x.xml", "not xml at all".getBytes(StandardCharsets.UTF_8)))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is not well-formed XML");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector",
                                Variables.putValueTyped(
                                        "statement", file("n.xml", fixture("camt054-notification.xml")))))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("is not a camt.053.001.08");
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("parse-connector"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("The process variable 'statement' does not exist");
    }

    @Test
    @Deployment(resources = "bpmn/generate-connector.bpmn")
    void anInvalidIbanFailsTheTaskNamingTheFieldAndNotTheValue() {
        VariableMap variables = payment();
        @SuppressWarnings("unchecked")
        Map<String, Object> second = (Map<String, Object>) ((List<Object>) variables.get("payments")).get(1);
        second.put("creditorIban", "NL91ABNA0417164301");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("generate-connector", variables))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("payments[1].creditorIban has an invalid checksum")
                .hasMessageNotContaining("NL91ABNA0417164301");
    }

    @Test
    @Deployment(resources = "bpmn/parse-error-delegate.bpmn")
    void delegateWithABpmnErrorCodeRoutesAnInvalidStatementToTheErrorBoundaryEvent() {
        ProcessInstance bad = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-error-delegate",
                        Variables.putValueTyped(
                                "statement", file("x.xml", "<broken".getBytes(StandardCharsets.UTF_8))));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(bad.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Ask the bank for a new statement");

        ProcessInstance good = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-error-delegate",
                        Variables.putValueTyped("statement", file("s.xml", fixture("camt053-month-end.xml"))));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(good.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Match payments");
    }

    @Test
    @Deployment(resources = "bpmn/parse-error-connector.bpmn")
    void connectorWithABpmnErrorCodeRoutesAnInvalidStatementToTheErrorBoundaryEvent() {
        ProcessInstance bad = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-error-connector",
                        Variables.putValueTyped(
                                "statement", file("x.xml", "<broken".getBytes(StandardCharsets.UTF_8))));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(bad.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Ask the bank for a new statement");

        ProcessInstance good = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-error-connector",
                        Variables.putValueTyped("statement", file("s.xml", fixture("camt053-month-end.xml"))));
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(good.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("Match payments");
    }

    // ---- round 3: failing jobs and retries

    @Test
    @Deployment(resources = "bpmn/parse-async.bpmn")
    void aJobThatFailsOnABadStatementCanBeRetriedAfterTheFixWithoutDuplicates() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-async",
                        Variables.putValueTyped(
                                "statement", file("s.xml", "<broken".getBytes(StandardCharsets.UTF_8))));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("is not well-formed XML");
        Job failed = engine.getManagementService()
                .createJobQuery()
                .jobId(job.getId())
                .singleResult();
        assertThat(failed.getRetries()).isEqualTo(1);
        assertThat(failed.getExceptionMessage()).contains("is not well-formed XML");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "entryCount"))
                .isNull();

        // the bank sends a correct statement; the retry succeeds
        engine.getRuntimeService()
                .setVariable(instance.getId(), "statement", file("s.xml", fixture("camt053-month-end.xml")));
        engine.getManagementService().executeJob(job.getId());

        assertThat(variable(instance, "entryCount")).isEqualTo(6);
        List<HistoricActivityInstance> runs = engine.getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId("task")
                .list();
        assertThat(runs).hasSize(1);
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/parse-async.bpmn")
    void aJobThatKeepsFailingCreatesAnIncidentWithoutTheStatementContent() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "parse-async",
                        Variables.putValueTyped(
                                "statement",
                                file(
                                        "s.xml",
                                        "<broken SECRET-IBAN-DE89370400440532013000"
                                                .getBytes(StandardCharsets.UTF_8))));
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
                .contains("is not well-formed XML")
                .doesNotContain("SECRET-IBAN");
        String stackTrace = engine.getManagementService().getJobExceptionStacktrace(job.getId());
        assertThat(stackTrace).doesNotContain("SECRET-IBAN").doesNotContain("DE89370400440532013000");
    }

    @Test
    @Deployment(resources = "bpmn/generate-connector.bpmn")
    void generatingTheSameRunTwiceGivesTheSameFile() {
        ProcessInstance first = engine.getRuntimeService().startProcessInstanceByKey("generate-connector", payment());
        ProcessInstance second = engine.getRuntimeService().startProcessInstanceByKey("generate-connector", payment());

        assertThat(content(engine.getRuntimeService().<FileValue>getVariableTyped(first.getId(), "paymentFile")))
                .isEqualTo(
                        content(engine.getRuntimeService().<FileValue>getVariableTyped(second.getId(), "paymentFile")));
    }
}
