/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.server;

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
 * The server validates and keeps a snapshot of the caller's {@link A2aServerConfig}: a later setter call or property
 * refresh on the caller's object must not reach the running server.
 */
class A2aServerConfigCopyTest {

    /** Every instance field, of the config and of its nested skills and clients, must be copied. */
    @Test
    void copyCarriesEveryInstanceField() throws ReflectiveOperationException {
        A2aServerConfig original = new A2aServerConfig();
        int fields = fill(original);
        int skillFields = fill(original.getSkills().values().iterator().next());
        int clientFields = fill(original.getClients().values().iterator().next());

        A2aServerConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(14);
        assertThat(skillFields).isEqualTo(7);
        assertThat(clientFields).isEqualTo(1);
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
            Object changed = nonDefault(field);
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
        A2aServerConfig original = valid();
        A2aServerConfig snapshot = original.copy();

        original.setName("changed");
        original.setPublicUrl("http://evil.test");
        original.getSkills().get("echo").setProcessDefinitionKey("other");
        original.getSkills().get("echo").getOutputVariables().add("secret");
        original.getBearerTokens().add("added");
        original.getClients().get("partner").setToken("changed");
        original.setAllowAnonymous(true);

        assertThat(snapshot.getName()).isEqualTo("agent");
        assertThat(snapshot.getPublicUrl()).isNull();
        assertThat(snapshot.getSkills().get("echo").getProcessDefinitionKey()).isEqualTo("echo-process");
        assertThat(snapshot.getSkills().get("echo").getOutputVariables()).containsExactly("result");
        assertThat(snapshot.getBearerTokens()).containsExactly("t1");
        assertThat(snapshot.getClients().get("partner").getToken()).isEqualTo("p");
        assertThat(snapshot.isAllowAnonymous()).isFalse();
        snapshot.validate();
    }

    private static A2aServerConfig valid() {
        A2aServerConfig config = new A2aServerConfig();
        config.setName("agent");
        config.setDescription("d");
        config.setBearerTokens(List.of("t1"));
        A2aServerConfig.Skill skill = new A2aServerConfig.Skill();
        skill.setProcessDefinitionKey("echo-process");
        skill.setDescription("echo");
        skill.setOutputVariables(List.of("result"));
        config.getSkills().put("echo", skill);
        A2aServerConfig.Client partner = new A2aServerConfig.Client();
        partner.setToken("p");
        config.getClients().put("partner", partner);
        return config;
    }

    private static Object nonDefault(Field field) throws ReflectiveOperationException {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "changed-" + field.getName();
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == boolean.class) {
            return true;
        }
        if (type == int.class) {
            // within the allowed range of string-variable-limit, the only int setting
            return 1234;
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
