/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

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
        properties.put("defaultPageSize", "20");
        properties.put("maxPageSize", "200");
        properties.put("maxQueryDepth", "9");
        properties.put("maxQueryComplexity", "900");
        properties.put("allowedObjectTypesCsv", "com.acme.Order, com.acme.Customer");
        properties.put("allowWithoutAuthorization", "true");
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        GraphQlApiSettings settings = plugin.settings();
        assertThat(settings.defaultPageSize()).isEqualTo(20);
        assertThat(settings.maxPageSize()).isEqualTo(200);
        assertThat(settings.maxQueryDepth()).isEqualTo(9);
        assertThat(settings.maxQueryComplexity()).isEqualTo(900);
        assertThat(settings.allowedObjectTypes()).containsExactlyInAnyOrder("com.acme.Order", "com.acme.Customer");
    }

    @Test
    void malformedTextIsRefusedWithoutEchoingTheValue() {
        Throwable failure = catchThrowable(() -> PropertyHelper.applyProperties(
                new GraphQlApiPlugin(), Map.of("allowedObjectTypesCsv", "com.acme.Order,,s3cr3t")));
        assertThat(failure).isNotNull();
        assertThat(messages(failure)).doesNotContain("s3cr3t");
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
        for (Method setter : GraphQlApiPlugin.class.getMethods()) {
            if (!setter.getName().startsWith("set")
                    || setter.getParameterCount() != 1
                    || CONVERTIBLE.contains(setter.getParameterTypes()[0])
                    || CODE_ONLY.contains(setter.getName())) {
                continue;
            }
            boolean hasText = false;
            for (Method other : GraphQlApiPlugin.class.getMethods()) {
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
        for (Method m : GraphQlApiPlugin.class.getMethods()) {
            if (m.getName().startsWith("set") && m.getParameterCount() == 1) {
                byName.merge(m.getName(), 1, Integer::sum);
            }
        }
        assertThat(byName)
                .allSatisfy((name, count) -> assertThat(count).as(name).isEqualTo(1));
    }
}
