/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.opentelemetrytracing;

import static org.assertj.core.api.Assertions.assertThat;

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

    /** Settings that are objects and can only be set from code; the README says so. */
    private static final Set<String> CODE_ONLY = Set.of("setOpenTelemetry");

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() throws Exception {
        OpenTelemetryTracingPlugin plugin = new OpenTelemetryTracingPlugin();
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("instrumentationScopeName", "acme.engine");
        properties.put("traceparentVariable", "tp");
        properties.put("storeTraceparent", "false");
        properties.put("traceGateways", "true");
        properties.put("maxOpenSpans", "5");

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(field(plugin, "instrumentationScopeName")).isEqualTo("acme.engine");
        assertThat(field(plugin, "traceparentVariable")).isEqualTo("tp");
        assertThat(field(plugin, "storeTraceparent")).isEqualTo(false);
        assertThat(field(plugin, "traceGateways")).isEqualTo(true);
        assertThat(field(plugin, "maxOpenSpans")).isEqualTo(5);
    }

    private static Object field(OpenTelemetryTracingPlugin plugin, String name) throws Exception {
        java.lang.reflect.Field field = OpenTelemetryTracingPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(plugin);
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter, or is declared code-only. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetterOrIsCodeOnly() {
        List<String> missing = new ArrayList<>();
        for (Method setter : OpenTelemetryTracingPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : OpenTelemetryTracingPlugin.class.getMethods()) {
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
        for (Method m : OpenTelemetryTracingPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}
