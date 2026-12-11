/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The registry validates and keeps a snapshot of the caller's {@link ChatChannelConfig}: a later setter call or property refresh
 * on the caller's object must not reach the client (for example by pointing credentials at an unchecked endpoint).
 */
class ChatChannelConfigCopyTest {

    /** Every instance field must be copied, or the registry would run with that field's default instead. */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        ChatChannelConfig original = new ChatChannelConfig();
        ChatChannelConfig defaults = new ChatChannelConfig();
        int fields = 0;
        for (Field field : ChatChannelConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field);
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        ChatChannelConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(15);
        for (Field field : ChatChannelConfig.class.getDeclaredFields()) {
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
    void changingTheCallersConfigAfterConstructionDoesNotChangeWhatTheClientUses() throws ReflectiveOperationException {
        ChatChannelConfig original = valid();
        try (ChatChannelRegistry registry = new ChatChannelRegistry(Map.of("a", original), null)) {
            original.setWebhookUrl("http://evil.test/hook");
            original.setMaxRetries(99);
            Map<String, String> callersHeaders = original.getHeaders();
            original.getHeaders().put("X-Evil", "1");
            original.getHeaders().remove("X-A");
            original.setHeaders(Map.of("X-Other", "2"));

            Field configField = ChatClient.class.getDeclaredField("config");
            configField.setAccessible(true);
            ChatChannelConfig used = (ChatChannelConfig) configField.get(registry.channel("a"));

            assertThat(used).isNotSameAs(original);
            assertThat(used.getWebhookUrl()).isEqualTo("https://hooks.example.test/x");
            assertThat(used.getMaxRetries()).isEqualTo(ChatChannelConfig.DEFAULT_MAX_RETRIES);
            assertThat(used.getHeaders()).isNotSameAs(callersHeaders).containsOnlyKeys("X-A");
        }
    }

    private static ChatChannelConfig valid() {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider("generic-webhook");
        config.setWebhookUrl("https://hooks.example.test/x");
        config.getHeaders().put("X-A", "1");
        return config;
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
            return field.get(new ChatChannelConfig());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
