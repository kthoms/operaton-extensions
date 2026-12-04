/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.graphqlapi.internal.VariableConverter;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.VariableConverter.ValueType;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.TypedValue;

class VariableConverterTest {

    private static final Set<String> NONE = Set.of();

    private static Map<String, Object> convert(List<Map<String, Object>> inputs) {
        return VariableConverter.toEngineVariables(inputs, NONE);
    }

    private static Map<String, Object> input(String key, String value, String type) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("value", value);
        if (type != null) {
            m.put("valueType", type);
        }
        return m;
    }

    @Test
    void convertsEveryInputTypeToTheMatchingEngineValue() {
        Map<String, Object> result = convert(List.of(
                input("s", "text", null),
                input("i", "7", "INTEGER"),
                input("l", "9000000000", "LONG"),
                input("sh", "3", "SHORT"),
                input("d", "1.5", "DOUBLE"),
                input("b", "false", "BOOLEAN"),
                input("t", "2026-01-02T03:04:05Z", "DATE"),
                input("n", null, "NULL")));

        assertThat(result.get("s")).isEqualTo(Variables.stringValue("text"));
        assertThat(((TypedValue) result.get("i")).getValue()).isEqualTo(7);
        assertThat(((TypedValue) result.get("l")).getValue()).isEqualTo(9_000_000_000L);
        assertThat(((TypedValue) result.get("sh")).getValue()).isEqualTo((short) 3);
        assertThat(((TypedValue) result.get("d")).getValue()).isEqualTo(1.5);
        assertThat(((TypedValue) result.get("b")).getValue()).isEqualTo(false);
        assertThat(((TypedValue) result.get("t")).getValue())
                .isEqualTo(Date.from(Instant.parse("2026-01-02T03:04:05Z")));
        assertThat(((TypedValue) result.get("n")).getValue()).isNull();
    }

    @Test
    void nullValueOfATypeIsATypedNull() {
        Map<String, Object> result = convert(List.of(input("i", null, "INTEGER")));

        assertThat(((TypedValue) result.get("i")).getType().getName()).isEqualTo("integer");
        assertThat(((TypedValue) result.get("i")).getValue()).isNull();
    }

    @Test
    void noInputMeansNoVariables() {
        assertThat(convert(null)).isEmpty();
    }

    @Test
    void rejectsInvalidValuesWithTheVariableNameAndType() {
        assertThatThrownBy(() -> convert(List.of(input("a", "x", "INTEGER"))))
                .isInstanceOf(GraphQlApiArgumentException.class)
                .hasMessageContaining("variable 'a'")
                .hasMessageContaining("not a valid INTEGER");
        assertThatThrownBy(() -> convert(List.of(input("a", "yes", "BOOLEAN"))))
                .hasMessageContaining("not a valid BOOLEAN");
        assertThatThrownBy(() -> convert(List.of(input("a", "tomorrow", "DATE"))))
                .hasMessageContaining("not a valid DATE");
        assertThatThrownBy(() -> convert(List.of(input("a", "x", "FILE"))))
                .hasMessageContaining("cannot be set through the API");
    }

    @Test
    void rejectsADuplicateKey() {
        assertThatThrownBy(() -> convert(List.of(input("a", "1", null), input("a", "2", null))))
                .hasMessageContaining("variable 'a' is given more than once");
    }

    private static Map<String, Object> object(String type, String format) {
        Map<String, Object> m = input("o", "{\"a\":1}", "OBJECT");
        m.put("serializationDataFormat", format);
        m.put("objectTypeName", type);
        return m;
    }

    @Test
    void anObjectNeedsItsSerializationMetadata() {
        assertThatThrownBy(() -> convert(List.of(input("o", "{}", "OBJECT"))))
                .isInstanceOf(GraphQlApiArgumentException.class)
                .hasMessageContaining("an OBJECT needs value, serializationDataFormat and objectTypeName");
    }

    @Test
    void anObjectOfAnAllowedTypeIsConverted() {
        Map<String, Object> result = VariableConverter.toEngineVariables(
                List.of(object("java.util.HashMap", "application/json")), Set.of("java.util.HashMap"));

        VariableConverter.VariableView view = VariableConverter.view("o", (TypedValue) result.get("o"));
        assertThat(view.valueType()).isEqualTo(ValueType.OBJECT);
        assertThat(view.value()).isEqualTo("{\"a\":1}");
        assertThat(view.serializationDataFormat()).isEqualTo("application/json");
        assertThat(view.objectTypeName()).isEqualTo("java.util.HashMap");
    }

    @Test
    void anObjectOfAnyOtherTypeIsRejected() {
        assertThatThrownBy(() -> convert(List.of(object("java.util.HashMap", "application/json"))))
                .isInstanceOf(GraphQlApiArgumentException.class)
                .hasMessage("variable 'o': objects of the type 'java.util.HashMap' are not accepted; the API accepts"
                        + " OBJECT input only for the types configured in allowedObjectTypes");
        assertThatThrownBy(() -> VariableConverter.toEngineVariables(
                        List.of(object("java.util.ArrayList", "application/json")), Set.of("java.util.HashMap")))
                .isInstanceOf(GraphQlApiArgumentException.class)
                .hasMessageContaining("'java.util.ArrayList' are not accepted");
    }

    @Test
    void javaSerializationIsNeverAcceptedEvenForAnAllowedType() {
        for (String format : List.of("application/x-java-serialized-object", "Application/X-Java-Serialized-Object")) {
            assertThatThrownBy(() -> VariableConverter.toEngineVariables(
                            List.of(object("java.util.HashMap", format)), Set.of("java.util.HashMap")))
                    .isInstanceOf(GraphQlApiArgumentException.class)
                    .hasMessage("variable 'o': Java serialization is never accepted for an OBJECT");
        }
    }

    @Test
    void viewsRenderValuesAsText() {
        assertThat(VariableConverter.view("d", Variables.dateValue(Date.from(Instant.parse("2026-01-02T03:04:05Z"))))
                        .value())
                .isEqualTo("2026-01-02T03:04:05Z");
        assertThat(VariableConverter.view("b", Variables.byteArrayValue(new byte[] {1, 2, 3}))
                        .value())
                .isEqualTo("AQID");
        assertThat(VariableConverter.view("n", Variables.untypedNullValue()).valueType())
                .isEqualTo(ValueType.NULL);
        assertThat(VariableConverter.view("n", Variables.untypedNullValue()).value())
                .isNull();
        assertThat(VariableConverter.view("l", Variables.longValue(5L)).valueType())
                .isEqualTo(ValueType.LONG);
    }
}
