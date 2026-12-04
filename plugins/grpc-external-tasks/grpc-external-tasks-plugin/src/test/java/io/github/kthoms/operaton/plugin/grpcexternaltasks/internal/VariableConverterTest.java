/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.TestEngine;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.TypedValue;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/** The conversion between the engine's typed values and the messages, at the boundaries of every type. */
class VariableConverterTest {

    static TestEngine env;
    static VariableConverter converter;

    @BeforeAll
    static void start() {
        env = TestEngine.start();
        converter = new VariableConverter(
                env.engine.getProcessEngineConfiguration().getValueTypeResolver(), Set.of("java.util.ArrayList"));
    }

    @AfterAll
    static void stop() {
        env.close();
    }

    private static TypedValue tv(String type, Object value) {
        return TypedValue.newBuilder()
                .setType(type)
                .setValue(WireValues.pack(value))
                .build();
    }

    private static RequestException refused(String type, Object value) {
        return refused(tv(type, value));
    }

    private static RequestException refused(TypedValue message) {
        Throwable t = null;
        try {
            converter.toEngine(Map.of("v", message), "variables");
        } catch (RequestException e) {
            t = e;
        }
        assertThat(t).isInstanceOf(RequestException.class);
        RequestException e = (RequestException) t;
        assertThat(e.code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        return e;
    }

    private static Object value(String type, Object value) {
        return converter.toEngine(Map.of("v", tv(type, value)), "variables").getValue("v", Object.class);
    }

    @Test
    void numbersAreConvertedOnlyWhenTheyFitTheType() {
        assertThat(value("Short", 32767)).isEqualTo((short) 32767);
        assertThat(value("Integer", 2147483647L)).isEqualTo(2147483647);
        assertThat(value("Long", 3)).isEqualTo(3L);
        assertThat(value("Double", 3)).isEqualTo(3.0d);
        assertThat(value("Double", 1.5f)).isEqualTo(1.5d);
        assertThat(value("integer", 4)).isEqualTo(4); // the type name is not case sensitive in its first letter
        assertThat(value("Null", null)).isNull();

        refused("Short", 32768);
        refused("Short", -32769);
        refused("Integer", 2147483648L);
        refused("Integer", -2147483649L);
        refused("Long", 1.5d);
        refused("Integer", 1.0d);
        refused("Double", "1.5");
        refused("Boolean", 1);
        refused("String", 1);
        refused("Date", "2023-11-14");
        refused("Bytes", "abc");
    }

    @Test
    void anAbstractUnknownOrMismatchedTypeIsRefused() {
        refused("Number", 1);
        refused("NoSuchType", "x");
        refused(TypedValue.newBuilder()
                .setType("Json")
                .setValue(WireValues.pack(5))
                .build());
    }

    @Test
    void anObjectNeedsAnAllowedClassAndAFormatThatIsNotJavaSerialization() {
        TypedValue allowed = object("java.util.ArrayList", "application/json", "[1]");
        VariableMap map = converter.toEngine(Map.of("v", allowed), "variables");
        assertThat(map.getValueTyped("v").getType().getName()).isEqualTo("object");

        refused(object("java.util.HashMap", "application/json", "{}"));
        refused(object("java.util.ArrayList", "application/x-java-serialized-object", "rO0AB"));
        refused(TypedValue.newBuilder()
                .setType("Object")
                .setValue(WireValues.pack("[1]"))
                .putValueInfo("objectTypeName", WireValues.pack("java.util.ArrayList"))
                .build());
        refused(TypedValue.newBuilder()
                .setType("Object")
                .setValue(WireValues.pack("[1]"))
                .build());
        refused(TypedValue.newBuilder()
                .setType("Object")
                .setValue(WireValues.pack(5))
                .putValueInfo("objectTypeName", WireValues.pack("java.util.ArrayList"))
                .putValueInfo("serializationDataFormat", WireValues.pack("application/json"))
                .build());
    }

    @Test
    void withoutAnAllowListNoObjectIsAccepted() {
        VariableConverter strict =
                new VariableConverter(env.engine.getProcessEngineConfiguration().getValueTypeResolver(), Set.of());
        assertThatThrownBy(() -> strict.toEngine(
                        Map.of("v", object("java.util.ArrayList", "application/json", "[1]")), "variables"))
                .isInstanceOf(RequestException.class);
    }

    @Test
    void untypedValuesAreInferredButMapsAndListsNeedAType() {
        VariableMap map = converter.toEngine(
                Map.of(
                        "text",
                                TypedValue.newBuilder()
                                        .setValue(WireValues.pack("a"))
                                        .build(),
                        "number",
                                TypedValue.newBuilder()
                                        .setValue(WireValues.pack(5L))
                                        .build(),
                        "nothing", TypedValue.newBuilder().build()),
                "variables");
        assertThat(map.getValue("text", String.class)).isEqualTo("a");
        assertThat(map.getValue("number", Long.class)).isEqualTo(5L);
        assertThat(map.getValue("nothing", Object.class)).isNull();
        refused(TypedValue.newBuilder().setValue(WireValues.pack(List.of("a"))).build());
        refused(TypedValue.newBuilder()
                .setValue(WireValues.pack(Map.of("a", "b")))
                .build());
    }

    @Test
    void theTransientFlagIsKept() {
        VariableMap map = converter.toEngine(
                Map.of(
                        "v",
                        TypedValue.newBuilder()
                                .setType("String")
                                .setValue(WireValues.pack("a"))
                                .putValueInfo("transient", WireValues.pack(true))
                                .build()),
                "variables");
        assertThat(map.getValueTyped("v").isTransient()).isTrue();
    }

    @Test
    void aVariableWithoutANameIsRefused() {
        assertThatThrownBy(() -> converter.toEngine(Map.of("", tv("String", "x")), "variables"))
                .isInstanceOf(RequestException.class)
                .hasMessageContaining("without a name");
    }

    @Test
    void aValueThatCannotBeSentNamesTheVariableAndTheClassNotTheValue() {
        org.operaton.bpm.engine.variable.value.TypedValue unsupported =
                Variables.untypedValue(new StringBuilder("secret"));

        assertThatThrownBy(() -> converter.toMessage(unsupported))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret");
        VariableMap map = Variables.createVariables().putValueTyped("odd", unsupported);
        assertThatThrownBy(() -> converter.toMessages(map))
                .isInstanceOfSatisfying(
                        VariableConverter.VariableEncodingException.class,
                        e -> assertThat(e.variableName()).isEqualTo("odd"))
                .hasMessageContaining("'odd'")
                .hasMessageNotContaining("secret");
    }

    private static TypedValue object(String className, String format, String serialized) {
        return TypedValue.newBuilder()
                .setType("Object")
                .setValue(WireValues.pack(serialized))
                .putValueInfo("objectTypeName", WireValues.pack(className))
                .putValueInfo("serializationDataFormat", WireValues.pack(format))
                .build();
    }
}
