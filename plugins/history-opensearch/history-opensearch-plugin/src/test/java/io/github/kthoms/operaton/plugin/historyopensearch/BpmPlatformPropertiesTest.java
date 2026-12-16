/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    /** Settings that are objects and can only be set from code. */
    private static final Set<String> CODE_ONLY = Set.of();

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("urisCsv", "http://a:9200, https://b:9200");
        properties.put("allowInsecureHttp", "true");
        properties.put("username", "ada");
        properties.put("password", "pw");
        properties.put("indexPrefix", "ops");
        properties.put("indexDatePattern", "yyyy");
        properties.put("numberOfShardsCount", "3");
        properties.put("numberOfReplicasCount", "0");
        properties.put("manageTemplates", "false");
        properties.put("eventTypesCsv", "process-instance,task-instance.complete");
        properties.put("failurePolicyName", "log-and-count");
        properties.put("sendModeName", "SYNC");
        properties.put("batchSize", "10");
        properties.put("maxResponseBytes", "4096");
        properties.put("flushIntervalMillis", "250");
        properties.put("sendTimeoutMillis", "4000");
        properties.put("includeVariableValues", "true");
        HistoryOpenSearchPlugin plugin = new HistoryOpenSearchPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        HistoryOpenSearchOptions options = plugin.validate();
        assertThat(options.connection().uris())
                .extracting(Object::toString)
                .containsExactly("http://a:9200", "https://b:9200");
        assertThat(options.indexPrefix()).isEqualTo("ops");
        assertThat(options.numberOfShards()).isEqualTo(3);
        assertThat(options.numberOfReplicas()).isZero();
        assertThat(options.manageTemplates()).isFalse();
        assertThat(options.eventTypes()).containsExactlyInAnyOrder("process-instance", "task-instance.complete");
        assertThat(options.failurePolicy()).isEqualTo(FailurePolicy.LOG_AND_COUNT);
        assertThat(options.sendMode()).isEqualTo(SendMode.SYNC);
        assertThat(options.batchSize()).isEqualTo(10);
        assertThat(options.connection().maxResponseBytes()).isEqualTo(4096L);
        assertThat(options.flushInterval()).hasMillis(250);
        assertThat(options.sendTimeout()).hasMillis(4000);
        assertThat(options.includeVariableValues()).isTrue();
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        for (Map<String, String> bad : List.of(
                Map.of("urisCsv", "http://a:9200,,s3cr3t"),
                Map.of("eventTypesCsv", "a,,s3cr3t"),
                Map.of("failurePolicyName", "s3cr3t"),
                Map.of("sendModeName", "s3cr3t"))) {
            Throwable failure =
                    catchThrowable(() -> PropertyHelper.applyProperties(new HistoryOpenSearchPlugin(), bad));
            assertThat(failure).isNotNull();
            StringBuilder messages = new StringBuilder();
            for (Throwable t = failure; t != null; t = t.getCause()) {
                messages.append(t.getMessage()).append('\n');
            }
            assertThat(messages).doesNotContain("s3cr3t");
        }
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter, or is declared code-only. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetterOrIsCodeOnly() {
        List<String> missing = new ArrayList<>();
        for (Method setter : HistoryOpenSearchPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : HistoryOpenSearchPlugin.class.getMethods()) {
                if (other.getName().startsWith(setter.getName())
                        && other.getName().length() > setter.getName().length()
                        && other.getParameterCount() == 1
                        && CONVERTIBLE.contains(other.getParameterTypes()[0])) {
                    hasText = true;
                }
            }
            if (!hasText) {
                missing.add(setter.getName());
            }
        }
        assertThat(missing).as("settings bpm-platform.xml cannot reach").isEmpty();
    }

    @Test
    void settersHaveDistinctNamesSoTheEngineFindsASingleSetter() {
        Map<String, Integer> byName = new LinkedHashMap<>();
        for (Method m : HistoryOpenSearchPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}
