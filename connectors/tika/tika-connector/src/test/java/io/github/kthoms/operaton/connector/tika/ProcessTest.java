/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.operaton.bpm.engine.variable.Variables;

/** The operations used from BPMN: connector and delegate, file variables, failures reaching the engine. */
class ProcessTest {

    static final TikaConnectorPlugin PLUGIN = new TikaConnectorPlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    @Test
    @Deployment(resources = "bpmn/detect-connector.bpmn")
    void connectorDetectsTheMediaTypeOfAFileVariable() {
        byte[] docx = Fixtures.docx("Invoice 4711", "Alice", "2026-03-04T05:06:07Z", "Hello Tika");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "detect-connector",
                        Variables.putValue(
                                "document", Variables.fileValue("invoice.docx").file(docx)));

        assertThat(variable(instance, "mediaType"))
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(variable(instance, "supported")).isEqualTo(true);
    }

    @Test
    @Deployment(resources = "bpmn/detect-connector.bpmn")
    void connectorReportsAnUnsupportedTypeAsDetectedButNotSupported() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("detect-connector", Variables.putValue("document", Fixtures.pdfHeader()));

        assertThat(variable(instance, "mediaType")).isEqualTo("application/pdf");
        assertThat(variable(instance, "supported")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void connectorExtractsTheTextOfAnOfficeDocument() {
        byte[] docx = Fixtures.docx("Invoice 4711", "Alice", "2026-03-04T05:06:07Z", "Hello Tika", "Second paragraph");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "text-connector",
                        Variables.putValue(
                                "document", Variables.fileValue("invoice.docx").file(docx)));

        assertThat(variable(instance, "text")).isEqualTo("Hello Tika\nSecond paragraph");
        assertThat(variable(instance, "mediaType"))
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(variable(instance, "truncated")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/metadata-connector.bpmn")
    void connectorExtractsTheMetadataIntoAMapVariable() {
        byte[] docx = Fixtures.docx("Invoice 4711", "Alice", "2026-03-04T05:06:07Z", "Hello Tika");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("metadata-connector", Variables.putValue("document", docx));

        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) variable(instance, "metadata");
        assertThat(metadata)
                .containsEntry("dc:title", "Invoice 4711")
                .containsEntry("dc:creator", "Alice")
                .containsEntry("dcterms:created", "2026-03-04T05:06:07Z");
        assertThat(variable(instance, "mediaType"))
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    }

    @Test
    @Deployment(resources = "bpmn/language-connector.bpmn")
    void connectorDetectsTheLanguageOfAText() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "language-connector",
                        Variables.putValue(
                                "sample",
                                "Der schnelle braune Fuchs springt über den faulen Hund und läuft durch den"
                                        + " Wald."));

        assertThat(variable(instance, "language")).isEqualTo("de");
        assertThat(variable(instance, "confidence")).isEqualTo("HIGH");
        assertThat((Double) variable(instance, "score")).isGreaterThan(0.9);
    }

    @Test
    @Deployment(resources = "bpmn/delegate-plain.bpmn")
    void delegateWritesEveryOutputAsAProcessVariable() {
        byte[] html = Fixtures.html("Page", "Carol", "A description", "<h1>Heading</h1><p>Body text</p>");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", html));

        assertThat(variable(instance, "tikaText")).isEqualTo("Heading\nBody text");
        assertThat(variable(instance, "tikaMediaType")).isEqualTo("text/html");
        assertThat(variable(instance, "tikaTruncated")).isEqualTo(false);
        assertThat(variable(instance, "tikaOperation")).isEqualTo("EXTRACT_TEXT");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-plain.bpmn")
    void delegateKeepsTheFileNameOfAFileVariableAsTheDetectionHint() {
        byte[] csv = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "DETECT")
                                .putValue(
                                        "document",
                                        Variables.fileValue("data.csv").file(csv)));
        assertThat(variable(instance, "tikaMediaType")).isEqualTo("text/csv");

        ProcessInstance withoutName = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "DETECT").putValue("document", csv));
        assertThat(variable(withoutName, "tikaMediaType")).isEqualTo("text/plain");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-plain.bpmn")
    void delegateStoresTheMetadataAsAMapVariable() {
        byte[] eml = Fixtures.eml("Invoice 4711", "Please find the invoice.");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_METADATA").putValue("document", eml));

        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) variable(instance, "tikaMetadata");
        assertThat(metadata)
                .containsEntry("dc:title", "Invoice 4711")
                .containsEntry("Message-To", List.of("bob@example.org", "carol@example.org"));
    }

    @Test
    @Deployment(resources = "bpmn/delegate-plain.bpmn")
    void delegateReportsTheSkippedEmbeddedDocuments() {
        byte[] eml = Fixtures.emlWithAttachment("s", "Body", "a.pdf", "application/pdf", Fixtures.pdfHeader());

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delegate-plain",
                        Variables.putValue("operation", "EXTRACT_TEXT").putValue("document", eml));

        assertThat(variable(instance, "tikaText")).isEqualTo("Body");
        assertThat(variable(instance, "tikaSkippedEmbedded")).isEqualTo("application/pdf=1");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-mapped.bpmn")
    void delegateWithInputAndOutputParametersMapsTheTypedText() {
        byte[] docx = Fixtures.docx("t", "a", "2026-03-04T05:06:07Z", "Hello Tika");

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("delegate-mapped", Variables.putValue("doc", docx));

        assertThat(variable(instance, "typedText")).isEqualTo("Hello Tika");
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void anUnsupportedDocumentFailsTheStepWithTheMediaTypeInTheMessage() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "text-connector", Variables.putValue("document", Fixtures.pngHeader())))
                .hasMessageContaining("Connector 'tika' failed")
                .hasMessageContaining("No Tika parser for the media type image/png");
    }

    @Test
    @Deployment(resources = "bpmn/text-connector.bpmn")
    void anEncryptedDocumentFailsTheStepAndTheMessageNamesThePasswordParameter() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Top secret");

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("text-connector", Variables.putValue("document", encrypted)))
                .hasMessageContaining("'document' is encrypted and the 'password' parameter is missing or wrong");
    }

    @Test
    @Deployment(resources = "bpmn/text-connector-async.bpmn")
    void aFailingStepInAJobCreatesAnIncidentThatNamesTheProblem() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "text-connector-async", Variables.putValue("document", Fixtures.malformedDocx()));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("'document' is malformed or only partly readable");
        engine.getManagementService().setJobRetries(job.getId(), 0);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()));

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentMessage()).contains("'document' is malformed or only partly readable");
    }

    @Test
    @Deployment(resources = "bpmn/bad-parameter-connector.bpmn")
    void anUnknownInputParameterFailsTheStep() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "bad-parameter-connector", Variables.putValue("document", Fixtures.eml("s", "body"))))
                .hasMessageContaining("Unknown parameter 'dokument' for the tika connector");
    }

    @Test
    @Deployment(resources = "bpmn/delegate-plain.bpmn")
    void theDelegateReportsAMissingDocumentVariableAsAnError() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("delegate-plain", Variables.putValue("operation", "EXTRACT_TEXT")))
                .hasMessageContaining("Parameter 'document' is required");
    }
}
