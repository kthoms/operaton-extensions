/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.operation;

import io.github.kthoms.operaton.connector.einvoice.internal.Documents;
import io.github.kthoms.operaton.connector.einvoice.internal.Values;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceDataException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import io.github.kthoms.operaton.connector.einvoice.invoice.Finding;
import io.github.kthoms.operaton.connector.einvoice.invoice.InvoiceMapper;
import io.github.kthoms.operaton.connector.einvoice.invoice.Profile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Executes one operation from its parameters; shared by the {@code e-invoice} connector and the {@code einvoice}
 * delegate. A parameter that does not apply to the operation fails the task instead of being ignored, and so does an
 * unknown one given to the connector. The delegate cannot tell an unknown input parameter from any other local
 * variable of the activity: it reads only the names in {@link #PARAMETERS} (see {@code EInvoiceDelegate}).
 *
 * <p>Parameters by operation:
 *
 * <ul>
 *   <li>all: {@value #OPERATION} (required: {@code PARSE}, {@code CREATE_XML}, {@code CREATE_PDF} or
 *       {@code VALIDATE}); {@value #BPMN_ERROR_CODE} (optional: a failure caused by the <em>data</em> throws a BPMN
 *       error with this code instead of failing the job; see below)
 *   <li>{@code PARSE} and {@code VALIDATE}: {@value #DOCUMENT} (a file variable, byte array or stream of a PDF or XML)
 *       or {@value #DOCUMENT_VARIABLE} (the name of a process variable that holds it), exactly one
 *   <li>{@code VALIDATE}: {@value #FAIL_ON_INVALID} (default {@code false}: an invoice that breaks a rule is a result
 *       with {@code valid=false}; with {@code true} it is an {@link EInvoiceDataException})
 *   <li>{@code CREATE_XML} and {@code CREATE_PDF}: {@value #INVOICE} (required map: {@code number},
 *       {@code issueDate}, {@code currency}, {@code seller}, {@code buyer}, {@code lines} and the optional
 *       keys listed in the README); {@value #PROFILE} (default {@code EN16931}; {@code BASIC}, {@code EN16931},
 *       {@code EXTENDED} or {@code XRECHNUNG}); {@value #VERSION} (optional, only with {@code XRECHNUNG}: the
 *       XRechnung version, {@value #XRECHNUNG_VERSION}, which is the only one supported); {@value #VALIDATE_RESULT} (default {@code true}: an invoice that breaks a
 *       rule is an {@link EInvoiceDataException}); {@value #FILE_NAME} (default {@code invoice.xml} or
 *       {@code invoice.pdf}); {@value #RESULT_VARIABLE} (store the file under this variable name)
 *   <li>{@code CREATE_PDF}: {@value #PDF} (a PDF/A-1 or PDF/A-3 document to embed the XML in) or
 *       {@value #PDF_VARIABLE}, at most one; without either the invoice is rendered; {@value #LANGUAGE} ({@code EN}
 *       (default), {@code DE} or {@code FR}) for the rendering
 * </ul>
 *
 * <p>Outputs: {@code operation} always. {@code PARSE}: {@code invoice} (a map, see the README), {@code format}
 * ({@code PDF} or {@code XML}), {@code syntax} ({@code CII} or {@code UBL}), {@code profile}, {@code lineCount},
 * {@code xml} (the invoice XML as a file value). {@code VALIDATE}: {@code valid}, {@code errorCount},
 * {@code warningCount}, {@code findings} (a list of maps with {@code severity}, {@code rule}, {@code location},
 * {@code message}), {@code format}, {@code profile}, and {@code syntax}, {@code lineCount} when the document could be
 * read. {@code CREATE_XML}: {@code document} (a file value), {@code size}, {@code profile}, {@code invoice} (read back
 * from the written XML, with the computed totals), {@code findings}. {@code CREATE_PDF}: the same plus {@code xml}
 * (the embedded XML as a file value). Top level text outputs are short by construction (names of enums and counts),
 * so none needs the string variable limit.
 *
 * <p>Errors: a call that is wrong (unknown parameter, missing parameter, wrong type, a {@code double} amount) always
 * fails the job. A failure caused by the data (a document that is not an invoice, a missing mandatory field, an
 * invoice that breaks a rule) is an {@link EInvoiceDataException}: it fails the job too, unless
 * {@value #BPMN_ERROR_CODE} is set, which turns it into a {@link BpmnError} with that code and the exception message,
 * for an error boundary event. Messages name fields and rules and never contain values. Stateless apart from the
 * thread-safe service.
 */
public final class EInvoiceAction {

    public static final String OPERATION = "operation";
    public static final String BPMN_ERROR_CODE = "bpmnErrorCode";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENT_VARIABLE = "documentVariable";
    public static final String INVOICE = "invoice";
    public static final String PROFILE = "profile";
    /** The XRechnung version of the {@code XRECHNUNG} profile; only {@value #XRECHNUNG_VERSION} is written. */
    public static final String VERSION = "version";

    /** The one XRechnung version this connector writes and checks the rules of (the guideline of {@code Profile.XRECHNUNG}). */
    public static final String XRECHNUNG_VERSION = "3.0";
    /** The parameter {@code validate} of the create operations. */
    public static final String VALIDATE_RESULT = "validate";

    public static final String FAIL_ON_INVALID = "failOnInvalid";
    public static final String PDF = "pdf";
    public static final String PDF_VARIABLE = "pdfVariable";
    public static final String LANGUAGE = "language";
    public static final String FILE_NAME = "fileName";
    public static final String RESULT_VARIABLE = "resultVariable";

    /** The longest {@code fileName}, the usual limit of a file name component. */
    static final int MAX_FILE_NAME_LENGTH = 255;

    private static final Set<String> COMMON = Set.of(OPERATION, BPMN_ERROR_CODE);
    private static final Set<String> READ = Set.of(DOCUMENT, DOCUMENT_VARIABLE);
    private static final Set<String> CREATE =
            Set.of(INVOICE, PROFILE, VERSION, VALIDATE_RESULT, FILE_NAME, RESULT_VARIABLE);

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            BPMN_ERROR_CODE,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            INVOICE,
            PROFILE,
            VERSION,
            VALIDATE_RESULT,
            FAIL_ON_INVALID,
            PDF,
            PDF_VARIABLE,
            LANGUAGE,
            FILE_NAME,
            RESULT_VARIABLE);

    private EInvoiceAction() {}

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes
     *     {@code documentVariable}, {@code pdfVariable} and {@code resultVariable} fail
     * @throws EInvoiceOperationException for an unknown or inapplicable parameter or a failing operation
     * @throws EInvoiceDataException when the data is invalid and no {@code bpmnErrorCode} is given
     * @throws BpmnError when the data is invalid and {@code bpmnErrorCode} is given
     */
    public static Map<String, Object> execute(
            EInvoiceService service, Map<String, Object> parameters, VariableScope scope) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new EInvoiceOperationException("Unknown parameter '%s' for the e-invoice connector; known: %s"
                        .formatted(EInvoiceOperationException.name(name), PARAMETERS));
            }
        }
        EInvoiceOperation operation = EInvoiceOperation.parse(Values.requireString(parameters, OPERATION));
        Set<String> allowed = allowed(operation);
        for (String name : parameters.keySet()) {
            if (!allowed.contains(name)) {
                throw new EInvoiceOperationException(
                        "Parameter '%s' does not apply to the operation %s".formatted(name, operation));
            }
        }
        String errorCode = Values.string(parameters, BPMN_ERROR_CODE);
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        try {
            switch (operation) {
                case PARSE -> parse(service, parameters, scope, outputs);
                case VALIDATE -> validate(service, parameters, scope, outputs);
                case CREATE_XML -> create(service, operation, parameters, scope, outputs);
                case CREATE_PDF -> create(service, operation, parameters, scope, outputs);
            }
        } catch (EInvoiceDataException e) {
            if (errorCode == null) {
                throw e;
            }
            throw new BpmnError(errorCode, e.getMessage());
        }
        return outputs;
    }

    private static Set<String> allowed(EInvoiceOperation operation) {
        Set<String> allowed = new HashSet<>(COMMON);
        switch (operation) {
            case PARSE -> allowed.addAll(READ);
            case VALIDATE -> {
                allowed.addAll(READ);
                allowed.add(FAIL_ON_INVALID);
            }
            case CREATE_XML -> allowed.addAll(CREATE);
            case CREATE_PDF -> {
                allowed.addAll(CREATE);
                allowed.addAll(Set.of(PDF, PDF_VARIABLE, LANGUAGE));
            }
        }
        return allowed;
    }

    private static byte[] input(
            Map<String, Object> parameters,
            String valueName,
            String variableName,
            VariableScope scope,
            long limit,
            boolean required) {
        boolean byValue = parameters.get(valueName) != null;
        String variable = Values.string(parameters, variableName);
        if (byValue && variable != null) {
            throw new EInvoiceOperationException(
                    "Give at most one of '%s' and '%s'".formatted(valueName, variableName));
        }
        if (!byValue && variable == null) {
            if (required) {
                throw new EInvoiceOperationException(
                        "Exactly one of '%s' and '%s' is required".formatted(valueName, variableName));
            }
            return null;
        }
        Object input;
        if (byValue) {
            input = parameters.get(valueName);
        } else {
            if (scope == null) {
                throw new EInvoiceOperationException(
                        "'%s' needs a process activity to read the variable from".formatted(variableName));
            }
            input = scope.getVariableTyped(variable, false);
            if (input == null) {
                throw new EInvoiceOperationException("The process variable '%s' does not exist"
                        .formatted(EInvoiceOperationException.name(variable)));
            }
        }
        return Documents.bytes(byValue ? valueName : variable, input, limit);
    }

    private static void parse(
            EInvoiceService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        byte[] bytes = input(
                parameters,
                DOCUMENT,
                DOCUMENT_VARIABLE,
                scope,
                service.settings().maxDocumentBytes(),
                true);
        EInvoiceService.Parsed parsed = service.parse(bytes);
        outputs.put("format", parsed.format());
        outputs.put("syntax", parsed.syntax().name());
        outputs.put("profile", parsed.profile().name());
        outputs.put("lineCount", parsed.invoice().lines().size());
        outputs.put("invoice", InvoiceMapper.toMap(parsed.invoice()));
        outputs.put("xml", file("invoice.xml", parsed.xml(), "application/xml"));
    }

    private static void validate(
            EInvoiceService service, Map<String, Object> parameters, VariableScope scope, Map<String, Object> outputs) {
        Boolean failOnInvalid = Values.bool(parameters, FAIL_ON_INVALID);
        byte[] bytes = input(
                parameters,
                DOCUMENT,
                DOCUMENT_VARIABLE,
                scope,
                service.settings().maxDocumentBytes(),
                true);
        EInvoiceService.Validation validation = service.validate(bytes);
        findings(outputs, validation.findings());
        outputs.put("valid", validation.valid());
        outputs.put("format", validation.format());
        outputs.put("profile", validation.profile().name());
        if (validation.syntax() != null) {
            outputs.put("syntax", validation.syntax().name());
            outputs.put("lineCount", validation.invoice().lines().size());
        }
        if (failOnInvalid != null && failOnInvalid && !validation.valid()) {
            throw new EInvoiceDataException(EInvoiceService.summary(validation.findings()));
        }
    }

    private static void create(
            EInvoiceService service,
            EInvoiceOperation operation,
            Map<String, Object> parameters,
            VariableScope scope,
            Map<String, Object> outputs) {
        boolean pdf = operation == EInvoiceOperation.CREATE_PDF;
        String profileName = Values.string(parameters, PROFILE);
        Profile profile = profileName == null ? Profile.EN16931 : Profile.parse(profileName);
        checkVersion(Values.string(parameters, VERSION), profile);
        Boolean validate = Values.bool(parameters, VALIDATE_RESULT);
        String fileName = fileName(parameters, pdf ? "invoice.pdf" : "invoice.xml");
        String resultVariable = Values.string(parameters, RESULT_VARIABLE);
        if (resultVariable != null && scope == null) {
            throw new EInvoiceOperationException("'resultVariable' needs a process activity to store the variable in");
        }
        Object invoice = parameters.get(INVOICE);
        EInvoiceService.Created created;
        if (pdf) {
            byte[] base = input(
                    parameters, PDF, PDF_VARIABLE, scope, service.settings().maxDocumentBytes(), false);
            String language = Values.string(parameters, LANGUAGE);
            if (base != null && language != null) {
                throw new EInvoiceOperationException(
                        "'language' only applies to a rendered invoice; it does not apply when a base PDF is given");
            }
            created = service.createPdf(
                    invoice, base, profile, language == null ? "EN" : language, validate == null || validate);
        } else {
            created = service.createXml(invoice, profile, validate == null || validate);
        }
        FileValue document = pdf
                ? file(fileName, created.pdf(), "application/pdf")
                : file(fileName, created.xml(), "application/xml");
        if (resultVariable != null) {
            scope.setVariable(resultVariable, document);
        }
        outputs.put("document", document);
        outputs.put("size", (long) (pdf ? created.pdf().length : created.xml().length));
        outputs.put("profile", created.profile().name());
        outputs.put("invoice", InvoiceMapper.toMap(created.invoice()));
        findings(outputs, created.findings());
        if (pdf) {
            outputs.put("xml", file("invoice.xml", created.xml(), "application/xml"));
        }
    }

    /** The version is a setting that can only be honoured as it is: anything else fails the call, nothing is guessed. */
    private static void checkVersion(String version, Profile profile) {
        if (version == null) {
            return;
        }
        if (profile != Profile.XRECHNUNG) {
            throw new EInvoiceOperationException("Parameter 'version' applies only to the profile XRECHNUNG");
        }
        if (!XRECHNUNG_VERSION.equals(version.strip())) {
            throw new EInvoiceOperationException(
                    "Unsupported XRechnung version; this connector writes and checks XRechnung %s only"
                            .formatted(XRECHNUNG_VERSION));
        }
    }

    private static void findings(Map<String, Object> outputs, List<Finding> findings) {
        List<Object> maps = new ArrayList<>();
        int errors = 0;
        for (Finding finding : findings) {
            maps.add(finding.toMap());
            if (finding.isError()) {
                errors++;
            }
        }
        outputs.put("findings", maps);
        outputs.put("errorCount", errors);
        outputs.put("warningCount", findings.size() - errors);
    }

    private static FileValue file(String name, byte[] content, String mimeType) {
        var builder = Variables.fileValue(name).file(content).mimeType(mimeType);
        if (!"application/pdf".equals(mimeType)) {
            builder.encoding("UTF-8");
        }
        return builder.create();
    }

    private static String fileName(Map<String, Object> parameters, String defaultName) {
        String name = Values.string(parameters, FILE_NAME);
        if (name == null) {
            return defaultName;
        }
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            throw new EInvoiceOperationException(
                    "Parameter 'fileName' must have 1 to %d characters".formatted(MAX_FILE_NAME_LENGTH));
        }
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            throw new EInvoiceOperationException("Parameter 'fileName' must be a file name without a path");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new EInvoiceOperationException("Parameter 'fileName' must not contain control characters");
        }
        return name;
    }
}
