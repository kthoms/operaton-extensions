/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.operation;

import io.github.kthoms.operaton.connector.pdf.document.PageSize;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.internal.Documents;
import io.github.kthoms.operaton.connector.pdf.internal.Values;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Executes one operation from its parameters; shared by the {@code pdf} connector and the {@code pdf} delegate.
 *
 * <p>Parameters by operation (all strings may come from literal BPMN input parameters):
 *
 * <ul>
 *   <li>all: {@value #OPERATION} (required)
 *   <li>{@code GENERATE}: {@value #TEMPLATE} (template text) or {@value #TEMPLATE_NAME} (a configured template),
 *       exactly one; {@value #DATA} (a map, default empty); {@value #TITLE}; {@value #PAGE_SIZE};
 *       {@value #MARGIN} (millimetres); {@value #PAGE_NUMBERS}; {@value #FILE_NAME} (default {@code document.pdf});
 *       {@value #RESULT_VARIABLE}
 *   <li>{@code EXTRACT_TEXT}: {@value #DOCUMENT} (required); {@value #PASSWORD}; {@value #START_PAGE};
 *       {@value #END_PAGE}; {@value #SORT_BY_POSITION}
 *   <li>{@code MERGE}: {@value #DOCUMENTS} (a list of at least two documents) or {@value #DOCUMENT_VARIABLES} (a
 *       comma-separated list or a list of the names of at least two process variables holding documents), exactly
 *       one; {@value #FILE_NAME} (default {@code merged.pdf}); {@value #RESULT_VARIABLE}
 * </ul>
 *
 * <p>Outputs: {@code GENERATE} and {@code MERGE}: {@code document} (a file value, {@code application/pdf}),
 * {@code pages}, {@code size} (bytes); {@code EXTRACT_TEXT}: {@code text}, {@code pages}. Every output also carries
 * {@code operation}. With {@value #RESULT_VARIABLE} the document is also stored as a file variable of that name in
 * the process (filename and mime type kept); an output parameter mapping {@code \${document}} alone stores only the
 * content, as a byte array variable, because expressions resolve a file value to its content. Stateless apart from
 * the thread-safe service.
 */
public final class PdfAction {

    public static final String OPERATION = "operation";
    public static final String TEMPLATE = "template";
    public static final String TEMPLATE_NAME = "templateName";
    public static final String DATA = "data";
    public static final String TITLE = "title";
    public static final String PAGE_SIZE = "pageSize";
    public static final String MARGIN = "margin";
    public static final String PAGE_NUMBERS = "pageNumbers";
    public static final String FILE_NAME = "fileName";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENTS = "documents";
    public static final String RESULT_VARIABLE = "resultVariable";
    public static final String DOCUMENT_VARIABLES = "documentVariables";
    public static final String PASSWORD = "password";
    public static final String START_PAGE = "startPage";
    public static final String END_PAGE = "endPage";
    public static final String SORT_BY_POSITION = "sortByPosition";

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            TEMPLATE,
            TEMPLATE_NAME,
            DATA,
            TITLE,
            PAGE_SIZE,
            MARGIN,
            PAGE_NUMBERS,
            FILE_NAME,
            RESULT_VARIABLE,
            DOCUMENT,
            DOCUMENTS,
            DOCUMENT_VARIABLES,
            PASSWORD,
            START_PAGE,
            END_PAGE,
            SORT_BY_POSITION);

    private static final String PDF_MIME_TYPE = "application/pdf";

    private PdfAction() {}

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes
     *     {@code documentVariables} fail
     * @throws PdfOperationException for an unknown parameter, invalid input or a failing operation
     */
    public static Map<String, Object> execute(PdfService service, Map<String, Object> parameters, VariableScope scope) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new PdfOperationException(
                        "Unknown parameter '%s' for the pdf connector; known: %s".formatted(name, PARAMETERS));
            }
        }
        PdfOperation operation = PdfOperation.parse(Values.requireString(parameters, OPERATION));
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        switch (operation) {
            case GENERATE -> generate(service, parameters, scope, outputs);
            case EXTRACT_TEXT -> extract(service, parameters, outputs);
            case MERGE -> merge(service, parameters, scope, outputs);
        }
        return outputs;
    }

    private static void generate(
            PdfService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        Object data = parameters.get(DATA);
        if (data != null && !(data instanceof Map<?, ?>)) {
            throw new PdfOperationException("Parameter 'data' must be a map, got %s"
                    .formatted(data.getClass().getName()));
        }
        String pageSize = Values.string(parameters, PAGE_SIZE);
        @SuppressWarnings("unchecked")
        Map<String, ?> dataMap = (Map<String, ?>) data;
        PdfService.Document document = service.generate(
                Values.string(parameters, TEMPLATE),
                Values.string(parameters, TEMPLATE_NAME),
                dataMap,
                Values.string(parameters, TITLE),
                pageSize == null ? null : PageSize.parse(pageSize),
                Values.decimal(parameters, MARGIN),
                Values.bool(parameters, PAGE_NUMBERS));
        putDocument(outputs, document, fileName(parameters, "document.pdf"), parameters, scope);
    }

    private static void extract(PdfService service, Map<String, Object> parameters, Map<String, Object> outputs) {
        if (!parameters.containsKey(DOCUMENT)) {
            throw new PdfOperationException("Parameter 'document' is required for EXTRACT_TEXT");
        }
        byte[] pdf = Documents.bytes(
                DOCUMENT, parameters.get(DOCUMENT), service.settings().maxDocumentBytes());
        Boolean sort = Values.bool(parameters, SORT_BY_POSITION);
        PdfService.ExtractedText extracted = service.extractText(
                pdf,
                Values.string(parameters, PASSWORD),
                Values.integer(parameters, START_PAGE),
                Values.integer(parameters, END_PAGE),
                sort != null && sort);
        outputs.put("text", extracted.text());
        outputs.put("pages", extracted.pages());
    }

    private static void merge(
            PdfService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        long limit = service.settings().maxDocumentBytes();
        boolean byValue = parameters.get(DOCUMENTS) != null;
        boolean byName = parameters.get(DOCUMENT_VARIABLES) != null;
        if (byValue == byName) {
            throw new PdfOperationException("Exactly one of 'documents' and 'documentVariables' is required for MERGE");
        }
        List<byte[]> documents;
        if (byValue) {
            documents = Documents.allBytes(DOCUMENTS, parameters.get(DOCUMENTS), service);
        } else {
            if (scope == null) {
                throw new PdfOperationException(
                        "'documentVariables' needs a process activity to read the variables from");
            }
            documents = new ArrayList<>();
            List<String> names = variableNames(parameters.get(DOCUMENT_VARIABLES));
            service.checkMergeCount(names.size());
            long total = 0;
            for (String name : names) {
                byte[] bytes = Documents.bytes(name, scope.getVariableTyped(name), limit);
                total += bytes.length;
                service.checkMergeBytes(total);
                documents.add(bytes);
            }
        }
        putDocument(outputs, service.merge(documents), fileName(parameters, "merged.pdf"), parameters, scope);
    }

    private static List<String> variableNames(Object value) {
        List<String> names = new ArrayList<>();
        if (value instanceof CharSequence text) {
            for (String name : text.toString().split(",")) {
                names.add(name.trim());
            }
        } else if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                names.add(String.valueOf(item).trim());
            }
        } else {
            throw new PdfOperationException(
                    "Parameter 'documentVariables' must be a comma-separated string or a list, got %s"
                            .formatted(value.getClass().getName()));
        }
        for (String name : names) {
            if (name.isEmpty()) {
                throw new PdfOperationException("Parameter 'documentVariables' contains an empty variable name");
            }
        }
        return names;
    }

    private static String fileName(Map<String, Object> parameters, String fallback) {
        String name = Values.string(parameters, FILE_NAME);
        if (name == null) {
            return fallback;
        }
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            throw new PdfOperationException("Parameter 'fileName' must be a file name without a path");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new PdfOperationException("Parameter 'fileName' must not contain control characters");
        }
        return name;
    }

    private static void putDocument(
            Map<String, Object> outputs,
            PdfService.Document document,
            String fileName,
            Map<String, Object> parameters,
            VariableScope scope) {
        FileValue file = Variables.fileValue(fileName)
                .file(document.bytes())
                .mimeType(PDF_MIME_TYPE)
                .create();
        String resultVariable = Values.string(parameters, RESULT_VARIABLE);
        if (resultVariable != null) {
            if (scope == null) {
                throw new PdfOperationException("'resultVariable' needs a process activity to store the variable in");
            }
            scope.setVariable(resultVariable, file);
        }
        outputs.put("document", file);
        outputs.put("pages", document.pages());
        outputs.put("size", (long) document.bytes().length);
    }
}
