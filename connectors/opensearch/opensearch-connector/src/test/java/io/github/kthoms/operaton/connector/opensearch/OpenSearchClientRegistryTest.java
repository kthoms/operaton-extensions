/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Validation and name resolution; nothing here connects to a server. */
class OpenSearchClientRegistryTest {

    private static OpenSearchConnectionProperties props(String uri) {
        OpenSearchConnectionProperties p = new OpenSearchConnectionProperties();
        p.setUris(List.of(uri));
        return p;
    }

    @Test
    void anUnnamedCallUsesDefaultOrTheOnlyConnection() {
        OpenSearchClientRegistry both = new OpenSearchClientRegistry(
                Map.of("default", props("http://localhost:9200"), "other", props("http://localhost:9201")));
        assertThat(both.connection(null).name()).isEqualTo("default");
        assertThat(both.connection(" ").name()).isEqualTo("default");
        assertThat(both.connection("other").name()).isEqualTo("other");

        OpenSearchClientRegistry one = new OpenSearchClientRegistry(Map.of("only", props("http://localhost:9200")));
        assertThat(one.connection(null).name()).isEqualTo("only");
    }

    @Test
    void ambiguousAndUnknownNamesFail() {
        Map<String, OpenSearchConnectionProperties> two = new LinkedHashMap<>();
        two.put("a", props("http://localhost:9200"));
        two.put("b", props("http://localhost:9201"));
        OpenSearchClientRegistry registry = new OpenSearchClientRegistry(two);

        assertThatThrownBy(() -> registry.connection(null)).hasMessageContaining("no connection called 'default'");
        assertThatThrownBy(() -> registry.connection("c")).hasMessageContaining("Unknown OpenSearch connection 'c'");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of()).connection(null))
                .hasMessageContaining("No OpenSearch connections");
    }

    @Test
    void invalidSettingsFailAtConstruction() {
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", new OpenSearchConnectionProperties())))
                .hasMessageContaining("at least one URI");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", props("localhost:9200"))))
                .hasMessageContaining("invalid URI");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", props("http://user:pw@localhost:9200"))))
                .hasMessageContaining("credentials must not be part of a URI");

        OpenSearchConnectionProperties tlsOnHttp = props("http://localhost:9200");
        tlsOnHttp.setInsecureSkipVerify(true);
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", tlsOnHttp)))
                .hasMessageContaining("no URI is https");

        OpenSearchConnectionProperties storeOnHttp = props("http://localhost:9200");
        storeOnHttp.setTrustStore("/etc/ca.p12");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", storeOnHttp)))
                .hasMessageContaining("no URI is https");

        OpenSearchConnectionProperties noPassword = props("http://localhost:9200");
        noPassword.setUsername("u");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", noPassword)))
                .hasMessageContaining("'password' is not");

        OpenSearchConnectionProperties noUser = props("http://localhost:9200");
        noUser.setPassword("p");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", noUser)))
                .hasMessageContaining("'username' is not");

        OpenSearchConnectionProperties badRefresh = props("http://localhost:9200");
        badRefresh.setRefresh("sometimes");
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", badRefresh)))
                .hasMessageContaining("refresh must be");

        OpenSearchConnectionProperties badSize = props("http://localhost:9200");
        badSize.setDefaultSize(20_000);
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", badSize)))
                .hasMessageContaining("default-size");

        OpenSearchConnectionProperties badTimeout = props("http://localhost:9200");
        badTimeout.setRequestTimeout(Duration.ZERO);
        assertThatThrownBy(() -> new OpenSearchClientRegistry(Map.of("x", badTimeout)))
                .hasMessageContaining("request-timeout must be positive");
    }

    @Test
    void theConnectionKeepsItsDefaults() {
        OpenSearchConnectionProperties p = props("http://localhost:9200");
        p.setDefaultIndex("orders");
        p.setRefresh("wait_for");
        p.setDefaultSize(25);
        OpenSearchConnection connection = new OpenSearchClientRegistry(Map.of("x", p)).connection("x");

        assertThat(connection.defaultIndex()).isEqualTo("orders");
        assertThat(connection.refresh()).isEqualTo("wait_for");
        assertThat(connection.defaultSize()).isEqualTo(25);
        assertThat(connection.maxSize()).isEqualTo(10_000);
        assertThat(connection.toString()).doesNotContain("localhost");
    }

    @Test
    void aNullEntryIsRefused() {
        Map<String, OpenSearchConnectionProperties> withNull = new LinkedHashMap<>();
        withNull.put("broken", null);

        assertThatThrownBy(() -> new OpenSearchClientRegistry(withNull))
                .isInstanceOf(OpenSearchConnectorException.class)
                .hasMessageContaining("Connection 'broken' has no settings");
    }

    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        OpenSearchConnectionProperties original = new OpenSearchConnectionProperties();
        OpenSearchConnectionProperties defaults = new OpenSearchConnectionProperties();
        int fields = 0;
        for (Field field : OpenSearchConnectionProperties.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field.getType());
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        OpenSearchConnectionProperties copy = original.copy();

        // a new field must be added to copy(): this count fails first and points here
        assertThat(fields).isEqualTo(18);
        assertThat(copy).isNotSameAs(original);
        for (Field field : OpenSearchConnectionProperties.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
        assertThat(copy.getUris()).isNotSameAs(original.getUris());
        original.getUris().add("http://elsewhere:9200");
        assertThat(copy.getUris()).containsExactly("http://changed:9200");
    }

    private static Object nonDefault(Class<?> type) {
        if (type == String.class) {
            return "changed";
        }
        if (type == int.class) {
            return 7;
        }
        if (type == long.class) {
            return 77L;
        }
        if (type == boolean.class) {
            return true;
        }
        if (type == Duration.class) {
            return Duration.ofSeconds(42);
        }
        if (type == List.class) {
            return new java.util.ArrayList<>(List.of("http://changed:9200"));
        }
        throw new IllegalStateException("no test value for a field of type " + type + ": extend nonDefault and copy()");
    }
}
