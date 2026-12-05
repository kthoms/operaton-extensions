/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.incidentnotifier;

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

    /** Settings that are objects and can only be set from code; the README says so. */
    private static final Set<String> CODE_ONLY = Set.of();

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("mailHost", "smtp.example.org");
        properties.put("mailPort", "2525");
        properties.put("mailStartTls", "false");
        properties.put("throttleMillis", "1500");
        properties.put("incidentTypes", "failedJob");
        properties.put("webhookUrl", "https://hooks.example.org/x");
        properties.put("webhookHeadersLines", "Authorization = Bearer abc\n# comment\n\nX-Env=prod,eu;1");
        IncidentNotifierPlugin plugin = new IncidentNotifierPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(plugin.getWebhookHeaders())
                .containsOnly(Map.entry("Authorization", "Bearer abc"), Map.entry("X-Env", "prod,eu;1"));
        assertThat(plugin.getMailHost()).isEqualTo("smtp.example.org");
        assertThat(plugin.getMailPort()).isEqualTo(2525);
        assertThat(plugin.getMailStartTls()).isFalse();
        assertThat(plugin.getIncidentTypes()).isEqualTo("failedJob");
        assertThat(plugin.getWebhookUrl()).isEqualTo("https://hooks.example.org/x");
        assertThat(plugin.getThrottleMillis()).isEqualTo(1500);
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        for (String bad : List.of("Bearer-s3cr3t-without-equals", "A=1\nA=s3cr3t")) {
            Throwable failure = catchThrowable(() ->
                    PropertyHelper.applyProperties(new IncidentNotifierPlugin(), Map.of("webhookHeadersLines", bad)));
            assertThat(failure).isNotNull();
            assertThat(messages(failure)).doesNotContain("s3cr3t");
        }
    }

    private static String messages(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    /** Class guard: a setting of a type the engine cannot convert needs a text setter, or is declared code-only. */
    @Test
    void everySettingOfAnUnconvertibleTypeHasATextSetterOrIsCodeOnly() {
        List<String> missing = new ArrayList<>();
        for (Method setter : IncidentNotifierPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : IncidentNotifierPlugin.class.getMethods()) {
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
        for (Method m : IncidentNotifierPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}
