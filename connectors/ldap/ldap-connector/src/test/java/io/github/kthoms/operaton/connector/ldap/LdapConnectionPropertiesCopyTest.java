/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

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
 * The registry validates and keeps a snapshot of the caller's {@link LdapConnectionProperties}: a later setter call or property refresh
 * on the caller's object must not reach the client (for example by pointing credentials at an unchecked endpoint).
 */
class LdapConnectionPropertiesCopyTest {

    /** Every instance field must be copied, or the registry would run with that field's default instead. */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        LdapConnectionProperties original = new LdapConnectionProperties();
        LdapConnectionProperties defaults = new LdapConnectionProperties();
        int fields = 0;
        for (Field field : LdapConnectionProperties.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field);
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        LdapConnectionProperties copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(15);
        for (Field field : LdapConnectionProperties.class.getDeclaredFields()) {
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
        LdapConnectionProperties original = valid();
        try (LdapConnectionRegistry registry = new LdapConnectionRegistry(Map.of("a", original))) {
            original.setUrl("ldap://evil.test:389");
            original.setBindPassword("changed");
            original.setVerifyHostname(false);
            original.setDefaultSizeLimit(1);

            LdapConnectionProperties used = registry.settings("a");

            assertThat(used).isNotSameAs(original);
            assertThat(used.getUrl()).isEqualTo("ldaps://localhost:1");
            assertThat(used.getBindPassword()).isEqualTo("secret");
            assertThat(used.isVerifyHostname()).isTrue();
            assertThat(used.getDefaultSizeLimit()).isEqualTo(1000);
        }
    }

    private static LdapConnectionProperties valid() {
        LdapConnectionProperties p = new LdapConnectionProperties();
        p.setUrl("ldaps://localhost:1");
        p.setBindDn("cn=svc");
        p.setBindPassword("secret");
        p.setVerifyOnStartup(false);
        return p;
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
            return field.get(new LdapConnectionProperties());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
