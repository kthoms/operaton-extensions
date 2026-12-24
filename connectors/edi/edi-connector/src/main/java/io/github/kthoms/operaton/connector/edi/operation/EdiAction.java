/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.operation;

import io.github.kthoms.operaton.connector.edi.internal.Documents;
import io.github.kthoms.operaton.connector.edi.internal.Values;
import io.github.kthoms.operaton.connector.edi.message.EdiDataException;
import io.github.kthoms.operaton.connector.edi.message.EdiOperationException;
import io.github.kthoms.operaton.connector.edi.message.EdiService;
import io.github.kthoms.operaton.connector.edi.message.Model;
import io.github.kthoms.operaton.connector.edi.message.Violation;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Executes one operation from its parameters; shared by the {@code edi} connector and the {@code edi} delegate. A
 * parameter that does not apply to the operation fails the task instead of being ignored, and so does an unknown one
 * given to the connector. The delegate cannot tell an unknown input parameter from any other local variable of the
 * activity: it reads only the names in {@link #PARAMETERS}.
 *
 * <p>Parameters (strings may come from literal BPMN input parameters):
 *
 * <ul>
 *   <li>all: {@value #OPERATION} ({@code PARSE}, {@code WRITE}, {@code VALIDATE} or {@code ACKNOWLEDGE}, required);
 *       {@value #BPMN_ERROR_CODE} (optional: a failure caused by the <em>data</em> throws a BPMN error with this code
 *       instead of failing the job)
 *   <li>{@code PARSE}, {@code VALIDATE}, {@code ACKNOWLEDGE}: {@value #DOCUMENT} (a file variable, string, byte array
 *       or stream) or {@value #DOCUMENT_VARIABLE} (the name of a process variable that holds it), exactly one
 *   <li>all: {@value #ENCODING} (default {@code UTF-8}; use {@code ISO-8859-1}
 *       for UNOC), {@value #SCHEMA} (optional: a StAEDI schema, applied to every transaction of the document)
 *   <li>{@code PARSE}, {@code VALIDATE}, {@code ACKNOWLEDGE}: {@value #VALIDATE_CONTROL_CODES} (default {@code true})
 *   <li>{@code PARSE}: {@value #STRICT} (default {@code true}: a document with problems fails; {@code false}: the
 *       problems are in the outputs)
 *   <li>{@code VALIDATE}: {@value #FAIL_ON_INVALID} (default {@code false}: the result says {@code valid=false};
 *       {@code true}: an invalid document fails the task)
 *   <li>{@code WRITE}: {@value #INTERCHANGE} (a map) or {@value #INTERCHANGES} (a list of maps), exactly one; see
 *       {@link Model}; {@value #FILE_NAME}, {@value #RESULT_VARIABLE}
 *   <li>{@code ACKNOWLEDGE}: {@value #CONTROL_NUMBER} (required: the control number of the acknowledgement
 *       interchange), {@value #CREATION_DATE_TIME} (a {@code LocalDateTime} or ISO string without zone; default now,
 *       UTC), {@value #FILE_NAME}, {@value #RESULT_VARIABLE}
 * </ul>
 *
 * <p>Outputs: every operation: {@code operation}, {@code valid} and {@code errorCount} for the operations that
 * validate. {@code PARSE}: {@code interchanges}, {@code interchange} (only when the document has exactly one, with
 * {@code standard}, {@code controlNumber}, {@code senderId} and {@code receiverId}), {@code interchangeCount},
 * {@code groupCount}, {@code transactionCount}, {@code transactionTypes}, {@code segmentCount}, {@code errors}.
 * {@code VALIDATE}: {@code valid}, {@code errorCount}, {@code errors}, {@code errorsTruncated}. {@code WRITE}:
 * {@code document} (a file value), {@code size}, {@code interchangeCount}, {@code groupCount},
 * {@code transactionCount}, {@code segmentCount}. {@code ACKNOWLEDGE}: {@code document}, {@code size},
 * {@code acknowledgementType} ({@code 997} or {@code CONTRL}), {@code accepted}, {@code acknowledgement},
 * {@code controlNumber}. An error is a map with {@code category}, {@code code}, {@code scope} and the place
 * ({@code segmentTag}, {@code segmentPosition}, {@code elementPosition}, ...), never a value.
 *
 * <p>Errors: a call that is wrong (unknown or missing parameter) always fails the job. A failure caused by the data is
 * an {@link EdiDataException}: it fails the job too, unless {@value #BPMN_ERROR_CODE} is set, which turns it into a
 * {@link BpmnError} with that code. Messages name places and never contain values. Stateless apart from the
 * thread-safe service.
 */
public final class EdiAction {

    public static final String OPERATION = "operation";
    public static final String BPMN_ERROR_CODE = "bpmnErrorCode";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENT_VARIABLE = "documentVariable";
    public static final String ENCODING = "encoding";
    public static final String SCHEMA = "schema";
    public static final String VALIDATE_CONTROL_CODES = "validateControlCodes";
    public static final String STRICT = "strict";
    public static final String FAIL_ON_INVALID = "failOnInvalid";
    public static final String INTERCHANGE = "interchange";
    public static final String INTERCHANGES = "interchanges";
    public static final String CONTROL_NUMBER = "controlNumber";
    public static final String CREATION_DATE_TIME = "creationDateTime";
    public static final String FILE_NAME = "fileName";
    public static final String RESULT_VARIABLE = "resultVariable";

    /** The longest {@code fileName}, the usual limit of a file name component. */
    static final int MAX_FILE_NAME_LENGTH = 255;

    private static final Set<String> COMMON = Set.of(OPERATION, BPMN_ERROR_CODE, ENCODING, SCHEMA);
    private static final Set<String> READ = Set.of(DOCUMENT, DOCUMENT_VARIABLE, VALIDATE_CONTROL_CODES);

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            BPMN_ERROR_CODE,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            ENCODING,
            SCHEMA,
            VALIDATE_CONTROL_CODES,
            STRICT,
            FAIL_ON_INVALID,
            INTERCHANGE,
            INTERCHANGES,
            CONTROL_NUMBER,
            CREATION_DATE_TIME,
            FILE_NAME,
            RESULT_VARIABLE);

    private EdiAction() {}

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes
     *     {@code documentVariable} and {@code resultVariable} fail
     * @throws EdiOperationException for an unknown or inapplicable parameter or a failing operation
     * @throws EdiDataException when the data is invalid and no {@code bpmnErrorCode} is given
     * @throws BpmnError when the data is invalid and {@code bpmnErrorCode} is given
     */
    public static Map<String, Object> execute(EdiService service, Map<String, Object> parameters, VariableScope scope) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new EdiOperationException(
                        "Unknown parameter '%s' for the edi connector; known: %s".formatted(name, PARAMETERS));
            }
        }
        EdiOperation operation = EdiOperation.parse(Values.requireString(parameters, OPERATION));
        Set<String> allowed = allowed(operation);
        for (String name : parameters.keySet()) {
            if (!allowed.contains(name)) {
                throw new EdiOperationException(
                        "Parameter '%s' does not apply to the operation %s".formatted(name, operation));
            }
        }
        String errorCode = Values.string(parameters, BPMN_ERROR_CODE);
        Charset charset = charset(parameters);
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        try {
            switch (operation) {
                case PARSE -> parse(service, parameters, scope, charset, outputs);
                case VALIDATE -> validate(service, parameters, scope, charset, outputs);
                case WRITE -> write(service, parameters, scope, charset, outputs);
                case ACKNOWLEDGE -> acknowledge(service, parameters, scope, charset, outputs);
            }
        } catch (EdiDataException e) {
            if (errorCode == null) {
                throw e;
            }
            throw new BpmnError(errorCode, e.getMessage(), e);
        }
        return outputs;
    }

    private static Set<String> allowed(EdiOperation operation) {
        Set<String> allowed = new java.util.HashSet<>(COMMON);
        switch (operation) {
            case PARSE -> {
                allowed.addAll(READ);
                allowed.add(STRICT);
            }
            case VALIDATE -> {
                allowed.addAll(READ);
                allowed.add(FAIL_ON_INVALID);
            }
            case WRITE -> allowed.addAll(Set.of(INTERCHANGE, INTERCHANGES, FILE_NAME, RESULT_VARIABLE));
            case ACKNOWLEDGE -> {
                allowed.addAll(READ);
                allowed.addAll(Set.of(CONTROL_NUMBER, CREATION_DATE_TIME, FILE_NAME, RESULT_VARIABLE));
            }
        }
        return allowed;
    }

    private static Charset charset(Map<String, Object> parameters) {
        String name = Values.string(parameters, ENCODING);
        if (name == null) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(name.trim());
        } catch (IllegalArgumentException e) {
            throw EdiOperationException.libraryFailure("Parameter 'encoding' names no known charset", e);
        }
    }

    private static void parse(
            EdiService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Charset charset,
            Map<String, Object> out) {
        byte[] document = document(service, parameters, scope, charset);
        boolean strict = flag(parameters, STRICT, true);
        EdiService.Parsed parsed = service.parse(
                document,
                charset,
                schema(service, parameters, charset),
                flag(parameters, VALIDATE_CONTROL_CODES, true),
                strict);
        out.putAll(EdiService.summarize(parsed.interchanges()));
        out.put("segmentCount", parsed.segmentCount());
        out.put("interchanges", parsed.interchanges());
        if (parsed.interchanges().size() == 1) {
            Map<String, Object> interchange = parsed.interchanges().get(0);
            out.put("interchange", interchange);
            out.put("standard", interchange.get("standard"));
            out.put("controlNumber", interchange.get("controlNumber"));
            out.put("senderId", party(interchange, "sender"));
            out.put("receiverId", party(interchange, "receiver"));
        }
        report(parsed.report(), out);
    }

    private static void validate(
            EdiService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Charset charset,
            Map<String, Object> out) {
        byte[] document = document(service, parameters, scope, charset);
        EdiService.Report report = service.validate(
                document,
                charset,
                schema(service, parameters, charset),
                flag(parameters, VALIDATE_CONTROL_CODES, true));
        report(report, out);
        out.put("errorsTruncated", report.truncated());
        if (!report.valid() && flag(parameters, FAIL_ON_INVALID, false)) {
            Violation first = report.errors().get(0);
            throw new EdiDataException("The document has %d validation error%s; first: %s"
                    .formatted(report.errorCount(), report.errorCount() == 1 ? "" : "s", first.describe()));
        }
    }

    private static void write(
            EdiService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Charset charset,
            Map<String, Object> out) {
        Object single = parameters.get(INTERCHANGE);
        Object many = parameters.get(INTERCHANGES);
        if ((single == null) == (many == null)) {
            throw new EdiOperationException("Exactly one of 'interchange' and 'interchanges' is required for WRITE");
        }
        List<Map<String, Object>> interchanges = new ArrayList<>();
        if (single != null) {
            interchanges.add(map(single, INTERCHANGE));
        } else {
            if (!(many instanceof List<?> list)) {
                throw new EdiOperationException("Parameter 'interchanges' must be a list of maps");
            }
            for (int i = 0; i < list.size(); i++) {
                interchanges.add(map(list.get(i), "interchanges[%d]".formatted(i)));
            }
        }
        String fileName = fileName(parameters, "interchange.edi");
        String resultVariable = resultVariable(parameters, scope);
        EdiService.Written written = service.write(interchanges, charset, schema(service, parameters, charset));
        FileValue value = file(fileName, written.document(), interchanges.get(0), charset);
        if (resultVariable != null) {
            scope.setVariable(resultVariable, value);
        }
        out.put("document", value);
        out.put("size", (long) written.document().length);
        out.put("interchangeCount", written.interchangeCount());
        out.put("groupCount", written.groupCount());
        out.put("transactionCount", written.transactionCount());
        out.put("segmentCount", written.segmentCount());
    }

    private static void acknowledge(
            EdiService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Charset charset,
            Map<String, Object> out) {
        byte[] document = document(service, parameters, scope, charset);
        String controlNumber = Values.requireString(parameters, CONTROL_NUMBER);
        String fileName = fileName(parameters, "acknowledgement.edi");
        String resultVariable = resultVariable(parameters, scope);
        EdiService.Acknowledged ack = service.acknowledge(
                document,
                charset,
                schema(service, parameters, charset),
                flag(parameters, VALIDATE_CONTROL_CODES, true),
                controlNumber,
                creation(parameters));
        FileValue value = file(
                fileName,
                ack.document(),
                Map.of("standard", "997".equals(ack.type()) ? Model.X12 : Model.EDIFACT),
                charset);
        if (resultVariable != null) {
            scope.setVariable(resultVariable, value);
        }
        out.put("document", value);
        out.put("size", (long) ack.document().length);
        out.put("acknowledgementType", ack.type());
        out.put("accepted", ack.accepted());
        out.put("controlNumber", controlNumber);
        out.put("acknowledgement", ack.summary());
    }

    // ---- helpers

    private static void report(EdiService.Report report, Map<String, Object> out) {
        out.put("valid", report.valid());
        out.put("errorCount", report.errorCount());
        List<Map<String, Object>> errors = new ArrayList<>();
        for (Violation violation : report.errors()) {
            errors.add(violation.toMap());
        }
        out.put("errors", errors);
    }

    private static String party(Map<String, Object> interchange, String key) {
        Object party = interchange.get(key);
        return party instanceof Map<?, ?> map ? String.valueOf(map.get("id")) : null;
    }

    private static byte[] document(
            EdiService service, Map<String, Object> parameters, VariableScope scope, Charset charset) {
        boolean byValue = parameters.get(DOCUMENT) != null;
        String variable = Values.string(parameters, DOCUMENT_VARIABLE);
        if (byValue == (variable != null)) {
            throw new EdiOperationException("Exactly one of 'document' and 'documentVariable' is required");
        }
        Object input;
        if (byValue) {
            input = parameters.get(DOCUMENT);
        } else {
            if (scope == null) {
                throw new EdiOperationException(
                        "'documentVariable' needs a process activity to read the variable from");
            }
            input = scope.getVariableTyped(variable, false);
            if (input == null) {
                throw new EdiOperationException("The process variable '%s' does not exist".formatted(variable));
            }
        }
        return Documents.bytes(
                byValue ? DOCUMENT : variable, input, service.settings().maxDocumentBytes(), charset);
    }

    private static byte[] schema(EdiService service, Map<String, Object> parameters, Charset charset) {
        Object schema = parameters.get(SCHEMA);
        if (schema == null) {
            return null;
        }
        return Documents.bytes(SCHEMA, schema, service.settings().maxDocumentBytes(), StandardCharsets.UTF_8);
    }

    private static boolean flag(Map<String, Object> parameters, String name, boolean fallback) {
        Boolean value = Values.bool(parameters, name);
        return value == null ? fallback : value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value, String name) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new EdiOperationException("Parameter '%s' must be a map".formatted(name));
        }
        return (Map<String, Object>) map;
    }

    private static LocalDateTime creation(Map<String, Object> parameters) {
        Object value = parameters.get(CREATION_DATE_TIME);
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime time) {
            return time;
        }
        try {
            return LocalDateTime.parse(value.toString().trim());
        } catch (DateTimeParseException e) {
            throw EdiOperationException.libraryFailure(
                    "Parameter 'creationDateTime' must be a LocalDateTime or an ISO-8601 string without zone", e);
        }
    }

    private static String resultVariable(Map<String, Object> parameters, VariableScope scope) {
        String resultVariable = Values.string(parameters, RESULT_VARIABLE);
        if (resultVariable != null && scope == null) {
            throw new EdiOperationException("'resultVariable' needs a process activity to store the variable in");
        }
        return resultVariable;
    }

    private static FileValue file(String fileName, byte[] bytes, Map<String, Object> interchange, Charset charset) {
        String mime =
                Model.X12.equals(String.valueOf(interchange.get("standard")).toUpperCase(java.util.Locale.ROOT))
                        ? "application/edi-x12"
                        : "application/edifact";
        return Variables.fileValue(fileName)
                .file(bytes)
                .mimeType(mime)
                .encoding(charset.name())
                .create();
    }

    private static String fileName(Map<String, Object> parameters, String defaultName) {
        String name = Values.string(parameters, FILE_NAME);
        if (name == null) {
            return defaultName;
        }
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            throw new EdiOperationException(
                    "Parameter 'fileName' must have 1 to %d characters".formatted(MAX_FILE_NAME_LENGTH));
        }
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            throw new EdiOperationException("Parameter 'fileName' must be a file name without a path");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new EdiOperationException("Parameter 'fileName' must not contain control characters");
        }
        return name;
    }
}
