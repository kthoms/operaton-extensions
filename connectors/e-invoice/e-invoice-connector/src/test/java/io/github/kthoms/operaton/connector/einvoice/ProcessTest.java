/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceDataException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;

/** The operations used from BPMN on a real embedded engine: connector and delegate, bad input, failing jobs. */
class ProcessTest {

    static final EInvoiceConnectorPlugin PLUGIN = new EInvoiceConnectorPlugin();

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

    private static VariableMap incoming(byte[] document, String name, String mimeType) {
        return Variables.createVariables()
                .putValueTyped(
                        "incoming",
                        Variables.fileValue(name)
                                .file(document)
                                .mimeType(mimeType)
                                .create());
    }

    private static VariableMap ubl() {
        return incoming(Samples.fixture("xrechnung-ubl.xml"), "invoice.xml", "application/xml");
    }

    private static VariableMap invoiceData() {
        return Variables.createVariables().putValue("invoice", Samples.invoice());
    }

    @SuppressWarnings("unchecked")
    private void assertParsedUbl(ProcessInstance instance) {
        Map<String, Object> invoice = (Map<String, Object>) variable(instance, "invoice");
        assertThat(invoice).containsEntry("number", "RE-2026-0043");
        assertThat(((Map<String, Object>) invoice.get("totals")).get("grandTotal"))
                .isEqualTo(new BigDecimal("1190.00"));
        assertThat(variable(instance, "profile")).isEqualTo("XRECHNUNG");
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void connectorParsesAnInvoiceFileVariable() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("parse-connector", ubl());
        assertParsedUbl(instance);
        assertThat(variable(instance, "format")).isEqualTo("XML");
        assertThat(variable(instance, "lineCount")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/parse-delegate.bpmn")
    void delegateParsesAnInvoiceFileVariable() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("parse-delegate", ubl());
        assertParsedUbl(instance);
        assertThat(variable(instance, "lineCount")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/parse-async.bpmn")
    void anAsyncParseRunsInTheJobExecutorsTransaction() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("parse-async", ubl());
        Job job = engine.getManagementService().createJobQuery().singleResult();
        engine.getManagementService().executeJob(job.getId());
        assertParsedUbl(instance);
    }

    @Test
    @Deployment(resources = "bpmn/create-connector.bpmn")
    void connectorCreatesAnXRechnungAndStoresTheFileUnderTheResultVariable() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("create-connector", invoiceData());

        FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "xrechnungFile");
        assertThat(file.getFilename()).isEqualTo("xrechnung.xml");
        assertThat(file.getMimeType()).isEqualTo("application/xml");
        assertThat(file.getEncoding()).isEqualTo("UTF-8");
        assertThat(content(file)).contains("xrechnung_3.0", "RE-2026-0042");
        assertThat((BigDecimal) variable(instance, "grandTotal")).isEqualByComparingTo("10545.89");
        assertThat(variable(instance, "size")).isEqualTo((long) content(file).getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    @Deployment(resources = "bpmn/create-delegate.bpmn")
    void delegateCreatesAnInvoiceAsLocalOutputVariable() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("create-delegate", invoiceData());
        FileValue file = engine.getRuntimeService().getVariableTyped(instance.getId(), "invoiceFile");
        assertThat(file.getFilename()).isEqualTo("invoice.xml");
        assertThat(content(file)).contains("<ram:ID>RE-2026-0042</ram:ID>");
    }

    @Test
    @Deployment(resources = "bpmn/create-pdf-connector.bpmn")
    void connectorCreatesAZugferdPdf() {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("create-pdf-connector", invoiceData());
        FileValue pdf = engine.getRuntimeService().getVariableTyped(instance.getId(), "invoicePdf");
        assertThat(pdf.getFilename()).isEqualTo("invoice.pdf");
        assertThat(pdf.getMimeType()).isEqualTo("application/pdf");
        assertThat(pdf.getEncoding()).isNull();
        try (InputStream in = pdf.getValue()) {
            assertThat(in.readAllBytes()).startsWith("%PDF-".getBytes());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @Deployment(resources = "bpmn/validate-connector.bpmn")
    void validateReportsFindingsAsAResultNotAFailure() {
        byte[] broken = new String(Samples.fixture("xrechnung-ubl.xml"), StandardCharsets.UTF_8)
                .replaceAll("(?s)<cbc:BuyerReference>.*?</cbc:BuyerReference>", "")
                .getBytes(StandardCharsets.UTF_8);
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("validate-connector", incoming(broken, "i.xml", "application/xml"));

        assertThat(variable(instance, "valid")).isEqualTo(false);
        assertThat(variable(instance, "errorCount")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> findings = (List<Map<String, Object>>) variable(instance, "findings");
        assertThat(findings).singleElement().satisfies(f -> {
            assertThat(f).containsEntry("rule", "BR-DE-15").containsEntry("severity", "ERROR");
            assertThat(f.get("message")).isInstanceOf(String.class);
        });
    }

    @Test
    @Deployment(resources = "bpmn/validate-delegate.bpmn")
    void validateWithFailOnInvalidFailsTheTaskNamingTheRuleAndNotTheDocument() {
        // synchronous task: the exception reaches the caller of the start; the incident of a failing job is asserted
        // by aFailingAsyncJobIsRetriedAndLeavesAnIncidentWhenTheRetriesAreUsedUp
        byte[] notAnInvoice = "<order>secret-partner-data</order>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "validate-delegate", incoming(notAnInvoice, "o.xml", "application/xml")))
                .isInstanceOf(EInvoiceDataException.class)
                .hasMessage("The invoice breaks 1 rule of EN 16931 or XRechnung: SYNTAX-1 (document)");
    }

    @Test
    @Deployment(resources = "bpmn/credential-delegate.bpmn")
    void aLocalVariableNamedLikeACredentialIsRefusedByTheDelegateNamingTheVariableNotItsValue() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("credential-delegate", ubl()))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessageContaining("The local variable 'Token' is refused")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("hunter2-not-for-the-log"));
    }

    @Test
    @Deployment(resources = "bpmn/parse-error-connector.bpmn")
    void aDataErrorBecomesABpmnErrorOfTheConnector() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("parse-error-connector", incoming("nope".getBytes(), "x", "text/plain"));
        Task task = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(task.getName()).isEqualTo("Ask the supplier for a new invoice");
    }

    @Test
    @Deployment(resources = "bpmn/parse-error-delegate.bpmn")
    void aDataErrorBecomesABpmnErrorOfTheDelegate() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("parse-error-delegate", incoming("nope".getBytes(), "x", "text/plain"));
        Task task = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(task.getName()).isEqualTo("Ask the supplier for a new invoice");
    }

    @Test
    @Deployment(resources = "bpmn/parse-connector.bpmn")
    void withoutABpmnErrorCodeADataErrorFailsTheTaskWithoutQuotingTheDocument() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "parse-connector", incoming("secret-partner-data".getBytes(), "x", "text/plain")))
                .isInstanceOf(ConnectorRequestException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret-partner-data"));
    }

    @Test
    @Deployment(resources = "bpmn/wrong-call-connector.bpmn")
    void anInapplicableParameterIsACallErrorEvenWithABpmnErrorCode() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("wrong-call-connector", ubl()))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Parameter 'profile' does not apply to the operation PARSE");
    }

    @Test
    @Deployment(resources = "bpmn/parse-async.bpmn")
    void aFailingAsyncJobIsRetriedAndLeavesAnIncidentWhenTheRetriesAreUsedUp() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("parse-async", incoming("nope".getBytes(), "x", "text/plain"));
        Job job = engine.getManagementService().createJobQuery().singleResult();
        for (int i = 0; i < 3; i++) {
            Job current = engine.getManagementService().createJobQuery().singleResult();
            assertThatThrownBy(() -> engine.getManagementService().executeJob(current.getId()))
                    .isInstanceOf(RuntimeException.class);
        }
        Incident incident = engine.getRuntimeService().createIncidentQuery().singleResult();
        assertThat(incident.getProcessInstanceId()).isEqualTo(instance.getId());
        assertThat(incident.getIncidentMessage()).doesNotContain("nope");
        assertThat(job.getProcessInstanceId()).isEqualTo(instance.getId());
    }
}
