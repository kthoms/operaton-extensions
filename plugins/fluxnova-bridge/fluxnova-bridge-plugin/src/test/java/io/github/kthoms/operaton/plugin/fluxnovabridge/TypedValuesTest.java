/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Values;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.finos.fluxnova.bpm.engine.ProcessEngineException;
import org.finos.fluxnova.bpm.engine.RuntimeService;
import org.finos.fluxnova.bpm.engine.variable.Variables;
import org.finos.fluxnova.bpm.engine.variable.impl.value.PrimitiveTypeValueImpl;
import org.finos.fluxnova.bpm.engine.variable.type.ValueType;
import org.finos.fluxnova.bpm.engine.variable.value.FileValue;
import org.finos.fluxnova.bpm.engine.variable.value.ObjectValue;
import org.finos.fluxnova.bpm.engine.variable.value.TypedValue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.persistence.entity.VariableInstanceEntity;

/**
 * Typed variables crossing the boundary on a real H2 engine: set through the {@code RuntimeService} facade and read
 * through Operaton, and the reverse.
 */
class TypedValuesTest {

    private static final String JSON = "application/json";
    private static final Customer ADA = new Customer("Ada", 36);
    private static final String ADA_JSON = "{\"name\":\"Ada\",\"age\":36}";
    private static final byte[] HELLO = "hello".getBytes(StandardCharsets.UTF_8);

    private static ProcessEngine engine;
    private static RuntimeService runtime;
    private static String processInstanceId;

    /** One row per value type: the value on each side and what both sides must read back. */
    private record Row(
            Supplier<TypedValue> foreign,
            Supplier<org.operaton.bpm.engine.variable.value.TypedValue> operaton,
            String expected) {}

    @BeforeAll
    static void startEngine() {
        engine = TestEngines.inMemory("typed-values");
        TestEngines.deploy(engine, "wait.bpmn", TestEngines.waitingProcess("wait"));
        processInstanceId =
                engine.getRuntimeService().startProcessInstanceByKey("wait").getId();
        runtime = TestEngines.facade(engine).getRuntimeService();
    }

    @AfterAll
    static void closeEngine() {
        engine.close();
    }

    private static Map<String, Row> engineRows() {
        Date date = new Date(1_700_000_000_123L);
        Map<String, Row> rows = new LinkedHashMap<>();
        rows.put(
                "NULL",
                new Row(
                        Variables::untypedNullValue,
                        org.operaton.bpm.engine.variable.Variables::untypedNullValue,
                        "null|null|transient=false"));
        rows.put(
                "BOOLEAN",
                new Row(
                        () -> Variables.booleanValue(true),
                        () -> org.operaton.bpm.engine.variable.Variables.booleanValue(true),
                        "boolean|true (java.lang.Boolean)|transient=false"));
        rows.put(
                "SHORT",
                new Row(
                        () -> Variables.shortValue((short) 7),
                        () -> org.operaton.bpm.engine.variable.Variables.shortValue((short) 7),
                        "short|7 (java.lang.Short)|transient=false"));
        rows.put(
                "LONG",
                new Row(
                        () -> Variables.longValue(1L << 40),
                        () -> org.operaton.bpm.engine.variable.Variables.longValue(1L << 40),
                        "long|1099511627776 (java.lang.Long)|transient=false"));
        rows.put(
                "DOUBLE",
                new Row(
                        () -> Variables.doubleValue(3.25),
                        () -> org.operaton.bpm.engine.variable.Variables.doubleValue(3.25),
                        "double|3.25 (java.lang.Double)|transient=false"));
        rows.put(
                "STRING",
                new Row(
                        () -> Variables.stringValue("Ada Lovelace"),
                        () -> org.operaton.bpm.engine.variable.Variables.stringValue("Ada Lovelace"),
                        "string|Ada Lovelace (java.lang.String)|transient=false"));
        rows.put(
                "INTEGER",
                new Row(
                        () -> Variables.integerValue(42),
                        () -> org.operaton.bpm.engine.variable.Variables.integerValue(42),
                        "integer|42 (java.lang.Integer)|transient=false"));
        rows.put(
                "DATE",
                new Row(
                        () -> Variables.dateValue(date),
                        () -> org.operaton.bpm.engine.variable.Variables.dateValue(date),
                        "date|millis=1700000000123|transient=false"));
        rows.put(
                "BYTES",
                new Row(
                        () -> Variables.byteArrayValue(new byte[] {1, 2, 3}),
                        () -> org.operaton.bpm.engine.variable.Variables.byteArrayValue(new byte[] {1, 2, 3}),
                        "bytes|[1, 2, 3]|transient=false"));
        rows.put(
                "FILE",
                new Row(
                        () -> Variables.fileValue("hello.txt")
                                .file(HELLO)
                                .mimeType("text/plain")
                                .encoding("UTF-8")
                                .create(),
                        () -> org.operaton.bpm.engine.variable.Variables.fileValue("hello.txt")
                                .file(HELLO)
                                .mimeType("text/plain")
                                .encoding("UTF-8")
                                .create(),
                        "file|hello.txt|text/plain|UTF-8|" + Arrays.toString(HELLO) + "|transient=false"));
        rows.put(
                "OBJECT",
                new Row(
                        () -> Variables.objectValue(ADA)
                                .serializationDataFormat(JSON)
                                .create(),
                        () -> org.operaton.bpm.engine.variable.Variables.objectValue(ADA)
                                .serializationDataFormat(JSON)
                                .create(),
                        "object|application/json|" + Customer.class.getName() + "|" + ADA_JSON
                                + "|Customer[Ada, 36]|transient=false"));
        return rows;
    }

    @Test
    void typedValuesRoundTrip() {
        Map<String, Row> rows = engineRows();
        Set<String> covered = new TreeSet<>(rows.keySet());
        // NUMBER is abstract: no engine stores a NumberValue, so its row converts without the engine
        covered.add("NUMBER");
        assertThat(covered).as("one row per ValueType constant").isEqualTo(valueTypeConstants());

        org.operaton.bpm.engine.RuntimeService operaton = engine.getRuntimeService();
        for (Map.Entry<String, Row> e : rows.entrySet()) {
            runtime.setVariable(
                    processInstanceId, "f_" + e.getKey(), e.getValue().foreign().get());
            operaton.setVariable(
                    processInstanceId,
                    "o_" + e.getKey(),
                    e.getValue().operaton().get());
        }
        for (Map.Entry<String, Row> e : rows.entrySet()) {
            String expected = e.getValue().expected();
            assertThat(describeOperaton(operaton.getVariableTyped(processInstanceId, "f_" + e.getKey(), true)))
                    .as("set via the facade, read via Operaton: %s", e.getKey())
                    .isEqualTo(expected);
            assertThat(describeForeign(
                            runtime.<TypedValue>getVariableTyped(processInstanceId, "o_" + e.getKey(), true)))
                    .as("set via Operaton, read via the facade: %s", e.getKey())
                    .isEqualTo(expected);
            assertThat(describeForeign(
                            runtime.<TypedValue>getVariableTyped(processInstanceId, "f_" + e.getKey(), true)))
                    .as("set and read via the facade: %s", e.getKey())
                    .isEqualTo(expected);
        }

        // a raw null and a raw object cross as untyped values
        runtime.setVariable(processInstanceId, "rawNull", null);
        assertThat(operaton.getVariable(processInstanceId, "rawNull")).isNull();
        assertThat(describeOperaton(operaton.getVariableTyped(processInstanceId, "rawNull", true)))
                .isEqualTo("null|null|transient=false");
        runtime.setVariable(processInstanceId, "rawString", "plain");
        assertThat(operaton.getVariable(processInstanceId, "rawString")).isEqualTo("plain");

        // NUMBER: conversion in both directions keeps the number and its type
        TypedValue number = new PrimitiveTypeValueImpl.NumberValueImpl(12.5);
        org.operaton.bpm.engine.variable.value.TypedValue operatonNumber = Values.toOperaton(number);
        assertThat(describeOperaton(operatonNumber)).isEqualTo("number|12.5 (java.lang.Double)|transient=false");
        assertThat(describeForeign(Values.toForeign(operatonNumber)))
                .isEqualTo("number|12.5 (java.lang.Double)|transient=false");

        // the variable map read through the facade holds the values, converted ('ghost' left out: its class is
        // not on the class path, so deserializing it fails, as the next test shows)
        org.finos.fluxnova.bpm.engine.variable.VariableMap all =
                runtime.getVariablesTyped(processInstanceId, List.of("o_FILE", "o_OBJECT"), true);
        assertThat(describeForeign(all.<TypedValue>getValueTyped("o_FILE")))
                .isEqualTo(rows.get("FILE").expected());
        assertThat(all.getValue("o_OBJECT", Customer.class)).isEqualTo(ADA);
    }

    @Test
    void spinJsonVariableCrossesBothWays() {
        org.operaton.bpm.engine.RuntimeService operaton = engine.getRuntimeService();
        // a Fluxnova 7 Spin node set via the facade is Operaton's JSON value
        runtime.setVariable(processInstanceId, "spinForeign", org.finos.fluxnova.spin.Spin.JSON("{\"name\":\"Ada\"}"));
        org.operaton.bpm.engine.variable.value.TypedValue stored =
                operaton.getVariableTyped(processInstanceId, "spinForeign", true);
        assertThat(stored.getType().getName()).isEqualTo("json");
        assertThat(stored.getValue()).isInstanceOf(org.operaton.spin.json.SpinJsonNode.class);
        assertThat(((org.operaton.spin.json.SpinJsonNode) stored.getValue())
                        .prop("name")
                        .stringValue())
                .isEqualTo("Ada");

        // an Operaton JSON value reads via the facade as a Fluxnova 7 Spin node, deserialized or not
        operaton.setVariable(
                processInstanceId,
                "spinOperaton",
                org.operaton.spin.plugin.variable.SpinValues.jsonValue("{\"age\":36}")
                        .create());
        Object read = runtime.getVariable(processInstanceId, "spinOperaton");
        assertThat(read).isInstanceOf(org.finos.fluxnova.spin.json.SpinJsonNode.class);
        assertThat(((org.finos.fluxnova.spin.json.SpinJsonNode) read)
                        .prop("age")
                        .numberValue())
                .isEqualTo(36);
        TypedValue serialized = runtime.getVariableTyped(processInstanceId, "spinOperaton", false);
        assertThat(((org.finos.fluxnova.spin.json.SpinJsonNode) serialized.getValue())
                        .prop("age")
                        .numberValue())
                .isEqualTo(36);
        // and set back via the facade it stays JSON
        runtime.setVariable(processInstanceId, "spinBack", read);
        assertThat(operaton.getVariableTyped(processInstanceId, "spinBack", true)
                        .getType()
                        .getName())
                .isEqualTo("json");
    }

    @Test
    void typedValueSetByForeignReadByOperatonAfterEngineRestart() {
        String name = "restart-" + UUID.randomUUID();
        String url = "jdbc:h2:file:" + Path.of("target", "h2", name).toAbsolutePath() + ";DB_CLOSE_ON_EXIT=FALSE";
        ProcessEngine first = TestEngines.build(name, url);
        String id;
        String serializerBefore;
        try {
            TestEngines.deploy(first, "wait.bpmn", TestEngines.waitingProcess("wait"));
            id = first.getRuntimeService().startProcessInstanceByKey("wait").getId();
            TestEngines.facade(first)
                    .getRuntimeService()
                    .setVariable(
                            id,
                            "customer",
                            Variables.objectValue(ADA)
                                    .serializationDataFormat(JSON)
                                    .create());
            serializerBefore = serializerName(first, id);
        } finally {
            first.close();
        }

        ProcessEngine second = TestEngines.build(name, url);
        try {
            assertThat(serializerName(second, id)).isEqualTo(serializerBefore).isEqualTo("spin://application/json");
            org.operaton.bpm.engine.variable.value.ObjectValue serialized =
                    second.getRuntimeService().getVariableTyped(id, "customer", false);
            assertThat(serialized.getSerializationDataFormat()).isEqualTo(JSON);
            assertThat(serialized.getObjectTypeName()).isEqualTo(Customer.class.getName());
            assertThat(serialized.getValueSerialized()).isEqualTo(ADA_JSON);
            assertThat(second.getRuntimeService().getVariable(id, "customer")).isEqualTo(ADA);
        } finally {
            second.close();
        }
    }

    @Test
    void objectValueWithClassNotOnClasspathFailsLoudly() {
        String ghostJson = "{\"x\":1}";
        runtime.setVariable(
                processInstanceId,
                "ghost",
                Variables.serializedObjectValue(ghostJson)
                        .serializationDataFormat(JSON)
                        .objectTypeName("com.example.NotOnClasspath")
                        .create());

        // the serialized form survives untouched
        ObjectValue serialized = runtime.getVariableTyped(processInstanceId, "ghost", false);
        assertThat(serialized.isDeserialized()).isFalse();
        assertThat(serialized.getObjectTypeName()).isEqualTo("com.example.NotOnClasspath");
        assertThat(serialized.getSerializationDataFormat()).isEqualTo(JSON);
        assertThat(serialized.getValueSerialized()).isEqualTo(ghostJson);

        // deserializing fails as on Operaton, as the foreign exception type
        Throwable operatonFailure =
                catchThrowable(() -> engine.getRuntimeService().getVariable(processInstanceId, "ghost"));
        assertThat(operatonFailure).isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class);
        assertThatThrownBy(() -> runtime.getVariable(processInstanceId, "ghost"))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage(operatonFailure.getMessage())
                .hasMessageContaining("ghost");
    }

    @Test
    void dateKeepsMillisAcrossTimezones() {
        String zone = TimeZone.getDefault().getID();
        // a plain instant, and the second before the 2026 DST switch in Europe/Berlin
        long[] instants = {1_700_000_000_123L, 1_774_745_999_999L, 0L};
        for (int i = 0; i < instants.length; i++) {
            Date date = new Date(instants[i]);
            runtime.setVariable(processInstanceId, "typedDate" + i, Variables.dateValue(date));
            runtime.setVariable(processInstanceId, "rawDate" + i, date);
            for (String variable : new String[] {"typedDate" + i, "rawDate" + i}) {
                Object viaOperaton = engine.getRuntimeService().getVariable(processInstanceId, variable);
                Object viaFacade = runtime.getVariable(processInstanceId, variable);
                assertThat(((Date) viaOperaton).getTime())
                        .as("%s read via Operaton in %s", variable, zone)
                        .isEqualTo(instants[i]);
                assertThat(((Date) viaFacade).getTime())
                        .as("%s read via the facade in %s", variable, zone)
                        .isEqualTo(instants[i]);
            }
        }
    }

    /** Round 3, environment: dates keep their millis when the JVM default zone is not UTC (and has no DST rule). */
    @Test
    void dateRoundTripUnderNonUtcDefaultZone() {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
        try {
            assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Kolkata");
            dateKeepsMillisAcrossTimezones();
        } finally {
            TimeZone.setDefault(original);
        }
    }

    private static String serializerName(ProcessEngine engine, String processInstanceId) {
        VariableInstanceEntity variable = (VariableInstanceEntity) engine.getRuntimeService()
                .createVariableInstanceQuery()
                .processInstanceIdIn(processInstanceId)
                .variableName("customer")
                .singleResult();
        return variable.getSerializerName();
    }

    /** The names of the {@code ValueType} constants of the foreign typed-values library. */
    private static Set<String> valueTypeConstants() {
        Set<String> names = new TreeSet<>();
        for (Field f : ValueType.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) && ValueType.class.isAssignableFrom(f.getType())) {
                names.add(f.getName());
            }
        }
        return names;
    }

    static String describeForeign(TypedValue v) {
        if (v == null) {
            return "no value";
        }
        String type = v.getType() == null ? "untyped" : v.getType().getName();
        String body;
        if (v instanceof FileValue f) {
            body = f.getFilename() + "|" + f.getMimeType() + "|" + f.getEncoding() + "|"
                    + Arrays.toString(bytes(f.getValue()));
        } else if (v instanceof ObjectValue o) {
            body = o.getSerializationDataFormat() + "|" + o.getObjectTypeName() + "|" + o.getValueSerialized() + "|"
                    + (o.isDeserialized() ? o.getValue() : "<not deserialized>");
        } else {
            body = value(v.getValue());
        }
        return type + "|" + body + "|transient=" + v.isTransient();
    }

    static String describeOperaton(org.operaton.bpm.engine.variable.value.TypedValue v) {
        if (v == null) {
            return "no value";
        }
        String type = v.getType() == null ? "untyped" : v.getType().getName();
        String body;
        if (v instanceof org.operaton.bpm.engine.variable.value.FileValue f) {
            body = f.getFilename() + "|" + f.getMimeType() + "|" + f.getEncoding() + "|"
                    + Arrays.toString(bytes(f.getValue()));
        } else if (v instanceof org.operaton.bpm.engine.variable.value.ObjectValue o) {
            body = o.getSerializationDataFormat() + "|" + o.getObjectTypeName() + "|" + o.getValueSerialized() + "|"
                    + (o.isDeserialized() ? o.getValue() : "<not deserialized>");
        } else {
            body = value(v.getValue());
        }
        return type + "|" + body + "|transient=" + v.isTransient();
    }

    private static String value(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof byte[] b) {
            return Arrays.toString(b);
        }
        if (value instanceof Date d) {
            return "millis=" + d.getTime();
        }
        return value + " (" + value.getClass().getName() + ")";
    }

    private static byte[] bytes(InputStream in) {
        if (in == null) {
            return null;
        }
        try (in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
