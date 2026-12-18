/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import io.github.kthoms.operaton.connector.tika.internal.Documents;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.variable.Variables;

/** Parameter handling and input reading of the operations, without an engine. */
class TikaActionTest {

    static final TikaService SERVICE = new TikaService(new TikaService.Settings(1024, 1000, 10_000, 2, 500, 1000));

    @AfterAll
    static void close() {
        SERVICE.close();
    }

    private static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return parameters;
    }

    private static final byte[] EML = Fixtures.eml("Invoice 4711", "Please find the invoice.");

    @Test
    void detectReturnsTheMediaTypeAndWhetherAParserExists() {
        Map<String, Object> outputs = TikaAction.execute(SERVICE, params("operation", "DETECT", "document", EML));

        assertThat(outputs)
                .containsEntry("operation", "DETECT")
                .containsEntry("mediaType", "message/rfc822")
                .containsEntry("supported", true)
                .hasSize(3);
        assertThat(TikaAction.execute(SERVICE, params("operation", "detect", "document", Fixtures.pngHeader())))
                .containsEntry("mediaType", "image/png")
                .containsEntry("supported", false);
    }

    @Test
    void extractTextReturnsTextMediaTypeAndTruncatedFlag() {
        Map<String, Object> outputs = TikaAction.execute(SERVICE, params("operation", "EXTRACT_TEXT", "document", EML));

        assertThat(outputs)
                .containsEntry("text", "Please find the invoice.")
                .containsEntry("mediaType", "message/rfc822")
                .containsEntry("truncated", false)
                .containsEntry("skippedEmbedded", "")
                .hasSize(5);
    }

    @Test
    void extractTextTakesMaxCharsAndTruncateAsStringsFromLiteralInputParameters() {
        Map<String, Object> outputs = TikaAction.execute(
                SERVICE, params("operation", "extract-text", "document", EML, "maxChars", " 6 ", "truncate", "TRUE"));

        assertThat(outputs).containsEntry("text", "Please").containsEntry("truncated", true);
    }

    @Test
    void extractMetadataReturnsTheMapAndTheMediaType() {
        Map<String, Object> outputs =
                TikaAction.execute(SERVICE, params("operation", "EXTRACT_METADATA", "document", EML));

        assertThat(outputs)
                .containsEntry("mediaType", "message/rfc822")
                .containsEntry("skippedEmbedded", "")
                .hasSize(4);
        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) outputs.get("metadata");
        assertThat(metadata).containsEntry("dc:title", "Invoice 4711");
    }

    @Test
    void detectLanguageTakesATextOrADocumentButNotBoth() {
        String german = "Der schnelle braune Fuchs springt über den faulen Hund und läuft durch den Wald.";

        Map<String, Object> byText =
                TikaAction.execute(SERVICE, params("operation", "DETECT_LANGUAGE", "text", german));
        assertThat(byText)
                .containsEntry("language", "de")
                .containsEntry("confidence", "HIGH")
                .containsKey("score")
                .hasSize(4);

        Map<String, Object> byDocument = TikaAction.execute(
                SERVICE, params("operation", "DETECT_LANGUAGE", "document", Fixtures.eml("Rechnung", german)));
        assertThat(byDocument).containsEntry("language", "de");

        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "DETECT_LANGUAGE", "text", german, "document", EML)))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("Exactly one of 'text' and 'document' is required for DETECT_LANGUAGE");
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "DETECT_LANGUAGE")))
                .hasMessage("Exactly one of 'text' and 'document' is required for DETECT_LANGUAGE");
    }

    @Test
    void aBlankTextToDetectTheLanguageOfIsUndeterminedNotAnError() {
        assertThat(TikaAction.execute(SERVICE, params("operation", "DETECT_LANGUAGE", "text", "  \n")))
                .containsEntry("language", "und")
                .containsEntry("confidence", "NONE")
                .containsEntry("score", 0.0);
    }

    @Test
    void aFileNameOrPasswordWithATextIsRejectedBecauseTheyBelongToADocument() {
        for (String name : new String[] {"fileName", "password"}) {
            assertThatThrownBy(() -> TikaAction.execute(
                            SERVICE, params("operation", "DETECT_LANGUAGE", "text", "some text", name, "x")))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("Parameter '" + name + "' belongs to a 'document' and is not used with 'text'");
        }
    }

    @Test
    void theVariableParametersNeedAProcessActivityAndBelongToTheirOperation() {
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_TEXT", "document", EML, "textVariable", "t")))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("'textVariable' needs a process activity to store the variable in");
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_METADATA", "document", EML, "metadataVariable", "m")))
                .hasMessage("'metadataVariable' needs a process activity to store the variable in");
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_METADATA", "document", EML, "textVariable", "t")))
                .hasMessageContaining("Parameter 'textVariable' is not used by the operation EXTRACT_METADATA");
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_TEXT", "document", EML, "textVariable", " ")))
                .hasMessage("Parameter 'textVariable' must not be blank");
    }

    @Test
    void theConnectorRefusesATextOverTheStringVariableLimitUnlessAVariableIsNamed() {
        String text = "x".repeat(21);
        Map<String, Object> parameters = params("operation", "EXTRACT_TEXT", "document", text.getBytes());

        // exactly the limit passes, one character more fails and names the way out
        assertThat(TikaAction.execute(
                        SERVICE,
                        params(
                                "operation",
                                "EXTRACT_TEXT",
                                "document",
                                "x".repeat(20).getBytes()),
                        null,
                        20,
                        TikaAction.Surface.CONNECTOR))
                .containsEntry("text", "x".repeat(20));
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, parameters, null, 20, TikaAction.Surface.CONNECTOR))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("The text of 'document' has 21 characters, more than the string-variable-limit of 20"
                        + " that a string variable of the process can hold: name a variable to store it in with the"
                        + " parameter textVariable, or lower the text with maxChars and truncate=true");
        // the delegate converts every output itself and does not refuse
        assertThat(TikaAction.execute(SERVICE, parameters, null, 20, TikaAction.Surface.DELEGATE))
                .containsEntry("text", text);
        // a text the call truncated to the limit is fine for the connector
        assertThat(TikaAction.execute(
                        SERVICE,
                        params(
                                "operation",
                                "EXTRACT_TEXT",
                                "document",
                                text.getBytes(),
                                "maxChars",
                                20,
                                "truncate",
                                true),
                        null,
                        20,
                        TikaAction.Surface.CONNECTOR))
                .containsEntry("text", "x".repeat(20))
                .containsEntry("truncated", true);
    }

    @Test
    void theTextOfDetectLanguageMustBeAString() {
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "DETECT_LANGUAGE", "text", 42)))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("Parameter 'text' must be a string, got java.lang.Integer");
    }

    @Test
    void aFileVariableNameIsTheHintAndTheFileNameParameterOverridesIt() {
        byte[] csv = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);
        var file = Variables.fileValue("data.csv").file(csv).create();

        assertThat(TikaAction.execute(SERVICE, params("operation", "DETECT", "document", file)))
                .containsEntry("mediaType", "text/csv");
        assertThat(TikaAction.execute(SERVICE, params("operation", "DETECT", "document", file, "fileName", "x.txt")))
                .containsEntry("mediaType", "text/plain");
        assertThat(TikaAction.execute(SERVICE, params("operation", "DETECT", "document", csv, "fileName", "x.csv")))
                .containsEntry("mediaType", "text/csv");
    }

    @Test
    void theDocumentCanBeAByteArrayAStreamATypedValueOrAFileValue() {
        var typed = Variables.byteArrayValue(EML);
        var file = Variables.fileValue("mail.eml").file(EML).create();

        for (Object document : new Object[] {EML, new ByteArrayInputStream(EML), typed, file}) {
            assertThat(TikaAction.execute(SERVICE, params("operation", "EXTRACT_TEXT", "document", document)))
                    .as(document.getClass().getSimpleName())
                    .containsEntry("text", "Please find the invoice.");
        }
    }

    @Test
    void aDocumentOfExactlyTheSizeLimitIsReadAndOneByteMoreIsRefusedForEveryInputKind() {
        byte[] atLimit = "x".repeat(1024).getBytes(StandardCharsets.US_ASCII);
        byte[] over = "x".repeat(1025).getBytes(StandardCharsets.US_ASCII);

        assertThat(TikaAction.execute(SERVICE, params("operation", "DETECT", "document", atLimit)))
                .containsEntry("mediaType", "text/plain");
        assertThat(TikaAction.execute(
                        SERVICE, params("operation", "DETECT", "document", new ByteArrayInputStream(atLimit))))
                .containsEntry("mediaType", "text/plain");

        for (Object document : new Object[] {
            over,
            new ByteArrayInputStream(over),
            Variables.fileValue("f.txt").file(over).create()
        }) {
            assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "DETECT", "document", document)))
                    .as(document.getClass().getSimpleName())
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("'document' is larger than the limit of 1024 bytes (max-document-size)");
        }
    }

    @Test
    void theDocumentReaderTakesOnlyALimitThatAByteArrayCanHold() {
        long largest = TikaService.Settings.MAX_DOCUMENT_BYTES_LIMIT;
        byte[] small = {'a', 'b'};

        // at the largest limit a short stream is still read whole, never cut
        assertThat(Documents.read("document", new ByteArrayInputStream(small), largest)
                        .bytes())
                .isEqualTo(small);
        assertThatThrownBy(() -> Documents.read("document", new ByteArrayInputStream(small), largest + 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("limit must be between 1 and " + largest);
        assertThatThrownBy(() -> Documents.read("document", small, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMissingNullOrWronglyTypedDocumentFails() {
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "DETECT")))
                .hasMessage("Parameter 'document' is required");
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "DETECT", "document", null)))
                .hasMessage("Parameter 'document' is required");
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "DETECT", "document", 42)))
                .hasMessage("'document' has the unsupported type java.lang.Integer: pass a file variable or a byte"
                        + " array");
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "DETECT", "document", Variables.byteArrayValue(null))))
                .hasMessage("'document' is null: pass a file variable or a byte array");
    }

    @Test
    void anUnknownParameterIsRejectedWithTheKnownNames() {
        assertThatThrownBy(() ->
                        TikaAction.execute(SERVICE, params("operation", "DETECT", "document", EML, "dokument", EML)))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("Unknown parameter 'dokument' for the tika connector; known: " + TikaAction.PARAMETERS);
    }

    @Test
    void aParameterOfAnotherOperationIsRejected() {
        assertThatThrownBy(() ->
                        TikaAction.execute(SERVICE, params("operation", "DETECT", "document", EML, "truncate", true)))
                .hasMessage("Parameter 'truncate' is not used by the operation DETECT; it takes: [operation, document,"
                        + " fileName]");
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_METADATA", "document", EML, "maxChars", 5)))
                .hasMessageContaining("Parameter 'maxChars' is not used by the operation EXTRACT_METADATA");
        assertThatThrownBy(() ->
                        TikaAction.execute(SERVICE, params("operation", "EXTRACT_TEXT", "document", EML, "text", "x")))
                .hasMessageContaining("Parameter 'text' is not used by the operation EXTRACT_TEXT");
    }

    @Test
    void theOperationIsRequiredAndMustBeKnown() {
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("document", EML)))
                .hasMessage("Parameter 'operation' is required");
        assertThatThrownBy(() -> TikaAction.execute(SERVICE, params("operation", "OCR", "document", EML)))
                .hasMessage("Unknown operation; known: [DETECT, EXTRACT_TEXT, EXTRACT_METADATA, DETECT_LANGUAGE]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "maybe", "1"})
    void truncateMustBeTrueOrFalse(String value) {
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_TEXT", "document", EML, "truncate", value)))
                .isInstanceOf(TikaOperationException.class);
    }

    @Test
    void maxCharsMustBeAnInteger() {
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_TEXT", "document", EML, "maxChars", "many")))
                .hasMessage("Parameter 'maxChars' must be an integer");
    }

    @Test
    void aBlankFileNameOrPasswordIsRejected() {
        assertThatThrownBy(() ->
                        TikaAction.execute(SERVICE, params("operation", "DETECT", "document", EML, "fileName", " ")))
                .hasMessage("Parameter 'fileName' must not be blank");
        assertThatThrownBy(() -> TikaAction.execute(
                        SERVICE, params("operation", "EXTRACT_TEXT", "document", EML, "password", "")))
                .hasMessage("Parameter 'password' must not be blank");
    }

    @Test
    void thePasswordOpensAnEncryptedDocument() {
        byte[] encrypted = Fixtures.encryptedDocx(Fixtures.PASSWORD, "Top secret");

        try (TikaService service = new TikaService(TikaService.Settings.defaults())) {
            assertThat(TikaAction.execute(
                            service,
                            params("operation", "EXTRACT_TEXT", "document", encrypted, "password", Fixtures.PASSWORD)))
                    .containsEntry("text", "Top secret");
        }
        assertThat(List.copyOf(TikaAction.PARAMETERS))
                .containsExactly(
                        "operation",
                        "document",
                        "fileName",
                        "password",
                        "maxChars",
                        "truncate",
                        "text",
                        "textVariable",
                        "metadataVariable");
    }
}
