/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureHandler;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The registry validates and keeps a snapshot of the caller's {@link AwsConnectionConfig}: a later setter call or property refresh
 * on the caller's object must not reach the client (for example by pointing credentials at an unchecked endpoint).
 */
class AwsConnectionConfigCopyTest {

    /** Every instance field must be copied, or the registry would run with that field's default instead. */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        AwsConnectionConfig original = new AwsConnectionConfig();
        AwsConnectionConfig defaults = new AwsConnectionConfig();
        int fields = 0;
        for (Field field : AwsConnectionConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field);
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        AwsConnectionConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(10);
        for (Field field : AwsConnectionConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                Object value = field.get(copy);
                assertThat(value).as(field.getName()).isEqualTo(field.get(original));
                if (value instanceof Map || value instanceof List) {
                    assertThat(value).as(field.getName() + " is not shared").isNotSameAs(field.get(original));
                }
            }
        }
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotChangeWhatTheClientUses() {
        AwsConnectionConfig original = valid();
        try (AwsConnectionRegistry registry =
                new AwsConnectionRegistry(Map.of("a", original), null, DeliveryFailureHandler.logging())) {
            original.setEndpoint("http://evil.test");
            original.setSecretKey("changed");
            original.setMaxConnections(1);

            AwsConnectionConfig used = registry.connection("a").config();

            assertThat(used).isNotSameAs(original);
            assertThat(used.getEndpoint()).isEqualTo("https://sqs.example.test");
            assertThat(used.getSecretKey()).isEqualTo("secret");
            assertThat(used.getMaxConnections()).isEqualTo(50);
        }
    }

    private static AwsConnectionConfig valid() {
        AwsConnectionConfig c = new AwsConnectionConfig();
        c.setEndpoint("https://sqs.example.test");
        c.setRegion("eu-west-1");
        c.setAccessKey("key");
        c.setSecretKey("secret");
        return c;
    }

    private static Object nonDefault(Field field) {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "changed-" + field.getName();
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == int.class || type == Integer.class) {
            return 7;
        }
        if (type == long.class) {
            return 7L;
        }
        if (type == boolean.class) {
            return !(boolean) defaultOf(field);
        }
        if (type == Boolean.class) {
            return Boolean.TRUE;
        }
        if (type == Map.class) {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("k-" + field.getName(), "v");
            return map;
        }
        if (type == List.class) {
            return new ArrayList<>(List.of("changed-" + field.getName()));
        }
        if (type.isEnum()) {
            // the first constant that differs from the field's default
            Object defaultValue = defaultOf(field);
            for (Object constant : type.getEnumConstants()) {
                if (!constant.equals(defaultValue)) {
                    return constant;
                }
            }
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }

    private static Object defaultOf(Field field) {
        try {
            return field.get(new AwsConnectionConfig());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
