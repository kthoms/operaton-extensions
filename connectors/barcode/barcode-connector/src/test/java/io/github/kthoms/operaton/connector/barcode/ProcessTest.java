/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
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
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * The connectors and delegates used from BPMN on an embedded engine without Java serialization: file variables in and
 * out, GS1 elements as a JSON object value, not found, and failures reaching the engine as incidents.
 */
class ProcessTest {

    static final BarcodePlugin PLUGIN = new BarcodePlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engineWithoutJavaSerialization(PLUGIN);

    /** An SSCC and a purchase order number, as a supplier prints them on a GS1-128 delivery label. */
    static final String LABEL = "(00)340123451234567895(400)PO-2026-0815";

    private static Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private static byte[] encode(BarcodeType type, String content, boolean gs1) {
        return PLUGIN.getService()
                .encode(new BarcodeService.EncodeRequest(type, content, ImageFormat.PNG, 600, 200, null, null, gs1))
                .bytes();
    }

    private static String decodeText(byte[] image) {
        return PLUGIN.getService().decode(image, null, false).text();
    }

    private static byte[] bytes(FileValue file) {
        try (InputStream in = file.getValue()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @Deployment(resources = "bpmn/encode-connector.bpmn")
    void theEncodeConnectorStoresTheImageAsAFileVariableAndReturnsItsBytes() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "encode-connector", Variables.putValue("content", "https://example.org/track/4711"));

        FileValue label = engine.getRuntimeService().getVariableTyped(instance.getId(), "label");
        assertThat(label.getFilename()).isEqualTo("parcel-label.png");
        assertThat(label.getMimeType()).isEqualTo("image/png");
        byte[] png = bytes(label);
        assertThat(decodeText(png)).isEqualTo("https://example.org/track/4711");
        assertThat(variable(instance, "labelBytes")).isEqualTo(png);
        assertThat(variable(instance, "mediaType")).isEqualTo("image/png");
        assertThat(variable(instance, "labelWidth")).isEqualTo(240);
        assertThat(variable(instance, "labelHeight")).isEqualTo(240);
        assertThat(variable(instance, "labelFormat")).isEqualTo("QR_CODE");
        assertThat(TestImages.read(png).getWidth()).isEqualTo(240);
    }

    @Test
    @Deployment(resources = "bpmn/decode-connector.bpmn")
    void theDecodeConnectorReadsAGs1LabelFromAFileVariable() {
        byte[] page = TestImages.scannedPage(encode(BarcodeType.CODE_128, LABEL, true), 60, 500);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-connector",
                        Variables.putValue(
                                "scan",
                                Variables.fileValue("delivery-note.jpg")
                                        .file(page)
                                        .mimeType("image/jpeg")));

        assertThat(variable(instance, "found")).isEqualTo(true);
        assertThat(variable(instance, "format")).isEqualTo("CODE_128");
        assertThat(variable(instance, "gs1")).isEqualTo(true);
        assertThat(variable(instance, "text")).isEqualTo("00340123451234567895400PO-2026-0815");
        assertThat(variable(instance, "gs1Text")).isEqualTo(LABEL);
        assertThat(variable(instance, "sscc")).isEqualTo("340123451234567895");
        ObjectValue elements = engine.getRuntimeService().getVariableTyped(instance.getId(), "elements");
        assertThat(elements.getSerializationDataFormat()).isEqualTo("application/json");
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) elements.getValue();
        assertThat(map).containsExactly(entry("00", "340123451234567895"), entry("400", "PO-2026-0815"));
    }

    @Test
    @Deployment(resources = "bpmn/decode-connector.bpmn")
    void aPageWithoutBarcodeIsReportedAsNotFoundAndTheProcessGoesOn() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-connector", Variables.putValue("scan", TestImages.blank(620, 874, "png")));

        assertThat(variable(instance, "found")).isEqualTo(false);
        assertThat(variable(instance, "text")).isNull();
        assertThat(variable(instance, "format")).isNull();
        assertThat(variable(instance, "gs1")).isNull();
        assertThat(variable(instance, "sscc")).isNull();
        // the named variable is set to null: a later step sees the result of this scan, not of an earlier one
        assertThat(engine.getRuntimeService().getVariables(instance.getId())).containsEntry("elements", null);
        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/encode-delegate-plain.bpmn")
    void theEncodeDelegateReadsProcessVariablesAndWritesAFileVariable() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "encode-delegate-plain",
                        Variables.putValue("format", "DATA_MATRIX")
                                .putValue("content", "BIN A-12-03")
                                .putValue("imageFormat", "svg")
                                .putValue("width", 150)
                                .putValue("height", 150)
                                .putValue("fileName", "bin-label.svg")
                                // a variable that is not a parameter of the encoding is left alone
                                .putValue("tryHarder", "not a boolean"));

        FileValue image = engine.getRuntimeService().getVariableTyped(instance.getId(), "barcodeImage");
        assertThat(image.getFilename()).isEqualTo("bin-label.svg");
        assertThat(image.getMimeType()).isEqualTo("image/svg+xml");
        assertThat(new String(bytes(image), StandardCharsets.UTF_8)).contains("width=\"150\" height=\"150\"");
        assertThat(variable(instance, "barcodeMediaType")).isEqualTo("image/svg+xml");
        assertThat(variable(instance, "barcodeFileName")).isEqualTo("bin-label.svg");
        assertThat(variable(instance, "barcodeFormat")).isEqualTo("DATA_MATRIX");
        assertThat(variable(instance, "barcodeImageFormat")).isEqualTo("SVG");
        assertThat(variable(instance, "barcodeWidth")).isEqualTo(150);
        assertThat(variable(instance, "barcodeHeight")).isEqualTo(150);
        assertThat(variable(instance, "tryHarder")).isEqualTo("not a boolean");
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-plain.bpmn")
    void theDecodeDelegateReadsAFileVariableAndWritesEveryOutput() {
        byte[] qr = encode(BarcodeType.QR_CODE, "PARCEL-4711", false);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-delegate-plain",
                        Variables.putValue(
                                        "image", Variables.fileValue("scan.png").file(qr))
                                .putValue("formats", List.of("QR_CODE", "DATA_MATRIX")));

        assertThat(variable(instance, "barcodeFound")).isEqualTo(true);
        assertThat(variable(instance, "barcodeText")).isEqualTo("PARCEL-4711");
        assertThat(variable(instance, "barcodeFormat")).isEqualTo("QR_CODE");
        assertThat(variable(instance, "barcodeGs1")).isEqualTo(false);
        assertThat(variable(instance, "barcodeGs1Text")).isNull();
        assertThat(variable(instance, "barcodeGs1Elements")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-plain.bpmn")
    void aDelegateWithoutInputMappingDoesNotDeserializeTheVariablesItDoesNotRead() {
        byte[] qr = encode(BarcodeType.QR_CODE, "PARCEL-4711", false);
        // a variable of a class that is not on the class path: reading it would fail the task, and checking the names
        // of
        // the variables for credentials must not read any value
        ObjectValue foreign = Variables.serializedObjectValue("{\"a\":1}")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .objectTypeName("com.example.NotOnTheClassPath")
                .create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-delegate-plain",
                        Variables.putValue(
                                        "image", Variables.fileValue("scan.png").file(qr))
                                .putValue("foreign", foreign));

        assertThat(variable(instance, "barcodeText")).isEqualTo("PARCEL-4711");
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-subprocess.bpmn")
    void aDelegateInASubprocessReadsTheInputsItsTaskDeclares() {
        byte[] qr = encode(BarcodeType.QR_CODE, "PARCEL-4711", false);

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-delegate-subprocess",
                        Variables.putValue(
                                "image", Variables.fileValue("scan.png").file(qr)));

        String waiting = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getExecutionId();
        // the outputs are mapped out of the task into the subprocess scope, visible from the waiting task's execution
        assertThat(engine.getRuntimeService().getVariable(waiting, "decodedFound"))
                .isEqualTo(true);
        assertThat(engine.getRuntimeService().getVariable(waiting, "decodedText"))
                .isEqualTo("PARCEL-4711");
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-unmapped.bpmn")
    void aProcessVariableNamedLikeAParameterIsNotPickedUpUnlessTheTaskMapsItIn() {
        byte[] qr = encode(BarcodeType.QR_CODE, "PARCEL-4711", false);

        // 'image' is a process variable and the task declares only 'formats': the delegate must not see 'image'
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "decode-delegate-unmapped",
                                Variables.putValue(
                                        "image", Variables.fileValue("scan.png").file(qr))))
                .hasMessageContaining("Parameter 'image' is required");
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-credential.bpmn")
    void anInputParameterNamedLikeACredentialFailsTheTaskWithoutQuotingItsValue() {
        byte[] qr = encode(BarcodeType.QR_CODE, "PARCEL-4711", false);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "decode-delegate-credential",
                                Variables.putValue(
                                        "image", Variables.fileValue("scan.png").file(qr))))
                .hasMessageContaining("Unknown parameter 'apiKey' for the barcode delegate")
                .message()
                .doesNotContain("not-a-parameter");
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-plain.bpmn")
    void aCredentialNamedVariableInTheScopeFailsATaskWithoutInputMappingAndTheMessageNamesTheRemedy() {
        byte[] qr = encode(BarcodeType.QR_CODE, "PARCEL-4711", false);

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "decode-delegate-plain",
                                Variables.putValue(
                                                "image",
                                                Variables.fileValue("scan.png").file(qr))
                                        .putValue("username", "not-a-parameter")))
                .hasMessageContaining("Unknown parameter 'username' for the barcode delegate")
                .hasMessageContaining("declare the inputs with an inputOutput element")
                .message()
                .doesNotContain("not-a-parameter");
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-plain.bpmn")
    void aGs1BarcodeThatCannotBeParsedIsFoundWithAnErrorCodeAndTheJobDoesNotFail() {
        String secret = "(secret-4711)payload";

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-delegate-plain",
                        Variables.putValue(
                                "image", Variables.fileValue("scan.png").file(TestImages.qrWithFnc1(secret))));

        assertThat(variable(instance, "barcodeFound")).isEqualTo(true);
        assertThat(variable(instance, "barcodeGs1")).isEqualTo(false);
        assertThat(variable(instance, "barcodeGs1Error")).isEqualTo("GS1_INVALID");
        assertThat(variable(instance, "barcodeText")).isEqualTo(secret);
        assertThat(variable(instance, "barcodeGs1Text")).isNull();
        assertThat(variable(instance, "barcodeGs1Elements")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/decode-delegate-plain.bpmn")
    void code39IsReadAsItIsUnlessExtendedReadingIsAskedFor() {
        byte[] code39 = PLUGIN.getService()
                .encode(new BarcodeService.EncodeRequest(
                        BarcodeType.CODE_39, "A+B", ImageFormat.PNG, 1000, 200, null, null, false))
                .bytes();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-delegate-plain",
                        Variables.putValue(
                                        "image", Variables.fileValue("scan.png").file(code39))
                                .putValue("code39Extended", false));

        assertThat(variable(instance, "barcodeText")).isEqualTo("A+B");
    }

    @Test
    @Deployment(resources = "bpmn/roundtrip-delegate-mapped.bpmn")
    void aLabelPrintedByOneTaskIsReadByTheNext() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "roundtrip-delegate-mapped",
                        Variables.putValue("sscc", "340123451234567895").putValue("order", "PO-2026-0815"));

        assertThat(variable(instance, "scannedText")).isEqualTo(LABEL);
        assertThat(variable(instance, "scannedOrder")).isEqualTo("PO-2026-0815");
        FileValue label = engine.getRuntimeService().getVariableTyped(instance.getId(), "label");
        assertThat(label.getFilename()).isEqualTo("barcode.png");
        // the activities are scopes: their local barcode... variables are gone
        assertThat(variable(instance, "barcodeText")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/decode-connector-async.bpmn")
    void anImageThatCannotBeReadFailsTheJobAndEndsInAnIncident() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "decode-connector-async",
                        Variables.putValue(
                                "scan",
                                Variables.fileValue("note.pdf")
                                        .file("%PDF-1.7 a document, no image".getBytes(StandardCharsets.US_ASCII))));
        String expected =
                "Connector 'barcode-decode' failed: 'image' is not an image in a supported format (PNG, JPEG, GIF, BMP,"
                        + " TIFF, WBMP)";

        for (int attempt = 0; attempt < 3; attempt++) {
            Job job = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                    .hasMessageContaining(expected);
        }

        Incident incident = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(incident.getIncidentType()).isEqualTo(Incident.FAILED_JOB_HANDLER_TYPE);
        assertThat(incident.getIncidentMessage()).contains(expected);
        assertThat(incident.getActivityId()).isEqualTo("task");

        // every failed attempt rolled back: the instance still waits before the task, with no job retries left, and no
        // output of the failed step was written
        assertThat(engine.getRuntimeService().getActiveActivityIds(instance.getId()))
                .containsExactly("task");
        Job exhausted = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThat(exhausted.getRetries()).isZero();
        assertThat(variable(instance, "found")).isNull();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "scan"))
                .isNotNull();
    }

    @Test
    @Deployment(resources = "bpmn/bad-parameter-connector.bpmn")
    void anUnknownParameterFailsTheStepAndNamesIt() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("bad-parameter-connector"))
                .hasMessageContaining("Connector 'barcode-encode' failed: Unknown parameter 'size' for the ENCODE"
                        + " operation; known: [format, content, imageFormat, width, height, margin, errorCorrection,"
                        + " gs1, fileName, imageVariable]");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    @Deployment(resources = "bpmn/encode-delegate-plain.bpmn")
    void contentTheFormatCannotEncodeFailsTheStepWithoutQuotingTheContent() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "encode-delegate-plain",
                                Variables.putValue("format", "EAN_13").putValue("content", "secret-4711")))
                .hasMessage("'content' of EAN_13 must be 12 digits, or 13 digits with the check digit");
    }
}
