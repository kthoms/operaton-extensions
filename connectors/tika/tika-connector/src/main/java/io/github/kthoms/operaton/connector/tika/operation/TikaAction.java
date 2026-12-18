/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.operation;

import io.github.kthoms.operaton.connector.tika.document.TikaOperationException;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import io.github.kthoms.operaton.connector.tika.internal.Documents;
import io.github.kthoms.operaton.connector.tika.internal.LongText;
import io.github.kthoms.operaton.connector.tika.internal.Outputs;
import io.github.kthoms.operaton.connector.tika.internal.Values;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Executes one operation from its parameters; shared by the {@code tika} connector and the {@code tika} delegate.
 *
 * <p>Parameters by operation (all strings may come from literal BPMN input parameters):
 *
 * <ul>
 *   <li>all: {@value #OPERATION} (required)
 *   <li>{@code DETECT}: {@value #DOCUMENT} (required); {@value #FILE_NAME}
 *   <li>{@code EXTRACT_TEXT}: {@value #DOCUMENT} (required); {@value #FILE_NAME}; {@value #PASSWORD};
 *       {@value #MAX_CHARS}; {@value #TRUNCATE}; {@value #TEXT_VARIABLE}
 *   <li>{@code EXTRACT_METADATA}: {@value #DOCUMENT} (required); {@value #FILE_NAME}; {@value #PASSWORD};
 *       {@value #METADATA_VARIABLE}
 *   <li>{@code DETECT_LANGUAGE}: exactly one of {@value #TEXT} (alone) and {@value #DOCUMENT} (with
 *       {@value #FILE_NAME} and {@value #PASSWORD})
 * </ul>
 *
 * <p>{@value #TEXT_VARIABLE} and {@value #METADATA_VARIABLE} name a process variable of the calling activity's scope
 * that the operation sets (like the {@code resultVariable} of the data-transform connector), through the same
 * conversion the delegate applies to its outputs ({@link Outputs}): a text longer than the string-variable-limit and the
 * metadata map become JSON object values. They are the way for the {@code tika} connector to store a long text,
 * because the output mapping of a connector reads its response as plain values (see {@link Surface}).
 *
 * <p>{@value #DOCUMENT} takes a file variable, a byte array or a stream; the name of a file variable is used as the
 * file name hint of the media type detection unless {@value #FILE_NAME} is given.
 *
 * <p>Outputs (every output also carries {@code operation}): {@code DETECT}: {@code mediaType}, {@code supported}
 * (whether a parser for the type is on the class path); {@code EXTRACT_TEXT}: {@code text}, {@code mediaType},
 * {@code truncated}, {@code skippedEmbedded} (the embedded documents left out for lack of a parser, as
 * {@code mediaType=count} entries, empty when none; also for {@code EXTRACT_METADATA}); {@code EXTRACT_METADATA}: {@code metadata} (a sorted map of field name to a string or a list of
 * strings), {@code mediaType}; {@code DETECT_LANGUAGE}: {@code language} (ISO 639-1, or {@code und}),
 * {@code confidence}, {@code score}. Stateless apart from the thread-safe service.
 */
public final class TikaAction {

    public static final String OPERATION = "operation";
    public static final String DOCUMENT = "document";
    public static final String FILE_NAME = "fileName";
    public static final String PASSWORD = "password";
    public static final String MAX_CHARS = "maxChars";
    public static final String TRUNCATE = "truncate";
    public static final String TEXT = "text";
    public static final String TEXT_VARIABLE = "textVariable";
    public static final String METADATA_VARIABLE = "metadataVariable";

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION, DOCUMENT, FILE_NAME, PASSWORD, MAX_CHARS, TRUNCATE, TEXT, TEXT_VARIABLE, METADATA_VARIABLE);

    /** Who receives the outputs. */
    public enum Surface {
        /**
         * The {@code tika} connector: its outputs are read by an output parameter mapping as plain values, which an
         * engine stores as string variables, so a text longer than the string-variable-limit is refused unless
         * {@code textVariable} names the variable to store it in.
         */
        CONNECTOR,
        /** The {@code tika} delegate, which converts every output itself. */
        DELEGATE
    }

    private TikaAction() {}

    /**
     * Runs the operation without a process activity: {@value #TEXT_VARIABLE} and {@value #METADATA_VARIABLE} fail.
     *
     * @throws TikaOperationException for an unknown parameter, invalid input or a failing operation
     */
    public static Map<String, Object> execute(TikaService service, Map<String, Object> parameters) {
        return execute(service, parameters, null, LongText.DEFAULT_STRING_VARIABLE_LIMIT, Surface.DELEGATE);
    }

    /**
     * Runs the operation.
     *
     * @param execution the calling activity's execution; {@code null} when there is none, which makes
     *     {@value #TEXT_VARIABLE} and {@value #METADATA_VARIABLE} fail
     * @param stringVariableLimit the longest text stored as a string variable, see {@link LongText#checkLimit}
     * @throws TikaOperationException for an unknown parameter, invalid input, a failing operation or, for the
     *     {@link Surface#CONNECTOR}, a text over {@code stringVariableLimit} without {@value #TEXT_VARIABLE}
     */
    public static Map<String, Object> execute(
            TikaService service,
            Map<String, Object> parameters,
            DelegateExecution execution,
            int stringVariableLimit,
            Surface surface) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new TikaOperationException(
                        "Unknown parameter '%s' for the tika connector; known: %s".formatted(name, PARAMETERS));
            }
        }
        TikaOperation operation = TikaOperation.parse(Values.requireString(parameters, OPERATION));
        rejectParametersOfOtherOperations(operation, parameters);
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        switch (operation) {
            case DETECT -> detect(service, parameters, outputs);
            case EXTRACT_TEXT -> extractText(service, parameters, outputs);
            case EXTRACT_METADATA -> extractMetadata(service, parameters, outputs);
            case DETECT_LANGUAGE -> detectLanguage(service, parameters, outputs);
        }
        store(parameters, TEXT_VARIABLE, outputs.get("text"), execution, stringVariableLimit);
        store(parameters, METADATA_VARIABLE, outputs.get("metadata"), execution, stringVariableLimit);
        if (surface == Surface.CONNECTOR
                && parameters.get(TEXT_VARIABLE) == null
                && outputs.get("text") instanceof String text
                && text.length() > stringVariableLimit) {
            throw new TikaOperationException(("The text of 'document' has %d characters, more than the"
                            + " string-variable-limit of %d that a string variable of the process can hold: name a"
                            + " variable to store it in with the parameter textVariable, or lower the text with maxChars"
                            + " and truncate=true")
                    .formatted(text.length(), stringVariableLimit));
        }
        return outputs;
    }

    /** Sets the variable named by the parameter, if any, to the output through {@link Outputs}. */
    private static void store(
            Map<String, Object> parameters,
            String parameter,
            Object output,
            DelegateExecution execution,
            int stringVariableLimit) {
        String variable = Values.string(parameters, parameter);
        if (variable == null) {
            return;
        }
        if (execution == null) {
            throw new TikaOperationException(
                    "'%s' needs a process activity to store the variable in".formatted(parameter));
        }
        execution.setVariable(
                variable, Outputs.value(output, stringVariableLimit, Context.getProcessEngineConfiguration()));
    }

    private static void rejectParametersOfOtherOperations(TikaOperation operation, Map<String, Object> parameters) {
        List<String> accepted = switch (operation) {
            case DETECT -> List.of(OPERATION, DOCUMENT, FILE_NAME);
            case EXTRACT_TEXT -> List.of(OPERATION, DOCUMENT, FILE_NAME, PASSWORD, MAX_CHARS, TRUNCATE, TEXT_VARIABLE);
            case EXTRACT_METADATA -> List.of(OPERATION, DOCUMENT, FILE_NAME, PASSWORD, METADATA_VARIABLE);
            case DETECT_LANGUAGE -> List.of(OPERATION, DOCUMENT, FILE_NAME, PASSWORD, TEXT);
        };
        for (String name : parameters.keySet()) {
            if (!accepted.contains(name)) {
                throw new TikaOperationException("Parameter '%s' is not used by the operation %s; it takes: %s"
                        .formatted(name, operation, accepted));
            }
        }
    }

    private static Documents.Content document(TikaService service, Map<String, Object> parameters) {
        if (parameters.get(DOCUMENT) == null) {
            throw new TikaOperationException("Parameter 'document' is required");
        }
        return Documents.read(
                DOCUMENT, parameters.get(DOCUMENT), service.settings().maxDocumentBytes());
    }

    private static String fileName(Map<String, Object> parameters, Documents.Content content) {
        String given = Values.string(parameters, FILE_NAME);
        return given != null ? given : content.fileName();
    }

    private static void detect(TikaService service, Map<String, Object> parameters, Map<String, Object> outputs) {
        Documents.Content content = document(service, parameters);
        String mediaType = service.detect(content.bytes(), fileName(parameters, content));
        outputs.put("mediaType", mediaType);
        outputs.put("supported", service.supports(mediaType));
    }

    private static void extractText(TikaService service, Map<String, Object> parameters, Map<String, Object> outputs) {
        Documents.Content content = document(service, parameters);
        Boolean truncate = Values.bool(parameters, TRUNCATE);
        TikaService.ExtractedText extracted = service.extractText(
                content.bytes(),
                fileName(parameters, content),
                Values.string(parameters, PASSWORD),
                Values.integer(parameters, MAX_CHARS),
                truncate != null && truncate);
        outputs.put("text", extracted.text());
        outputs.put("mediaType", extracted.mediaType());
        outputs.put("truncated", extracted.truncated());
        outputs.put("skippedEmbedded", extracted.skippedEmbedded());
    }

    private static void extractMetadata(
            TikaService service, Map<String, Object> parameters, Map<String, Object> outputs) {
        Documents.Content content = document(service, parameters);
        TikaService.ExtractedMetadata extracted = service.extractMetadata(
                content.bytes(), fileName(parameters, content), Values.string(parameters, PASSWORD));
        outputs.put("metadata", extracted.metadata());
        outputs.put("mediaType", extracted.mediaType());
        outputs.put("skippedEmbedded", extracted.skippedEmbedded());
    }

    private static void detectLanguage(
            TikaService service, Map<String, Object> parameters, Map<String, Object> outputs) {
        boolean byText = parameters.get(TEXT) != null;
        boolean byDocument = parameters.get(DOCUMENT) != null;
        if (byText == byDocument) {
            throw new TikaOperationException("Exactly one of 'text' and 'document' is required for DETECT_LANGUAGE");
        }
        TikaService.Language language;
        if (byText) {
            for (String name : List.of(FILE_NAME, PASSWORD)) {
                if (parameters.get(name) != null) {
                    throw new TikaOperationException(
                            "Parameter '%s' belongs to a 'document' and is not used with 'text'".formatted(name));
                }
            }
            if (!(parameters.get(TEXT) instanceof CharSequence text)) {
                throw new TikaOperationException("Parameter 'text' must be a string, got %s"
                        .formatted(parameters.get(TEXT).getClass().getName()));
            }
            language = service.detectLanguage(text.toString());
        } else {
            Documents.Content content = document(service, parameters);
            language = service.detectLanguage(
                    content.bytes(), fileName(parameters, content), Values.string(parameters, PASSWORD));
        }
        outputs.put("language", language.language());
        outputs.put("confidence", language.confidence());
        outputs.put("score", language.score());
    }
}
