/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.operation;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static io.github.kthoms.operaton.connector.iso20022.Samples.map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.iso20022.Samples;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022DataException;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022OperationException;
import io.github.kthoms.operaton.connector.iso20022.message.Iso20022Service;
import io.github.kthoms.operaton.connector.iso20022.message.Settings;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/** The parameter rules of an operation, without an engine. */
class Iso20022ActionTest {

    private final Iso20022Service service = Iso20022Service.withDefaults();

    /** A variable scope that only remembers {@code setVariable}. */
    private static VariableScope scope(Map<String, Object> variables) {
        return (VariableScope) java.lang.reflect.Proxy.newProxyInstance(
                VariableScope.class.getClassLoader(), new Class<?>[] {VariableScope.class}, (proxy, method, args) -> {
                    if (method.getName().equals("setVariable")) {
                        variables.put((String) args[0], args[1]);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    /** A variable scope that holds one variable and records whether it was asked to deserialize it. */
    private static VariableScope scopeWith(String name, TypedValue value, java.util.List<Boolean> deserializeFlags) {
        return (VariableScope) java.lang.reflect.Proxy.newProxyInstance(
                VariableScope.class.getClassLoader(), new Class<?>[] {VariableScope.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getVariableTyped") && args[0].equals(name)) {
                        deserializeFlags.add(args.length == 1 ? Boolean.TRUE : (Boolean) args[1]);
                        return value;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Map<String, Object> parse(Object... keysAndValues) {
        Map<String, Object> parameters = map(keysAndValues);
        return parameters;
    }

    @Test
    void anUnknownParameterAndAnInapplicableOneAreRejected() {
        assertThatThrownBy(() ->
                        Iso20022Action.execute(service, parse("operation", "PARSE_CAMT053", "documnet", "x"), null))
                .isInstanceOf(Iso20022OperationException.class)
                .hasMessageContaining("Unknown parameter 'documnet'");
        assertThatThrownBy(() -> Iso20022Action.execute(
                        service,
                        parse(
                                "operation",
                                "PARSE_CAMT053",
                                "document",
                                fixture("camt053-month-end.xml"),
                                "messageId",
                                "x"),
                        null))
                .hasMessage("Parameter 'messageId' does not apply to the operation PARSE_CAMT053");
        Map<String, Object> generate = Samples.creditTransfer();
        generate.put("operation", "GENERATE_PAIN001");
        generate.put("sequenceType", "RCUR");
        assertThatThrownBy(() -> Iso20022Action.execute(service, generate, null))
                .hasMessage("Parameter 'sequenceType' does not apply to the operation GENERATE_PAIN001");
    }

    @Test
    void theOperationIsRequiredAndMustBeKnown() {
        assertThatThrownBy(() -> Iso20022Action.execute(service, parse(), null))
                .hasMessage("Parameter 'operation' is required");
        assertThatThrownBy(() -> Iso20022Action.execute(service, parse("operation", "READ"), null))
                .hasMessageContaining(
                        "Unknown operation 'READ'; known: [GENERATE_PAIN001, GENERATE_PAIN008, PARSE_CAMT053, PARSE_CAMT054]");
    }

    @Test
    void exactlyOneDocumentSourceIsRequired() {
        assertThatThrownBy(() -> Iso20022Action.execute(service, parse("operation", "PARSE_CAMT053"), null))
                .hasMessage("Exactly one of 'document' and 'documentVariable' is required for PARSE_CAMT053");
        assertThatThrownBy(() -> Iso20022Action.execute(
                        service,
                        parse("operation", "PARSE_CAMT053", "document", new byte[0], "documentVariable", "v"),
                        null))
                .hasMessage("Exactly one of 'document' and 'documentVariable' is required for PARSE_CAMT053");
        assertThatThrownBy(() -> Iso20022Action.execute(
                        service, parse("operation", "PARSE_CAMT053", "documentVariable", "v"), null))
                .hasMessage("'documentVariable' needs a process activity to read the variable from");
    }

    @Test
    void theDocumentCanBeBytesAStreamOrAFileValue() {
        byte[] message = fixture("camt053-month-end.xml");
        for (Object document : new Object[] {
            message,
            new ByteArrayInputStream(message),
            Variables.fileValue("s.xml").file(message).create()
        }) {
            Map<String, Object> outputs =
                    Iso20022Action.execute(service, parse("operation", "PARSE_CAMT053", "document", document), null);

            assertThat(outputs)
                    .containsEntry("operation", "PARSE_CAMT053")
                    .containsEntry("entryCount", 6)
                    .containsEntry("reportCount", 1);
            assertThat(outputs.get("entries")).asList().hasSize(6);
        }
        assertThatThrownBy(() ->
                        Iso20022Action.execute(service, parse("operation", "PARSE_CAMT053", "document", 42), null))
                .isInstanceOf(Iso20022OperationException.class)
                .hasMessageContaining("has the unsupported type java.lang.Integer");
    }

    @Test
    void anObjectVariableIsRefusedWithoutBeingDeserialized() {
        java.util.List<Boolean> flags = new java.util.ArrayList<>();
        TypedValue serialized = Variables.serializedObjectValue("rO0ABXA=")
                .serializationDataFormat(Variables.SerializationDataFormats.JAVA)
                .objectTypeName("java.util.ArrayList")
                .create();

        assertThatThrownBy(() -> Iso20022Action.execute(
                        service,
                        parse("operation", "PARSE_CAMT053", "documentVariable", "doc"),
                        scopeWith("doc", serialized, flags)))
                .isInstanceOf(Iso20022OperationException.class)
                .hasMessage("'doc' has the unsupported type java.util.ArrayList: pass a file variable or a byte array");
        assertThat(flags).containsExactly(false);
    }

    @Test
    void aFileVariableAndABytesVariableAreReadWithoutDeserialization() {
        byte[] message = fixture("camt053-month-end.xml");
        for (TypedValue value :
                new TypedValue[] {Variables.fileValue("s.xml").file(message).create(), Variables.byteArrayValue(message)
                }) {
            java.util.List<Boolean> flags = new java.util.ArrayList<>();

            Map<String, Object> outputs = Iso20022Action.execute(
                    service,
                    parse("operation", "PARSE_CAMT053", "documentVariable", "doc"),
                    scopeWith("doc", value, flags));

            assertThat(outputs).containsEntry("entryCount", 6);
            assertThat(flags).containsExactly(false);
        }
    }

    @Test
    void aDocumentOverTheSizeLimitIsRejectedBeforeItIsParsed() {
        Iso20022Service small = new Iso20022Service(new Settings(100, 32, 1000, 10, 10));
        assertThatThrownBy(() -> Iso20022Action.execute(
                        small,
                        parse("operation", "PARSE_CAMT053", "document", new ByteArrayInputStream(new byte[101])),
                        null))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("'document' is larger than the limit of 100 bytes (maxDocumentBytes)");
    }

    @Test
    void generatingStoresTheFileUnderTheResultVariableAndReturnsTheFileValue() {
        Map<String, Object> stored = new HashMap<>();
        VariableScope scope = scope(stored);
        Map<String, Object> parameters = Samples.creditTransfer();
        parameters.put("operation", "GENERATE_PAIN001");
        parameters.put("resultVariable", "paymentFile");
        parameters.put("fileName", "run.xml");

        Map<String, Object> outputs = Iso20022Action.execute(service, parameters, scope);

        assertThat(((FileValue) stored.get("paymentFile")).getFilename()).isEqualTo("run.xml");
        assertThat(outputs.get("document")).isInstanceOf(FileValue.class);
        assertThat(outputs.get("controlSum")).isEqualTo(new BigDecimal("1649.90"));
        assertThat(outputs).containsEntry("paymentCount", 4).containsEntry("messageId", "RUN-2026-12");
        assertThat((Long) outputs.get("size")).isGreaterThan(1000);
    }

    @Test
    void aResultVariableNeedsAnActivityAndAFileNameHasNoPath() {
        Map<String, Object> parameters = Samples.creditTransfer();
        parameters.put("operation", "GENERATE_PAIN001");
        parameters.put("resultVariable", "f");
        assertThatThrownBy(() -> Iso20022Action.execute(service, parameters, null))
                .hasMessage("'resultVariable' needs a process activity to store the variable in");
        for (String name :
                new String[] {"../x.xml", "a/b.xml", "a\\b.xml", "..", ".", "a\u0001b.xml", "x".repeat(256)}) {
            Map<String, Object> other = Samples.creditTransfer();
            other.put("operation", "GENERATE_PAIN001");
            other.put("fileName", name);
            assertThatThrownBy(() -> Iso20022Action.execute(service, other, null))
                    .as(name)
                    .isInstanceOf(Iso20022OperationException.class);
        }
        Map<String, Object> longest = Samples.creditTransfer();
        longest.put("operation", "GENERATE_PAIN001");
        longest.put("fileName", "x".repeat(255));
        assertThat(((FileValue) Iso20022Action.execute(service, longest, null).get("document")).getFilename())
                .hasSize(255);
    }

    @Test
    void aBpmnErrorCodeTurnsDataFailuresIntoABpmnErrorAndNothingElse() {
        Map<String, Object> hostile = parse(
                "operation",
                "PARSE_CAMT053",
                "document",
                "<!DOCTYPE a><Document xmlns=\"x\"/>".getBytes(),
                "bpmnErrorCode",
                "BAD_STATEMENT");
        assertThatThrownBy(() -> Iso20022Action.execute(service, hostile, null))
                .isInstanceOf(BpmnError.class)
                .hasMessageContaining("DOCTYPE")
                .hasCauseInstanceOf(Iso20022DataException.class)
                .extracting(e -> ((BpmnError) e).getErrorCode())
                .isEqualTo("BAD_STATEMENT");

        Map<String, Object> payments = Samples.creditTransfer();
        payments.put("operation", "GENERATE_PAIN001");
        payments.put("bpmnErrorCode", "BAD_RUN");
        ((Map<String, Object>) payments.get("debtor")).put("iban", "DE00000000000000000000");
        assertThatThrownBy(() -> Iso20022Action.execute(service, payments, null))
                .isInstanceOf(BpmnError.class)
                .hasMessage("debtor.iban has an invalid checksum")
                .hasCauseInstanceOf(Iso20022DataException.class);

        // a wrong call is a bug of the process model, not a business error: it still fails the job
        Map<String, Object> wrongCall = parse("operation", "PARSE_CAMT053", "bpmnErrorCode", "BAD_STATEMENT");
        assertThatThrownBy(() -> Iso20022Action.execute(service, wrongCall, null))
                .isInstanceOf(Iso20022OperationException.class)
                .isNotInstanceOf(BpmnError.class);
        Map<String, Object> unknown = new HashMap<>(hostile);
        unknown.put("bogus", "x");
        assertThatThrownBy(() -> Iso20022Action.execute(service, unknown, null))
                .isInstanceOf(Iso20022OperationException.class)
                .isNotInstanceOf(BpmnError.class);
    }

    @Test
    void withoutABpmnErrorCodeADataFailureIsTheDataException() {
        Map<String, Object> hostile = parse("operation", "PARSE_CAMT053", "document", "<broken".getBytes());
        assertThatThrownBy(() -> Iso20022Action.execute(service, hostile, null))
                .isInstanceOf(Iso20022DataException.class);
    }

    @Test
    void aBlankBpmnErrorCodeIsRejected() {
        assertThatThrownBy(() -> Iso20022Action.execute(
                        service,
                        parse("operation", "PARSE_CAMT053", "document", new byte[0], "bpmnErrorCode", " "),
                        null))
                .hasMessage("Parameter 'bpmnErrorCode' must not be blank");
    }
}
