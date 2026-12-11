/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The configuration is validated at startup: every invalid value stops the engine with a message naming it. */
class ConfigTest {

    private static NotionWorkspaceConfig valid() {
        NotionWorkspaceConfig config = new NotionWorkspaceConfig();
        config.setToken("secret_abc");
        return config;
    }

    @Test
    void defaultsAreTheDocumentedOnes() {
        NotionWorkspaceConfig config = valid();

        assertThat(config.getBaseUrl()).isEqualTo("https://api.notion.com");
        assertThat(config.getNotionVersion()).isEqualTo("2022-06-28");
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
        assertThat(config.getMaxRetries()).isEqualTo(2);
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        assertThat(config.getPageSize()).isEqualTo(100);
        assertThat(config.getMaxQueryRecords()).isEqualTo(1000);
        assertThat(config.isRetryUnsafeOperations()).isFalse();
        new NotionRegistry(Map.of("team", config), null);
    }

    @Test
    void invalidValuesAreRefusedByName() {
        Map<String, Consumer<NotionWorkspaceConfig>> invalid = new LinkedHashMap<>();
        invalid.put("token is required", c -> c.setToken("  "));
        invalid.put("token must consist of printable ASCII", c -> c.setToken("secret abc"));
        invalid.put("token must consist of printable ASCII", c -> c.setToken("secretä"));
        invalid.put("base-url is required", c -> c.setBaseUrl(null));
        invalid.put("base-url is not a valid absolute https URL", c -> c.setBaseUrl("http://api.notion.com"));
        invalid.put("base-url is not a valid absolute https URL", c -> c.setBaseUrl("https://u:p@api.notion.com"));
        invalid.put("notion-version must be a date", c -> c.setNotionVersion("latest"));
        invalid.put("notion-version must be a date", c -> c.setNotionVersion(null));
        invalid.put("request-timeout must be a positive duration", c -> c.setRequestTimeout(Duration.ZERO));
        invalid.put("max-retries must be between 0 and 10", c -> c.setMaxRetries(11));
        invalid.put("max-retries must be between 0 and 10", c -> c.setMaxRetries(-1));
        invalid.put("page-size must be between 1 and 100", c -> c.setPageSize(101));
        invalid.put("string-variable-limit must be between 1 and 4000", c -> c.setStringVariableLimit(4001));
        invalid.put("string-variable-limit must be between 1 and 4000", c -> c.setStringVariableLimit(0));
        invalid.put("max-query-records must be between 1 and 100000", c -> c.setMaxQueryRecords(100_001));
        invalid.put("is longer than the job lock time", c -> c.setMaxCallDuration(Duration.ofMinutes(6)));
        invalid.put("one request can take up to", c -> {
            c.setRequestTimeout(Duration.ofSeconds(100));
            c.setMaxCallDuration(Duration.ofSeconds(200));
        });
        invalid.forEach((message, change) -> {
            NotionWorkspaceConfig config = valid();
            change.accept(config);
            assertThatThrownBy(() -> new NotionRegistry(Map.of("team", config), null))
                    .as(message)
                    .isInstanceOf(NotionException.class)
                    .hasMessageContaining("Notion workspace 'team': ")
                    .hasMessageContaining(message);
        });
    }

    @Test
    void localHttpIsAcceptedForTestsOnly() {
        NotionWorkspaceConfig config = valid();
        config.setBaseUrl("http://127.0.0.1:8080/");

        new NotionRegistry(Map.of("team", config), null);

        assertThat(config.getBaseUrl()).isEqualTo("http://127.0.0.1:8080");
    }

    @Test
    void theRegistryRefusesMissingAndUnknownWorkspaces() {
        assertThatThrownBy(() -> new NotionRegistry(Map.of(), null))
                .hasMessageContaining("No Notion workspace configured");
        assertThatThrownBy(() -> new NotionRegistry(Map.of("team", valid()), "other"))
                .hasMessageContaining("The default Notion workspace 'other' is not configured; configured: [team]");
        NotionRegistry registry = new NotionRegistry(Map.of("team", valid()), null);
        assertThatThrownBy(() -> registry.workspace("other"))
                .hasMessageContaining("Unknown Notion workspace (parameter 'workspace'); configured: [team]");
        Map<String, NotionWorkspaceConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());
        assertThatThrownBy(() -> new NotionRegistry(two, null).workspace(null))
                .hasMessageContaining("No 'workspace' given and no default Notion workspace configured");
    }

    @Test
    void theTokenIsNotPartOfToStringOrAnyMessage() {
        assertThat(valid().toString()).doesNotContain("secret_abc").contains("token hidden");
    }

    /**
     * The registry validates and runs with {@link NotionWorkspaceConfig#copy()}: a field the copy misses
     * would silently run with its default instead of the configured value, so every instance field is
     * set to a non-default value and must arrive in the copy.
     */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        NotionWorkspaceConfig original = new NotionWorkspaceConfig();
        NotionWorkspaceConfig defaults = new NotionWorkspaceConfig();
        int fields = 0;
        for (Field field : NotionWorkspaceConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field.getType());
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        NotionWorkspaceConfig copy = original.copy();

        assertThat(fields).isEqualTo(14);
        assertThat(copy).isNotSameAs(original);
        for (Field field : NotionWorkspaceConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
    }

    private static Object nonDefault(Class<?> type) {
        if (type == String.class) {
            return "https://example.test/changed";
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == int.class) {
            return 7;
        }
        if (type == boolean.class) {
            return true;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }
}
