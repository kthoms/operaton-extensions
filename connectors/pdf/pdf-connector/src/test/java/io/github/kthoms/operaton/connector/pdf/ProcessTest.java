/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf;

import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.pages;
import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.connect.ConnectorRequestException;

/** The operations used from BPMN: connector and delegate, file variables, failures reaching the engine. */
class ProcessTest {

    static final PdfConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static byte[] bytes(FileValue file) {
        try (InputStream in = file.getValue()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private FileValue file(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariableTyped(instance.getId(), name);
    }

    private static Map<String, Object> greetingData() {
        Map<String, Object> data = new HashMap<>();
        data.put("name", "Alice");
        data.put("order", Map.of("id", "A-17", "total", "42.00 EUR"));
        return data;
    }

    private static Map<String, Object> invoiceData() {
        Map<String, Object> data = new HashMap<>();
        data.put("number", "2026-0042");
        data.put("customer", "ACME Corp");
        data.put(
                "items",
                List.of(Map.of("name", "Widget", "price", "9.99"), Map.of("name", "Gadget", "price", "19.50")));
        data.put("total", "29.49");
        return data;
    }

    @Test
    @Deployment(resources = "bpmn/generate-connector.bpmn")
    void connectorGeneratesAFileVariableFromProcessData() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("generate-connector", Variables.putValue("data", greetingData()));

        FileValue greeting = file(instance, "greeting");
        assertThat(greeting.getFilename()).isEqualTo("greeting.pdf");
        assertThat(greeting.getMimeType()).isEqualTo("application/pdf");
        byte[] pdf = bytes(greeting);
        assertThat(text(pdf)).contains("Hello Alice").contains("Order A-17 for 42.00 EUR");
        // an output mapping of ${document} keeps the content only, as a byte array
        assertThat((byte[]) engine.getRuntimeService().getVariable(instance.getId(), "greetingBytes"))
                .isEqualTo(pdf);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "greetingPages"))
                .isEqualTo(1);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "greetingSize"))
                .isEqualTo((long) pdf.length);
    }

    @Test
    @Deployment(resources = "bpmn/generate-delegate.bpmn")
    void delegateGeneratesFromANamedTemplateWithPrefixedOutputs() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("generate-delegate", Variables.putValue("data", invoiceData()));

        FileValue invoice = file(instance, "invoice");
        assertThat(invoice.getFilename()).isEqualTo("document.pdf");
        assertThat(invoice.getMimeType()).isEqualTo("application/pdf");
        String text = text(bytes(invoice));
        assertThat(text)
                .contains("Invoice 2026-0042")
                .contains("ACME Corp")
                .contains("Gadget")
                .contains("29.49");
        assertThat(text).contains("1 / 1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "invoicePages"))
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = {"bpmn/generate-delegate.bpmn", "bpmn/extract-connector.bpmn"})
    void connectorExtractsTextFromAFileVariable() {
        ProcessInstance generated = engine.getRuntimeService()
                .startProcessInstanceByKey("generate-delegate", Variables.putValue("data", invoiceData()));
        FileValue invoice = file(generated, "invoice");

        ProcessInstance extracted = engine.getRuntimeService()
                .startProcessInstanceByKey("extract-connector", Variables.putValueTyped("pdf", invoice));

        assertThat((String) engine.getRuntimeService().getVariable(extracted.getId(), "text"))
                .contains("Invoice 2026-0042")
                .contains("Widget");
        assertThat(engine.getRuntimeService().getVariable(extracted.getId(), "pages"))
                .isEqualTo(1);
    }

    @Test
    @Deployment(
            resources = {"bpmn/generate-connector.bpmn", "bpmn/generate-delegate.bpmn", "bpmn/merge-connector.bpmn"})
    void connectorMergesFileVariablesByName() {
        FileValue cover = file(
                engine.getRuntimeService()
                        .startProcessInstanceByKey("generate-connector", Variables.putValue("data", greetingData())),
                "greeting");
        FileValue body = file(
                engine.getRuntimeService()
                        .startProcessInstanceByKey("generate-delegate", Variables.putValue("data", invoiceData())),
                "invoice");

        ProcessInstance merged = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "merge-connector",
                        Variables.putValueTyped("cover", cover).putValueTyped("body", body));

        FileValue bundle = file(merged, "bundle");
        assertThat(bundle.getFilename()).isEqualTo("bundle.pdf");
        byte[] pdf = bytes(bundle);
        assertThat(pages(pdf)).isEqualTo(2);
        String text = text(pdf);
        assertThat(text.indexOf("Hello Alice")).isGreaterThanOrEqualTo(0).isLessThan(text.indexOf("Invoice 2026-0042"));
        assertThat(engine.getRuntimeService().getVariable(merged.getId(), "bundlePages"))
                .isEqualTo(2);
    }

    @Test
    @Deployment(resources = {"bpmn/generate-connector.bpmn", "bpmn/merge-delegate.bpmn"})
    void delegateMergesFileVariablesByName() {
        FileValue part = file(
                engine.getRuntimeService()
                        .startProcessInstanceByKey("generate-connector", Variables.putValue("data", greetingData())),
                "greeting");

        ProcessInstance merged = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "merge-delegate", Variables.putValueTyped("cover", part).putValueTyped("body", part));

        assertThat(pages(bytes(file(merged, "bundle")))).isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/merge-connector.bpmn")
    void mergeWithAMissingVariableFailsNamingIt() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "merge-connector",
                                Variables.putValue("cover", new byte[] {1}).putValue("other", 1)))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("'body' is null");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/generate-connector.bpmn")
    void missingTemplateDataFailsTheTaskAndRollsBack() {
        Map<String, Object> incomplete = new HashMap<>();
        incomplete.put("name", "Alice");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("generate-connector", Variables.putValue("data", incomplete)))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Connector 'pdf' failed")
                .hasMessageContaining("order");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/bad-parameter-connector.bpmn")
    void unknownParameterFails() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("bad-parameter-connector"))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("Unknown parameter 'colour'");
    }

    @Test
    @Deployment(resources = "bpmn/unknown-template-async.bpmn")
    void failingTaskRetriesAndThenCreatesAnIncident() {
        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("unknown-template-async");
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasMessageContaining("Unknown template; configured templates");
        }

        var incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage()).contains("Unknown template; configured templates");
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(jobId)
                        .singleResult()
                        .getRetries())
                .isZero();
    }

    @Test
    void pluginRegistersTheDelegateBeanAndWiresTheConnector() {
        assertThat(((ProcessEngineExtension) engine)
                        .getProcessEngineConfiguration()
                        .getBeans())
                .containsKey(PdfConnectorPlugin.DELEGATE_BEAN);
        assertThat(PLUGIN.getService().templates().names()).containsExactly("invoice");
    }

    // ---- document content never reaches an exception or incident message ----

    static final String MARKER = PdfTestSupport.MARKER;

    static byte[] corruptPdf() {
        return PdfTestSupport.corruptPdf();
    }

    /** A variable named like the delegate bean would shadow it in expressions, so delegate processes get none. */
    private static Map<String, Object> corruptVariables(String process) {
        FileValue corrupt =
                Variables.fileValue("corrupt.pdf").file(corruptPdf()).create();
        var variables = Variables.createVariables()
                .putValueTyped("doc", corrupt)
                .putValueTyped("cover", corrupt)
                .putValueTyped("body", corrupt);
        return process.contains("delegate") ? variables : variables.putValueTyped("pdf", corrupt);
    }

    private static String stackTrace(Throwable thrown) {
        java.io.StringWriter out = new java.io.StringWriter();
        thrown.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

    private static void assertNoMarker(Throwable thrown) {
        assertThat(stackTrace(thrown)).doesNotContain(MARKER);
        for (Throwable t = thrown; t != null; t = t == t.getCause() ? null : t.getCause()) {
            if (t instanceof org.operaton.bpm.engine.ProcessEngineException || t instanceof ConnectorRequestException) {
                assertThat(String.valueOf(t.getMessage())).doesNotContain(MARKER);
            }
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"extract-connector", "merge-connector", "merge-delegate"})
    @Deployment(resources = {"bpmn/extract-connector.bpmn", "bpmn/merge-connector.bpmn", "bpmn/merge-delegate.bpmn"})
    void aCorruptDocumentFailsWithoutItsContentInTheMessage(String process) {
        assertThatThrownBy(
                        () -> engine.getRuntimeService().startProcessInstanceByKey(process, corruptVariables(process)))
                .satisfies(thrown -> {
                    assertThat(thrown.getMessage())
                            .contains("cannot be read as a PDF")
                            .doesNotContain(MARKER);
                    assertNoMarker(thrown);
                });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "extract-connector-async",
                "extract-delegate-async",
                "merge-connector-async",
                "merge-delegate-async"
            })
    @Deployment(
            resources = {
                "bpmn/extract-connector-async.bpmn",
                "bpmn/extract-delegate-async.bpmn",
                "bpmn/merge-connector-async.bpmn",
                "bpmn/merge-delegate-async.bpmn"
            })
    void aCorruptDocumentCreatesAnIncidentWithoutItsContent(String process) {
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(process, corruptVariables(process));
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();

        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .satisfies(thrown -> {
                        assertThat(thrown.getMessage()).contains("cannot be read as a PDF");
                        assertNoMarker(thrown);
                    });
        }

        var incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(incidents.get(0).getIncidentMessage())
                .contains("cannot be read as a PDF")
                .doesNotContain(MARKER);
        // the stored stack trace (shown by Cockpit) keeps frames and class names but not document content
        String stored = engine.getManagementService().getJobExceptionStacktrace(jobId);
        assertThat(stored).contains("cannot be read as a PDF").doesNotContain(MARKER);
        String incidentTrace = engine.getManagementService()
                .getJobExceptionStacktrace(incidents.get(0).getConfiguration());
        assertThat(incidentTrace).doesNotContain(MARKER);
    }
}
