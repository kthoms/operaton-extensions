/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.operation;

import io.github.kthoms.operaton.connector.spreadsheet.document.ColumnType;
import io.github.kthoms.operaton.connector.spreadsheet.document.Format;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetOperationException;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import io.github.kthoms.operaton.connector.spreadsheet.internal.Documents;
import io.github.kthoms.operaton.connector.spreadsheet.internal.Values;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Executes one operation from its parameters; shared by the {@code spreadsheet} connector and the
 * {@code spreadsheet} delegate.
 *
 * <p>Parameters by operation (strings may come from literal BPMN input parameters). A parameter that does not apply to
 * the operation or to the format of the document fails the task instead of being ignored.
 *
 * <ul>
 *   <li>all: {@value #OPERATION} (required)
 *   <li>{@code READ}: {@value #DOCUMENT} (a file variable, byte array or stream) or {@value #DOCUMENT_VARIABLE}
 *       (the name of a process variable that holds the document, which keeps the file name of a file variable),
 *       exactly one; {@value #FORMAT}
 *       ({@code CSV} or {@code XLSX}; optional only when the document is a file value whose name ends in {@code .csv}
 *       or {@code .xlsx}); {@value #HAS_HEADER} (default {@code true}); {@value #HEADERS} (names of the columns when
 *       there is no header row; default A, B, C, ...); {@value #HEADER_MAPPING} (header in the file to key);
 *       {@value #COLUMN_TYPES} (header in the file to {@code STRING}, {@code INTEGER}, {@code DECIMAL},
 *       {@code DOUBLE}, {@code BOOLEAN}, {@code DATE} or {@code DATETIME}); {@value #DATE_FORMAT} (a
 *       {@code java.time} pattern for text in date columns, parsed strictly: a date that does not exist
 *       fails; default ISO-8601); {@value #LOCALE} (a language tag such as {@code de-DE}, for the month and day names
 *       of the {@value #DATE_FORMAT} pattern; default {@code en}, never the locale of the JVM);
 *       {@value #DECIMAL_SEPARATOR} ({@code .} or {@code ,}; with {@code ,} a dot is accepted only as a thousands
 *       separator in groups of three; default {@code .}); CSV only: {@value #CHARSET} (default {@code UTF-8}) and
 *       {@value #DELIMITER} (default {@code ,}); XLSX only: {@value #SHEET} (default the first sheet)
 *   <li>{@code WRITE}: {@value #ROWS} (required: a list of maps); {@value #FORMAT} (optional when {@value #FILE_NAME}
 *       ends in {@code .csv} or {@code .xlsx}); {@value #COLUMNS} (the keys to write, in order; default every key);
 *       {@value #HEADER_MAPPING} (key to header text); {@value #WRITE_HEADER} (default {@code true});
 *       {@value #FILE_NAME} (default {@code data.csv} or
 *       {@code data.xlsx}); {@value #RESULT_VARIABLE}; CSV only: {@value #CHARSET} (default {@code UTF-8}),
 *       {@value #BYTE_ORDER_MARK} (UTF-8 only, default {@code false}), {@value #DELIMITER} and
 *       {@value #ESCAPE_FORMULAS} (default {@code false}; XLSX text is never evaluated as a formula, so it needs no
 *       escaping); XLSX only:
 *       {@value #SHEET} (default {@code Sheet1})
 * </ul>
 *
 * <p>Outputs: {@code READ}: {@code rows} (a list of maps), {@code rowCount}, {@code headers} (the keys) and, for XLSX,
 * {@code sheet}; {@code WRITE}: {@code document} (a file value), {@code rowCount} and {@code size} (bytes). Every
 * output also carries {@code operation}. With {@value #RESULT_VARIABLE} the document is also stored as a file variable
 * of that name in the process (filename and mime type kept); an output mapping {@code \${document}} alone stores only
 * the content, as a byte array, because expressions resolve a file value to its content. Stateless apart from the
 * thread-safe service.
 */
public final class SpreadsheetAction {

    public static final String OPERATION = "operation";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENT_VARIABLE = "documentVariable";
    public static final String FORMAT = "format";
    public static final String HAS_HEADER = "hasHeader";
    public static final String HEADERS = "headers";
    public static final String HEADER_MAPPING = "headerMapping";
    public static final String COLUMN_TYPES = "columnTypes";
    public static final String DATE_FORMAT = "dateFormat";
    public static final String DECIMAL_SEPARATOR = "decimalSeparator";
    public static final String LOCALE = "locale";
    public static final String CHARSET = "charset";
    public static final String DELIMITER = "delimiter";
    public static final String SHEET = "sheet";
    public static final String ROWS = "rows";
    public static final String COLUMNS = "columns";
    public static final String WRITE_HEADER = "writeHeader";
    public static final String ESCAPE_FORMULAS = "escapeFormulas";
    public static final String BYTE_ORDER_MARK = "byteOrderMark";
    public static final String FILE_NAME = "fileName";
    public static final String RESULT_VARIABLE = "resultVariable";

    private static final Set<String> READ_PARAMETERS = Set.of(
            OPERATION,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            FORMAT,
            HAS_HEADER,
            HEADERS,
            HEADER_MAPPING,
            COLUMN_TYPES,
            DATE_FORMAT,
            DECIMAL_SEPARATOR,
            LOCALE,
            CHARSET,
            DELIMITER,
            SHEET);
    private static final Set<String> WRITE_PARAMETERS = Set.of(
            OPERATION,
            ROWS,
            FORMAT,
            COLUMNS,
            HEADER_MAPPING,
            WRITE_HEADER,
            ESCAPE_FORMULAS,
            FILE_NAME,
            RESULT_VARIABLE,
            CHARSET,
            BYTE_ORDER_MARK,
            DELIMITER,
            SHEET);

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            FORMAT,
            HAS_HEADER,
            HEADERS,
            HEADER_MAPPING,
            COLUMN_TYPES,
            DATE_FORMAT,
            DECIMAL_SEPARATOR,
            LOCALE,
            CHARSET,
            DELIMITER,
            SHEET,
            ROWS,
            COLUMNS,
            WRITE_HEADER,
            ESCAPE_FORMULAS,
            BYTE_ORDER_MARK,
            FILE_NAME,
            RESULT_VARIABLE);

    private static final Set<String> CSV_ONLY = Set.of(CHARSET, DELIMITER, BYTE_ORDER_MARK, ESCAPE_FORMULAS);
    private static final Set<String> XLSX_ONLY = Set.of(SHEET);

    private SpreadsheetAction() {}

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes
     *     {@code resultVariable} fail
     * @throws SpreadsheetOperationException for an unknown or inapplicable parameter, invalid input or a failing
     *     operation
     */
    public static Map<String, Object> execute(
            SpreadsheetService service, Map<String, Object> parameters, VariableScope scope) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new SpreadsheetOperationException(
                        "Unknown parameter '%s' for the spreadsheet connector; known: %s".formatted(name, PARAMETERS));
            }
        }
        SpreadsheetOperation operation = SpreadsheetOperation.parse(Values.requireString(parameters, OPERATION));
        Set<String> allowed = operation == SpreadsheetOperation.READ ? READ_PARAMETERS : WRITE_PARAMETERS;
        for (String name : parameters.keySet()) {
            if (!allowed.contains(name)) {
                throw new SpreadsheetOperationException(
                        "Parameter '%s' does not apply to the operation %s".formatted(name, operation));
            }
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        switch (operation) {
            case READ -> read(service, parameters, scope, outputs);
            case WRITE -> write(service, parameters, scope, outputs);
        }
        return outputs;
    }

    private static void read(
            SpreadsheetService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Map<String, Object> outputs) {
        boolean byValue = parameters.get(DOCUMENT) != null;
        String variable = Values.string(parameters, DOCUMENT_VARIABLE);
        if (byValue == (variable != null)) {
            throw new SpreadsheetOperationException(
                    "Exactly one of 'document' and 'documentVariable' is required for READ");
        }
        Object input;
        if (byValue) {
            input = parameters.get(DOCUMENT);
        } else {
            if (scope == null) {
                throw new SpreadsheetOperationException(
                        "'documentVariable' needs a process activity to read the variable from");
            }
            input = scope.getVariableTyped(variable);
            if (input == null) {
                throw new SpreadsheetOperationException("The process variable '%s' does not exist".formatted(variable));
            }
        }
        String formatName = Values.string(parameters, FORMAT);
        Format format = formatName != null
                ? Format.parse(formatName)
                : Format.fromFileName(Documents.fileName(input))
                        .orElseThrow(() -> new SpreadsheetOperationException(
                                "Parameter 'format' is required (CSV or XLSX): the document is not a file value with"
                                        + " a name that ends in .csv or .xlsx"));
        requireApplicable(parameters, format);
        byte[] bytes = Documents.bytes(
                byValue ? DOCUMENT : variable, input, service.settings().maxDocumentBytes());

        Boolean hasHeader = Values.bool(parameters, HAS_HEADER);
        List<String> headers = Values.stringList(parameters, HEADERS);
        if (headers != null && (hasHeader == null || hasHeader)) {
            throw new SpreadsheetOperationException("Parameter 'headers' needs 'hasHeader' to be false");
        }
        Map<String, String> typeNames = Values.stringMap(parameters, COLUMN_TYPES);
        Map<String, ColumnType> types = new LinkedHashMap<>();
        if (typeNames != null) {
            typeNames.forEach((header, type) -> types.put(header, ColumnType.parse(type)));
        }
        Map<String, String> mapping = Values.stringMap(parameters, HEADER_MAPPING);
        Charset charset = Values.charset(parameters, CHARSET);
        Character delimiter = Values.character(parameters, DELIMITER);
        Character decimalSeparator = Values.character(parameters, DECIMAL_SEPARATOR);
        if (decimalSeparator != null && decimalSeparator != '.' && decimalSeparator != ',') {
            throw new SpreadsheetOperationException("Parameter 'decimalSeparator' must be '.' or ','");
        }
        Locale locale = Values.locale(parameters, LOCALE);
        if (locale != null && Values.string(parameters, DATE_FORMAT) == null) {
            throw new SpreadsheetOperationException("Parameter 'locale' needs 'dateFormat'");
        }
        SpreadsheetService.ReadRequest request = new SpreadsheetService.ReadRequest(
                format,
                hasHeader == null || hasHeader,
                headers,
                mapping == null ? Map.of() : mapping,
                types,
                charset == null ? StandardCharsets.UTF_8 : charset,
                delimiter(delimiter),
                Values.string(parameters, SHEET),
                Values.string(parameters, DATE_FORMAT),
                decimalSeparator == null ? '.' : decimalSeparator,
                locale == null ? Locale.ENGLISH : locale);
        SpreadsheetService.ReadResult result = service.read(bytes, request);
        outputs.put("rows", new ArrayList<>(result.rows()));
        outputs.put("rowCount", result.rows().size());
        outputs.put("headers", new ArrayList<>(result.headers()));
        result.sheet().ifPresent(sheet -> outputs.put("sheet", sheet));
    }

    private static void write(
            SpreadsheetService service,
            Map<String, Object> parameters,
            VariableScope scope,
            Map<String, Object> outputs) {
        Object rowsValue = parameters.get(ROWS);
        if (rowsValue == null) {
            throw new SpreadsheetOperationException("Parameter 'rows' is required for WRITE");
        }
        Collection<?> items;
        if (rowsValue instanceof Collection<?> collection) {
            items = collection;
        } else if (rowsValue instanceof Object[] array) {
            items = List.of(array);
        } else {
            throw new SpreadsheetOperationException("Parameter 'rows' must be a list of maps, got %s"
                    .formatted(rowsValue.getClass().getName()));
        }
        List<Map<?, ?>> rows = new ArrayList<>(items.size());
        int index = 0;
        for (Object item : items) {
            index++;
            if (!(item instanceof Map<?, ?> map)) {
                throw new SpreadsheetOperationException("Row %d of 'rows' is not a map, got %s"
                        .formatted(
                                index, item == null ? "null" : item.getClass().getName()));
            }
            rows.add(map);
        }
        String fileName = fileName(parameters);
        String formatName = Values.string(parameters, FORMAT);
        Format format = formatName != null
                ? Format.parse(formatName)
                : fileName == null ? null : Format.fromFileName(fileName).orElse(null);
        if (format == null) {
            throw new SpreadsheetOperationException(
                    "Parameter 'format' is required (CSV or XLSX): 'fileName' is not set or does not end in .csv or .xlsx");
        }
        requireApplicable(parameters, format);

        Boolean writeHeader = Values.bool(parameters, WRITE_HEADER);
        Boolean escapeFormulas = Values.bool(parameters, ESCAPE_FORMULAS);
        Boolean byteOrderMark = Values.bool(parameters, BYTE_ORDER_MARK);
        Charset charset = Values.charset(parameters, CHARSET);
        if (charset == null) {
            charset = StandardCharsets.UTF_8;
        }
        if (byteOrderMark != null && byteOrderMark && !charset.equals(StandardCharsets.UTF_8)) {
            throw new SpreadsheetOperationException("Parameter 'byteOrderMark' applies to the charset UTF-8 only");
        }
        if (format == Format.CSV && !charset.canEncode()) {
            throw new SpreadsheetOperationException("Parameter 'charset' cannot encode text");
        }
        Map<String, String> mapping = Values.stringMap(parameters, HEADER_MAPPING);
        SpreadsheetService.WriteRequest request = new SpreadsheetService.WriteRequest(
                format,
                rows,
                Values.stringList(parameters, COLUMNS),
                mapping == null ? Map.of() : mapping,
                writeHeader == null || writeHeader,
                charset,
                byteOrderMark != null && byteOrderMark,
                delimiter(Values.character(parameters, DELIMITER)),
                sheetName(parameters),
                escapeFormulas != null && escapeFormulas);
        SpreadsheetService.Document document = service.write(request);

        var file = Variables.fileValue(fileName == null ? "data." + format.extension() : fileName)
                .file(document.bytes())
                .mimeType(format.mimeType());
        if (format == Format.CSV) {
            file.encoding(charset.name());
        }
        FileValue value = file.create();
        String resultVariable = Values.string(parameters, RESULT_VARIABLE);
        if (resultVariable != null) {
            if (scope == null) {
                throw new SpreadsheetOperationException(
                        "'resultVariable' needs a process activity to store the variable in");
            }
            scope.setVariable(resultVariable, value);
        }
        outputs.put("document", value);
        outputs.put("rowCount", document.rows());
        outputs.put("size", (long) document.bytes().length);
    }

    private static String sheetName(Map<String, Object> parameters) {
        String sheet = Values.string(parameters, SHEET);
        return sheet == null ? "Sheet1" : sheet;
    }

    private static char delimiter(Character delimiter) {
        if (delimiter == null) {
            return ',';
        }
        if (delimiter == '"' || delimiter == '\r' || delimiter == '\n') {
            throw new SpreadsheetOperationException("Parameter 'delimiter' must not be a quote or a line break");
        }
        return delimiter;
    }

    private static void requireApplicable(Map<String, Object> parameters, Format format) {
        Set<String> notApplicable = format == Format.CSV ? XLSX_ONLY : CSV_ONLY;
        for (String name : parameters.keySet()) {
            if (notApplicable.contains(name)) {
                throw new SpreadsheetOperationException(
                        "Parameter '%s' does not apply to the format %s".formatted(name, format));
            }
        }
    }

    private static String fileName(Map<String, Object> parameters) {
        String name = Values.string(parameters, FILE_NAME);
        if (name == null) {
            return null;
        }
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            throw new SpreadsheetOperationException("Parameter 'fileName' must be a file name without a path");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new SpreadsheetOperationException("Parameter 'fileName' must not contain control characters");
        }
        return name;
    }
}
