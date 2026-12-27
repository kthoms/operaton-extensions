/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.finos.fluxnova.bpm.engine.variable.Variables;
import org.finos.fluxnova.bpm.engine.variable.type.ValueType;
import org.finos.fluxnova.bpm.engine.variable.value.TypedValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.spin.plugin.variable.SpinValues;

/**
 * The transient flag survives the conversion of every value type, both ways (unit level, no engine): a value marked
 * transient that became persistent would be written to the database.
 */
class ValuesTransientTest {

    /** One value of every Fluxnova 7 value type (the untyped value and Spin objects included), each with both flags. */
    static Stream<Arguments> foreignValues() {
        List<Arguments> rows = new ArrayList<>();
        for (boolean isTransient : new boolean[] {true, false}) {
            rows.add(Arguments.of("untyped", Variables.untypedValue("raw", isTransient), isTransient));
            rows.add(Arguments.of("null", Variables.untypedNullValue(isTransient), isTransient));
            rows.add(Arguments.of("boolean", Variables.booleanValue(true, isTransient), isTransient));
            rows.add(Arguments.of("short", Variables.shortValue((short) 7, isTransient), isTransient));
            rows.add(Arguments.of("integer", Variables.integerValue(42, isTransient), isTransient));
            rows.add(Arguments.of("long", Variables.longValue(42L, isTransient), isTransient));
            rows.add(Arguments.of("double", Variables.doubleValue(1.5, isTransient), isTransient));
            rows.add(Arguments.of("string", Variables.stringValue("s", isTransient), isTransient));
            rows.add(Arguments.of("date", Variables.dateValue(new Date(1700000000123L), isTransient), isTransient));
            rows.add(Arguments.of("bytes", Variables.byteArrayValue(new byte[] {1, 2}, isTransient), isTransient));
            rows.add(Arguments.of(
                    "number",
                    ValueType.NUMBER.createValue(12.5, java.util.Map.of(ValueType.VALUE_INFO_TRANSIENT, isTransient)),
                    isTransient));
            rows.add(Arguments.of(
                    "object",
                    Variables.objectValue(List.of("a"), isTransient)
                            .serializationDataFormat("application/x-java-serialized-object")
                            .create(),
                    isTransient));
            rows.add(Arguments.of(
                    "object (serialized)",
                    Variables.serializedObjectValue("{}", isTransient)
                            .serializationDataFormat("application/json")
                            .objectTypeName("com.example.Customer")
                            .create(),
                    isTransient));
            rows.add(Arguments.of(
                    "file",
                    Variables.fileValue("a.txt", isTransient)
                            .file("hi".getBytes(StandardCharsets.UTF_8))
                            .mimeType("text/plain")
                            .encoding("UTF-8")
                            .create(),
                    isTransient));
            rows.add(Arguments.of(
                    "spin json",
                    Variables.untypedValue(org.finos.fluxnova.spin.Spin.JSON("{\"a\":1}"), isTransient),
                    isTransient));
        }
        return rows.stream();
    }

    @ParameterizedTest(name = "{0}, transient={2}")
    @MethodSource("foreignValues")
    void theTransientFlagSurvivesBothWays(String name, TypedValue foreign, boolean isTransient) {
        org.operaton.bpm.engine.variable.value.TypedValue operaton = Values.toOperaton(foreign);
        assertThat(operaton.isTransient()).as("%s towards Operaton", name).isEqualTo(isTransient);
        TypedValue back = Values.toForeign(operaton);
        assertThat(back.isTransient()).as("%s back", name).isEqualTo(isTransient);
        if (foreign.getType() != null) {
            assertThat(back.getType().getName())
                    .as("%s type", name)
                    .isEqualTo(foreign.getType().getName());
        }
    }

    /** Operaton's Spin values (no Fluxnova 7 counterpart in the engine API) keep the flag too. */
    @Test
    void operatonSpinValuesKeepTheTransientFlag() {
        for (boolean isTransient : new boolean[] {true, false}) {
            TypedValue json = Values.toForeign(
                    SpinValues.jsonValue("{\"a\":1}", isTransient).create());
            assertThat(json.isTransient()).isEqualTo(isTransient);
            assertThat(json.getValue()).isInstanceOf(org.finos.fluxnova.spin.json.SpinJsonNode.class);
            assertThat(json.getValue().toString()).isEqualTo("{\"a\":1}");
            org.operaton.bpm.engine.variable.value.TypedValue again = Values.toOperaton(json);
            assertThat(again.getType().getName()).isEqualTo("json");
            assertThat(again.isTransient()).isEqualTo(isTransient);
        }
    }

    /** Every value type both libraries declare is covered by a row above (a new one fails here first). */
    @Test
    void everyValueTypeHasARow() {
        Set<String> covered = new TreeSet<>();
        foreignValues().forEach(a -> {
            TypedValue value = (TypedValue) a.get()[1];
            if (value.getType() != null) {
                covered.add(value.getType().getName());
            }
        });
        Set<String> declared = new TreeSet<>();
        for (java.lang.reflect.Field field : ValueType.class.getFields()) {
            if (ValueType.class.isAssignableFrom(field.getType())) {
                try {
                    declared.add(((ValueType) field.get(null)).getName());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        assertThat(covered).containsAll(declared);
    }

    @Test
    void aSingleUnconvertibleVariableFailsTheWholeMap() {
        // a value type the bridge does not convert is never dropped from a variable map: the conversion fails, naming
        // it
        org.operaton.bpm.engine.variable.VariableMap map = org.operaton.bpm.engine.variable.Variables.createVariables()
                .putValue("fine", "ok")
                .putValueTyped("custom", new CustomTypedValue());
        assertThatThrownBy(() -> Values.toForeign(map))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'custom-type'");
    }

    /** A typed value of a type neither typed-values library declares. */
    private static final class CustomTypedValue implements org.operaton.bpm.engine.variable.value.TypedValue {
        @Override
        public Object getValue() {
            return "x";
        }

        @Override
        public org.operaton.bpm.engine.variable.type.ValueType getType() {
            return new org.operaton.bpm.engine.variable.impl.type.PrimitiveValueTypeImpl("custom-type", String.class) {
                @Override
                public org.operaton.bpm.engine.variable.value.TypedValue createValue(
                        Object value, java.util.Map<String, Object> valueInfo) {
                    throw new UnsupportedOperationException("not implemented: test fixture");
                }
            };
        }

        @Override
        public boolean isTransient() {
            return false;
        }
    }

    @Test
    void aSpinValueOfAnUnknownDataFormatFailsLoudly() {
        assertThatThrownBy(() -> SpinConversions.toOperatonValue(new UnknownSpin(), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("data format 'application/x-unknown'");
    }

    /** A Spin object of a data format the bridge does not convert. */
    private static final class UnknownSpin extends org.finos.fluxnova.spin.Spin<UnknownSpin> {
        @Override
        public String getDataFormatName() {
            return "application/x-unknown";
        }

        @Override
        public Object unwrap() {
            return this;
        }

        @Override
        public String toString() {
            return "?";
        }

        @Override
        public void writeToWriter(java.io.Writer writer) {
            throw new UnsupportedOperationException("not implemented: test fixture");
        }

        @Override
        public <C> C mapTo(Class<C> type) {
            throw new UnsupportedOperationException("not implemented: test fixture");
        }

        @Override
        public <C> C mapTo(String type) {
            throw new UnsupportedOperationException("not implemented: test fixture");
        }
    }
}
