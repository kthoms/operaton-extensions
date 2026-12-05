/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.operation;

import static io.github.kthoms.operaton.connector.pdf.document.PdfTestSupport.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.value.FileValue;

/** Parameter handling of the operations, without an engine. */
class PdfActionTest {

    private final PdfService service = PdfService.withDefaults();

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private Map<String, Object> generate(Object... keysAndValues) {
        Map<String, Object> parameters =
                params("operation", "generate", "template", "<p>{{x}}</p>", "data", Map.of("x", "v"));
        parameters.putAll(params(keysAndValues));
        return PdfAction.execute(service, parameters, null);
    }

    @Test
    void generateReturnsAFileValueWithNameMimeTypePagesAndSize() throws IOException {
        Map<String, Object> outputs =
                generate("fileName", "out.pdf", "pageSize", "letter", "margin", "15", "pageNumbers", "true");

        FileValue file = (FileValue) outputs.get("document");
        assertThat(file.getFilename()).isEqualTo("out.pdf");
        assertThat(file.getMimeType()).isEqualTo("application/pdf");
        byte[] bytes = file.getValue().readAllBytes();
        assertThat(outputs).containsEntry("operation", "GENERATE").containsEntry("pages", 1);
        assertThat(outputs.get("size")).isEqualTo((long) bytes.length);
        assertThat(text(bytes)).contains("v").contains("1 / 1");
    }

    @Test
    void operationNamesAreCaseInsensitiveAndAcceptDashes() {
        assertThat(PdfOperation.parse("extract-text")).isEqualTo(PdfOperation.EXTRACT_TEXT);
        assertThat(PdfOperation.parse(" Merge ")).isEqualTo(PdfOperation.MERGE);
        assertThatThrownBy(() -> PdfOperation.parse("split"))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageContaining("Unknown operation; known");
    }

    @Test
    void parameterErrorsAreReported() {
        assertThatThrownBy(() -> PdfAction.execute(service, params(), null))
                .hasMessageContaining("'operation' is required");
        assertThatThrownBy(() -> generate("colour", "red")).hasMessageContaining("Unknown parameter 'colour'");
        assertThatThrownBy(() -> generate("title", " ")).hasMessageContaining("'title' must not be blank");
        assertThatThrownBy(() -> generate("title", 5)).hasMessageContaining("'title' must be a string");
        assertThatThrownBy(() -> generate("pageNumbers", "maybe"))
                .hasMessageContaining("'pageNumbers' must be true or false");
        assertThatThrownBy(() -> generate("margin", "wide")).hasMessageContaining("'margin' must be a number");
        assertThatThrownBy(() -> generate("data", "text")).hasMessageContaining("'data' must be a map");
        assertThatThrownBy(() -> generate("pageSize", "B7")).hasMessageContaining("Unknown page size");
        assertThatThrownBy(() -> generate("fileName", "../x.pdf")).hasMessageContaining("without a path");
        assertThatThrownBy(() -> generate("fileName", "a\\x.pdf")).hasMessageContaining("without a path");
        assertThatThrownBy(() -> generate("resultVariable", "r")).hasMessageContaining("needs a process activity");
    }

    @Test
    void extractAcceptsBytesStreamsAndRejectsOtherTypes() {
        byte[] pdf = read((FileValue) generate().get("document"));

        Map<String, Object> fromBytes =
                PdfAction.execute(service, params("operation", "EXTRACT_TEXT", "document", pdf), null);
        Map<String, Object> fromStream = PdfAction.execute(
                service,
                params(
                        "operation",
                        "EXTRACT_TEXT",
                        "document",
                        new ByteArrayInputStream(pdf),
                        "startPage",
                        "1",
                        "endPage",
                        1),
                null);

        assertThat((String) fromBytes.get("text")).contains("v");
        assertThat((String) fromStream.get("text")).contains("v");
        assertThat(fromBytes).containsEntry("pages", 1);
        assertThatThrownBy(() -> PdfAction.execute(service, params("operation", "EXTRACT_TEXT"), null))
                .hasMessageContaining("'document' is required");
        assertThatThrownBy(() ->
                        PdfAction.execute(service, params("operation", "EXTRACT_TEXT", "document", "path.pdf"), null))
                .hasMessageContaining("unsupported type java.lang.String");
        assertThatThrownBy(() -> PdfAction.execute(
                        service, params("operation", "EXTRACT_TEXT", "document", pdf, "startPage", "x"), null))
                .hasMessageContaining("'startPage' must be an integer");
    }

    @Test
    void mergeNeedsExactlyOneSourceOfDocuments() {
        byte[] pdf = read((FileValue) generate().get("document"));

        Map<String, Object> merged =
                PdfAction.execute(service, params("operation", "MERGE", "documents", List.of(pdf, pdf)), null);

        assertThat(merged).containsEntry("pages", 2);
        assertThat(((FileValue) merged.get("document")).getFilename()).isEqualTo("merged.pdf");
        assertThatThrownBy(() -> PdfAction.execute(service, params("operation", "MERGE"), null))
                .hasMessageContaining("Exactly one of 'documents' and 'documentVariables'");
        assertThatThrownBy(() -> PdfAction.execute(
                        service,
                        params("operation", "MERGE", "documents", List.of(pdf, pdf), "documentVariables", "a,b"),
                        null))
                .hasMessageContaining("Exactly one of 'documents' and 'documentVariables'");
        assertThatThrownBy(() ->
                        PdfAction.execute(service, params("operation", "MERGE", "documentVariables", "a,b"), null))
                .hasMessageContaining("needs a process activity");
        assertThatThrownBy(
                        () -> PdfAction.execute(service, params("operation", "MERGE", "documents", "not a list"), null))
                .hasMessageContaining("must be a list of documents");
        assertThatThrownBy(() ->
                        PdfAction.execute(service, params("operation", "MERGE", "documents", List.of(pdf, 5)), null))
                .hasMessageContaining("documents[1]' has the unsupported type java.lang.Integer");
    }

    private static byte[] read(FileValue file) {
        try {
            return file.getValue().readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
