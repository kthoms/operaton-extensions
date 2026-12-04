/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.correlationinbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.lang.reflect.Method;
import java.time.Duration;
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
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() throws Exception {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("initialDelayMillis", "2500");
        properties.put("backoffMultiplierText", "1.5");
        properties.put("maxDelayMillis", "60000");
        properties.put("maxAttempts", "4");
        properties.put("defaultTtlMillis", "86400000");
        properties.put("jobRetries", "2");
        properties.put("createTableEnabled", "false");
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(field(plugin, "initialDelay")).isEqualTo(Duration.ofMillis(2500));
        assertThat(field(plugin, "backoffMultiplier")).isEqualTo(1.5d);
        assertThat(field(plugin, "maxDelay")).isEqualTo(Duration.ofMinutes(1));
        assertThat(field(plugin, "maxAttempts")).isEqualTo(4);
        assertThat(field(plugin, "defaultTtl")).isEqualTo(Duration.ofDays(1));
        assertThat(field(plugin, "jobRetries")).isEqualTo(2);
        assertThat(field(plugin, "createTable")).isEqualTo(Boolean.FALSE);
    }

    /** The engine's own parser reads the file; the plugin is configured with what comes out, as the container does. */
    @Test
    void aRealBpmPlatformXmlConfiguresThePlugin() throws Exception {
        String xml = """
                <bpm-platform xmlns="http://www.operaton.org/schema/1.0/BpmPlatform">
                  <job-executor><job-acquisition name="default"/></job-executor>
                  <process-engine name="default">
                    <job-acquisition>default</job-acquisition>
                    <plugins><plugin>
                      <class>io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInboxPlugin</class>
                      <properties>
                        <property name="maxAttempts">20</property>
                        <property name="initialDelayMillis">5000</property>
                        <property name="backoffMultiplierText">1.5</property>
                        <property name="createTableEnabled">false</property>
                      </properties>
                    </plugin></plugins>
                  </process-engine>
                </bpm-platform>
                """;
        CorrelationInboxPlugin plugin = new CorrelationInboxPlugin();

        PropertyHelper.applyProperties(plugin, BpmPlatformXmlSupport.pluginProperties(xml));

        assertThat(field(plugin, "maxAttempts")).isEqualTo(20);
        assertThat(field(plugin, "initialDelay")).isEqualTo(Duration.ofSeconds(5));
        assertThat(field(plugin, "backoffMultiplier")).isEqualTo(1.5d);
        assertThat(field(plugin, "createTable")).isEqualTo(Boolean.FALSE);
    }

    @Test
    void theMultiplierMustBeAFiniteNumber() {
        for (String bad : List.of("NaN", "Infinity", "-Infinity", "x")) {
            assertThat(catchThrowable(() -> PropertyHelper.applyProperties(
                            new CorrelationInboxPlugin(), Map.of("backoffMultiplierText", bad))))
                    .as(bad)
                    .isNotNull();
        }
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        Throwable failure = catchThrowable(() -> PropertyHelper.applyProperties(
                new CorrelationInboxPlugin(), Map.of("backoffMultiplierText", "s3cr3t")));
        assertThat(failure).isNotNull();
        assertThat(messages(failure)).doesNotContain("s3cr3t");
    }

    private static Object field(CorrelationInboxPlugin plugin, String name) throws Exception {
        java.lang.reflect.Field field = CorrelationInboxPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(plugin);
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
        for (Method setter : CorrelationInboxPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : CorrelationInboxPlugin.class.getMethods()) {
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
        for (Method m : CorrelationInboxPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}
