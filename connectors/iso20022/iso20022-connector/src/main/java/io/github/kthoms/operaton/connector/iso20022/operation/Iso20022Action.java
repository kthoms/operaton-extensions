/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.operation;

import io.github.kthoms.operaton.connector.iso20022.internal.Documents;
import io.github.kthoms.operaton.connector.iso20022.internal.Values;
import io.github.kthoms.operaton.connector.iso20022.message.GeneratedMessage;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022DataException;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022OperationException;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Executes one operation from its parameters; shared by the {@code iso20022} connector and the {@code iso20022}
 * delegate. A parameter that does not apply to the operation fails the task instead of being ignored, and so does an
 * unknown one given to the connector. The delegate cannot tell an unknown input parameter from any other local
 * variable of the activity: it reads only the names in {@link #PARAMETERS} (see {@code Iso20022Delegate}).
 *
 * <p>Parameters by operation (strings may come from literal BPMN input parameters):
 *
 * <ul>
 *   <li>all: {@value #OPERATION} (required: {@code GENERATE_PAIN001}, {@code GENERATE_PAIN008},
 *       {@code PARSE_CAMT053} or {@code PARSE_CAMT054}); {@value #BPMN_ERROR_CODE} (optional: a failure caused by the
 *       <em>data</em> throws a BPMN error with this code instead of failing the job; see below)
 *   <li>{@code GENERATE_PAIN001} (SEPA credit transfer, pain.001.001.09): {@value #MESSAGE_ID} (required, up to 35
 *       characters); {@value #DEBTOR} (required map: {@code name}, {@code iban}, optional {@code bic});
 *       {@value #REQUESTED_EXECUTION_DATE} (required, a {@code LocalDate} or {@code yyyy-MM-dd});
 *       {@value #PAYMENTS} (required list of maps: {@code endToEndId}, {@code amount}, {@code creditorName},
 *       {@code creditorIban}, optional {@code creditorBic}, {@code remittanceInfo}, {@code instructionId},
 *       {@code currency} which must be {@code EUR}); optional {@value #INITIATING_PARTY_NAME} (default the debtor
 *       name), {@value #PAYMENT_INFORMATION_ID} (default the message id), {@value #CREATION_DATE_TIME} (default now,
 *       UTC), {@value #BATCH_BOOKING} (default {@code true})
 *   <li>{@code GENERATE_PAIN008} (SEPA direct debit, pain.008.001.08): {@value #MESSAGE_ID}; {@value #CREDITOR}
 *       (required map: {@code name}, {@code iban}, {@code creditorId} the SEPA creditor identifier, optional
 *       {@code bic}); {@value #REQUESTED_COLLECTION_DATE}; {@value #SEQUENCE_TYPE} ({@code OOFF}, {@code FRST},
 *       {@code RCUR} or {@code FNAL}); {@value #COLLECTIONS} (required list of maps: {@code endToEndId},
 *       {@code amount}, {@code debtorName}, {@code debtorIban}, {@code mandateId}, {@code mandateSignatureDate},
 *       optional {@code debtorBic}, {@code remittanceInfo}, {@code currency}); optional {@value #LOCAL_INSTRUMENT}
 *       ({@code CORE} (default) or {@code B2B}) and the optional parameters of pain.001
 *   <li>both {@code GENERATE_*}: {@value #TRANSLITERATE} (default {@code false}: replace umlauts, accents and
 *       {@code &} instead of rejecting them); {@value #FILE_NAME} (default {@code pain.001.xml} or
 *       {@code pain.008.xml}); {@value #RESULT_VARIABLE} (store the file under this variable name)
 *   <li>{@code PARSE_CAMT053} and {@code PARSE_CAMT054}: {@value #DOCUMENT} (a file variable, byte array or stream)
 *       or {@value #DOCUMENT_VARIABLE} (the name of a process variable that holds the message), exactly one
 * </ul>
 *
 * <p>Outputs of the {@code GENERATE_*} operations: {@code document} (a file value), {@code messageId},
 * {@code paymentCount}, {@code controlSum} (a {@code BigDecimal}, two decimals) and {@code size} (bytes). Outputs of
 * the {@code PARSE_*} operations: {@code entries} (a list with one map per transaction), {@code entryCount},
 * {@code messageId}, {@code creationDateTime}, {@code reportCount} (statements or notifications) and
 * {@code accountIbans}. An entry has {@code amount} (a {@code BigDecimal}), {@code currency}, {@code creditDebit}
 * ({@code CREDIT} or {@code DEBIT}), {@code reversal}, and, when the message has them, {@code statementId},
 * {@code accountIban}, {@code accountCurrency}, {@code entryReference}, {@code status}, {@code bookingDate},
 * {@code valueDate} (ISO dates as strings), {@code endToEndId}, {@code instructionId},
 * {@code paymentInformationId}, {@code mandateId}, {@code accountServicerReference}, {@code counterpartyName},
 * {@code counterpartyIban}, {@code remittanceInfo}, {@code creditorReference} and {@code additionalInfo}; a key whose
 * value the message does not hold is absent. Every output also carries {@code operation}.
 *
 * <p>Errors: a call that is wrong (unknown parameter, missing parameter) always fails the job. A failure caused by the
 * data (an invalid IBAN, a message that is not well-formed, hostile or over a limit) is an
 * {@link Iso20022DataException}: it fails the job too, unless {@value #BPMN_ERROR_CODE} is set, which turns it into a
 * {@link BpmnError} with that code and the exception message, for an error boundary event. Messages name fields and
 * never contain values. Stateless apart from the thread-safe service.
 */
public final class Iso20022Action {

    public static final String OPERATION = "operation";
    public static final String BPMN_ERROR_CODE = "bpmnErrorCode";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENT_VARIABLE = "documentVariable";
    public static final String MESSAGE_ID = "messageId";
    public static final String CREATION_DATE_TIME = "creationDateTime";
    public static final String INITIATING_PARTY_NAME = "initiatingPartyName";
    public static final String PAYMENT_INFORMATION_ID = "paymentInformationId";
    public static final String REQUESTED_EXECUTION_DATE = "requestedExecutionDate";
    public static final String REQUESTED_COLLECTION_DATE = "requestedCollectionDate";
    public static final String SEQUENCE_TYPE = "sequenceType";
    public static final String LOCAL_INSTRUMENT = "localInstrument";
    public static final String BATCH_BOOKING = "batchBooking";
    public static final String TRANSLITERATE = "transliterate";
    public static final String DEBTOR = "debtor";
    public static final String CREDITOR = "creditor";
    public static final String PAYMENTS = "payments";
    public static final String COLLECTIONS = "collections";
    public static final String FILE_NAME = "fileName";

    /** The longest {@code fileName}, the usual limit of a file name component. */
    static final int MAX_FILE_NAME_LENGTH = 255;

    public static final String RESULT_VARIABLE = "resultVariable";

    private static final Set<String> COMMON = Set.of(OPERATION, BPMN_ERROR_CODE);
    private static final Set<String> GENERATE_COMMON = Set.of(
            MESSAGE_ID,
            CREATION_DATE_TIME,
            INITIATING_PARTY_NAME,
            PAYMENT_INFORMATION_ID,
            BATCH_BOOKING,
            TRANSLITERATE,
            FILE_NAME,
            RESULT_VARIABLE);
    private static final Set<String> PAIN001 = Set.of(DEBTOR, PAYMENTS, REQUESTED_EXECUTION_DATE);
    private static final Set<String> PAIN008 =
            Set.of(CREDITOR, COLLECTIONS, REQUESTED_COLLECTION_DATE, SEQUENCE_TYPE, LOCAL_INSTRUMENT);
    private static final Set<String> PARSE = Set.of(DOCUMENT, DOCUMENT_VARIABLE);

    /** Every parameter name; an unknown name is rejected. */
    public static final List<String> PARAMETERS = List.of(
            OPERATION,
            BPMN_ERROR_CODE,
            DOCUMENT,
            DOCUMENT_VARIABLE,
            MESSAGE_ID,
            CREATION_DATE_TIME,
            INITIATING_PARTY_NAME,
            PAYMENT_INFORMATION_ID,
            REQUESTED_EXECUTION_DATE,
            REQUESTED_COLLECTION_DATE,
            SEQUENCE_TYPE,
            LOCAL_INSTRUMENT,
            BATCH_BOOKING,
            TRANSLITERATE,
            DEBTOR,
            CREDITOR,
            PAYMENTS,
            COLLECTIONS,
            FILE_NAME,
            RESULT_VARIABLE);

    private Iso20022Action() {}

    /**
     * Runs the operation.
     *
     * @param scope the variable scope of the calling activity; {@code null} when there is none, which makes
     *     {@code documentVariable} and {@code resultVariable} fail
     * @throws Iso20022OperationException for an unknown or inapplicable parameter or a failing operation
     * @throws Iso20022DataException when the data is invalid and no {@code bpmnErrorCode} is given
     * @throws BpmnError when the data is invalid and {@code bpmnErrorCode} is given
     */
    public static Map<String, Object> execute(
            Iso20022Service service, Map<String, Object> parameters, VariableScope scope) {
        for (String name : parameters.keySet()) {
            if (!PARAMETERS.contains(name)) {
                throw new Iso20022OperationException(
                        "Unknown parameter '%s' for the iso20022 connector; known: %s".formatted(name, PARAMETERS));
            }
        }
        Iso20022Operation operation = Iso20022Operation.parse(Values.requireString(parameters, OPERATION));
        Set<String> allowed = allowed(operation);
        for (String name : parameters.keySet()) {
            if (!allowed.contains(name)) {
                throw new Iso20022OperationException(
                        "Parameter '%s' does not apply to the operation %s".formatted(name, operation));
            }
        }
        String errorCode = Values.string(parameters, BPMN_ERROR_CODE);
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("operation", operation.name());
        try {
            switch (operation) {
                case GENERATE_PAIN001, GENERATE_PAIN008 -> generate(service, operation, parameters, scope, outputs);
                case PARSE_CAMT053, PARSE_CAMT054 -> parse(service, operation, parameters, scope, outputs);
            }
        } catch (Iso20022DataException e) {
            if (errorCode == null) {
                throw e;
            }
            throw new BpmnError(errorCode, e.getMessage(), e);
        }
        return outputs;
    }

    private static Set<String> allowed(Iso20022Operation operation) {
        Set<String> allowed = new java.util.HashSet<>(COMMON);
        switch (operation) {
            case GENERATE_PAIN001 -> {
                allowed.addAll(GENERATE_COMMON);
                allowed.addAll(PAIN001);
            }
            case GENERATE_PAIN008 -> {
                allowed.addAll(GENERATE_COMMON);
                allowed.addAll(PAIN008);
            }
            case PARSE_CAMT053, PARSE_CAMT054 -> allowed.addAll(PARSE);
        }
        return allowed;
    }

    private static void generate(
            Iso20022Service service,
            Iso20022Operation operation,
            Map<String, Object> parameters,
            VariableScope scope,
            Map<String, Object> outputs) {
        String fileName =
                fileName(parameters, operation == Iso20022Operation.GENERATE_PAIN001 ? "pain.001.xml" : "pain.008.xml");
        String resultVariable = Values.string(parameters, RESULT_VARIABLE);
        if (resultVariable != null && scope == null) {
            throw new Iso20022OperationException("'resultVariable' needs a process activity to store the variable in");
        }
        Boolean transliterate = Values.bool(parameters, TRANSLITERATE);
        Map<String, Object> message = new LinkedHashMap<>(parameters);
        GeneratedMessage generated = operation == Iso20022Operation.GENERATE_PAIN001
                ? service.generateCreditTransfer(message, transliterate != null && transliterate)
                : service.generateDirectDebit(message, transliterate != null && transliterate);
        FileValue value = Variables.fileValue(fileName)
                .file(generated.xml())
                .mimeType("application/xml")
                .encoding("UTF-8")
                .create();
        if (resultVariable != null) {
            scope.setVariable(resultVariable, value);
        }
        outputs.put("document", value);
        outputs.put("messageId", generated.messageId());
        outputs.put("paymentCount", generated.count());
        outputs.put("controlSum", generated.controlSum());
        outputs.put("size", (long) generated.xml().length);
    }

    private static void parse(
            Iso20022Service service,
            Iso20022Operation operation,
            Map<String, Object> parameters,
            VariableScope scope,
            Map<String, Object> outputs) {
        boolean byValue = parameters.get(DOCUMENT) != null;
        String variable = Values.string(parameters, DOCUMENT_VARIABLE);
        if (byValue == (variable != null)) {
            throw new Iso20022OperationException(
                    "Exactly one of 'document' and 'documentVariable' is required for %s".formatted(operation));
        }
        Object input;
        if (byValue) {
            input = parameters.get(DOCUMENT);
        } else {
            if (scope == null) {
                throw new Iso20022OperationException(
                        "'documentVariable' needs a process activity to read the variable from");
            }
            input = scope.getVariableTyped(variable, false);
            if (input == null) {
                throw new Iso20022OperationException("The process variable '%s' does not exist".formatted(variable));
            }
        }
        byte[] bytes = Documents.bytes(
                byValue ? DOCUMENT : variable, input, service.settings().maxDocumentBytes());
        Iso20022Service.Report report = operation == Iso20022Operation.PARSE_CAMT053
                ? service.readStatement(bytes)
                : service.readNotification(bytes);
        outputs.put("messageId", report.messageId());
        if (report.creationDateTime() != null) {
            outputs.put("creationDateTime", report.creationDateTime());
        }
        outputs.put("reportCount", report.reportCount());
        outputs.put("accountIbans", report.accountIbans());
        outputs.put("entryCount", report.entries().size());
        outputs.put("entries", report.entries());
    }

    private static String fileName(Map<String, Object> parameters, String defaultName) {
        String name = Values.string(parameters, FILE_NAME);
        if (name == null) {
            return defaultName;
        }
        if (name.isEmpty() || name.length() > MAX_FILE_NAME_LENGTH) {
            throw new Iso20022OperationException(
                    "Parameter 'fileName' must have 1 to %d characters".formatted(MAX_FILE_NAME_LENGTH));
        }
        if (name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
            throw new Iso20022OperationException("Parameter 'fileName' must be a file name without a path");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new Iso20022OperationException("Parameter 'fileName' must not contain control characters");
        }
        return name;
    }
}
