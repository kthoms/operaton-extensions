/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The server validates and keeps a snapshot of the caller's {@link McpServerConfig}: a later setter call or property
 * refresh on the caller's object must not reach the running server.
 */
class McpServerConfigCopyTest {

    /** Every instance field, of the config and of its nested tools, inputs and clients, must be copied. */
    @Test
    void copyCarriesEveryInstanceField() throws ReflectiveOperationException {
        McpServerConfig original = new McpServerConfig();
        int fields = fill(original);
        McpServerConfig.Tool tool = original.getTools().values().iterator().next();
        int toolFields = fill(tool);
        int inputFields = fill(tool.getInputs().values().iterator().next());
        int clientFields = fill(original.getClients().values().iterator().next());

        McpServerConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(13);
        assertThat(toolFields).isEqualTo(5);
        assertThat(inputFields).isEqualTo(3);
        assertThat(clientFields).isEqualTo(2);
        assertSameFields(original, copy);
    }

    private static int fill(Object target) throws ReflectiveOperationException {
        Object defaults = target.getClass().getDeclaredConstructor().newInstance();
        int fields = 0;
        for (Field field : target.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field, field.get(defaults));
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(target, changed);
            fields++;
        }
        return fields;
    }

    private static void assertSameFields(Object original, Object copy) throws ReflectiveOperationException {
        for (Field field : original.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object expected = field.get(original);
            Object actual = field.get(copy);
            String name = original.getClass().getSimpleName() + "." + field.getName();
            if (expected instanceof Map<?, ?> map) {
                assertThat(actual).as(name + " is not shared").isNotSameAs(expected);
                Map<?, ?> copied = (Map<?, ?>) actual;
                assertThat(copied.keySet()).as(name).isEqualTo(map.keySet());
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    Object value = entry.getValue();
                    Object copiedValue = copied.get(entry.getKey());
                    assertThat(copiedValue).as(name + " entry is not shared").isNotSameAs(value);
                    assertSameFields(value, copiedValue);
                }
            } else if (expected instanceof List<?>) {
                assertThat(actual).as(name).isEqualTo(expected).isNotSameAs(expected);
            } else {
                assertThat(actual).as(name).isEqualTo(expected);
            }
        }
    }

    @Test
    void changingTheCallersConfigAfterCopyingDoesNotChangeTheSnapshot() {
        McpServerConfig original = valid();
        McpServerConfig snapshot = original.copy();

        original.setName("changed");
        original.setStatusTool(false);
        original.getTools().get("place_order").setProcessDefinitionKey("other");
        original.getTools().get("place_order").getOutputVariables().add("secret");
        original.getTools().get("place_order").getInputs().get("sku").setType("object");
        original.getBearerTokens().add("added");
        original.getClients().get("partner").setToken("changed");
        original.getClients().get("partner").getTools().add("other");
        original.setAllowAnonymous(true);

        assertThat(snapshot.getName()).isEqualTo("Demo");
        assertThat(snapshot.isStatusTool()).isTrue();
        McpServerConfig.Tool tool = snapshot.getTools().get("place_order");
        assertThat(tool.getProcessDefinitionKey()).isEqualTo("order");
        assertThat(tool.getOutputVariables()).containsExactly("result");
        assertThat(tool.getInputs().get("sku").getType()).isEqualTo("string");
        assertThat(snapshot.getBearerTokens()).containsExactly("t1");
        assertThat(snapshot.getClients().get("partner").getToken()).isEqualTo("p");
        assertThat(snapshot.getClients().get("partner").getTools()).containsExactly("place_order");
        assertThat(snapshot.isAllowAnonymous()).isFalse();
        snapshot.validate();
    }

    private static McpServerConfig valid() {
        McpServerConfig config = new McpServerConfig();
        config.setName("Demo");
        config.setBearerTokens(List.of("t1"));
        McpServerConfig.Tool tool = new McpServerConfig.Tool();
        tool.setProcessDefinitionKey("order");
        tool.setDescription("Places an order");
        tool.setOutputVariables(List.of("result"));
        McpServerConfig.Input input = new McpServerConfig.Input();
        input.setDescription("the sku");
        tool.getInputs().put("sku", input);
        config.getTools().put("place_order", tool);
        McpServerConfig.Client partner = new McpServerConfig.Client();
        partner.setToken("p");
        partner.setTools(List.of("place_order"));
        config.getClients().put("partner", partner);
        return config;
    }

    private static Object nonDefault(Field field, Object defaultValue) throws ReflectiveOperationException {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "changed-" + field.getName();
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == boolean.class) {
            return !(boolean) defaultValue;
        }
        if (type == int.class) {
            return (int) defaultValue + 1;
        }
        if (type == List.class) {
            return new ArrayList<>(List.of("changed-" + field.getName()));
        }
        if (type == Map.class) {
            Class<?> valueType = (Class<?>) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[1];
            Object nested = valueType.getDeclaredConstructor().newInstance();
            fill(nested);
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("k-" + field.getName(), nested);
            return map;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }
}
