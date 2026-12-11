/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The registry validates and keeps a snapshot of the caller's ServiceNowInstanceConfig: a later setter call or property
 * refresh on the caller's object must not change what the client uses, or credentials could go to an endpoint that
 * validation never saw.
 */
class CopySnapshotTest {

    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        ServiceNowInstanceConfig original = new ServiceNowInstanceConfig();
        ServiceNowInstanceConfig defaults = new ServiceNowInstanceConfig();
        int fields = 0;
        for (Field field : ServiceNowInstanceConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field);
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        ServiceNowInstanceConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(19);
        for (Field field : ServiceNowInstanceConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                Object value = field.get(copy);
                assertThat(value).as("copy() keeps " + field.getName()).isEqualTo(field.get(original));
                if (value instanceof Map
                        || value instanceof Collection
                        || value.getClass().isArray()) {
                    assertThat(value)
                            .as(field.getName() + " is a separate object, not shared with the original")
                            .isNotSameAs(field.get(original));
                }
            }
        }
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotChangeWhatTheClientUses() throws Exception {
        ServiceNowInstanceConfig original = serviceNow();
        String before1 = original.getInstanceUrl();
        String before2 = original.getClientSecret();
        List<String> tablesBefore = List.copyOf(original.getAllowedTables());

        ServiceNowRegistry registry = new ServiceNowRegistry(Map.of("itsm", original), null);
        Object client = registry.instance("itsm");
        original.setInstanceUrl("http://evil.example.com");
        original.setClientSecret("stolen");
        List<String> callersTables = original.getAllowedTables();
        original.getAllowedTables().add("sys_user");
        original.getAllowedTables().clear();
        original.setAllowedTables(List.of("cmdb_ci"));

        ServiceNowInstanceConfig used = configOf(client);

        assertThat(used).isNotSameAs(original);
        assertThat(used.getAllowedTables()).isNotSameAs(callersTables).containsExactlyElementsOf(tablesBefore);
        assertThat(used.getInstanceUrl()).isEqualTo(before1).isNotEqualTo(original.getInstanceUrl());
        assertThat(used.getClientSecret()).isEqualTo(before2).isNotEqualTo(original.getClientSecret());
    }

    private static ServiceNowInstanceConfig serviceNow() {
        ServiceNowInstanceConfig config = new ServiceNowInstanceConfig();
        config.setAuth("oauth-client-credentials");
        config.setInstanceUrl("https://acme.service-now.com");
        config.setClientId("id");
        config.setClientSecret("secret");
        config.setAllowedTables(List.of("incident"));
        return config;
    }

    private static Object nonDefault(Field field) {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "changed-" + field.getName();
        }
        if (type == boolean.class) {
            return true;
        }
        if (type == int.class) {
            return 77;
        }
        if (type == long.class) {
            return 7_777L;
        }
        if (type == Duration.class) {
            return Duration.ofSeconds(4_321);
        }
        if (type == Integer.class) {
            return 55;
        }
        if (type == Map.class) {
            return new java.util.LinkedHashMap<>(Map.of("X-Changed", "changed-" + field.getName()));
        }
        if (type == List.class) {
            return new ArrayList<>(List.of("changed-" + field.getName()));
        }
        throw new AssertionError("extend this test for the type of " + field.getName() + ": " + type);
    }

    /** The config object the client holds: found by walking the client's own fields. */
    private static ServiceNowInstanceConfig configOf(Object root) throws IllegalAccessException {
        ServiceNowInstanceConfig found = search(root, new IdentityHashMap<>(), 0);
        assertThat(found).as("the client holds its configuration").isNotNull();
        return found;
    }

    private static ServiceNowInstanceConfig search(Object node, IdentityHashMap<Object, Boolean> seen, int depth)
            throws IllegalAccessException {
        if (node == null || depth > 5 || seen.put(node, true) != null) {
            return null;
        }
        if (node instanceof ServiceNowInstanceConfig config) {
            return config;
        }
        if (node instanceof Enum<?> || !node.getClass().getName().startsWith("io.github.kthoms")) {
            return null;
        }
        for (Class<?> c = node.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                    continue;
                }
                field.setAccessible(true);
                ServiceNowInstanceConfig hit = search(field.get(node), seen, depth + 1);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }
}
