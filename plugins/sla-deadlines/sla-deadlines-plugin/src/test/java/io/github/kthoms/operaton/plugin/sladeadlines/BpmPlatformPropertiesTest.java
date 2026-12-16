/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * What {@code bpm-platform.xml} can configure: the engine applies a plugin's properties with
 * {@link PropertyHelper#applyProperties}, which converts only int, long, float and boolean and passes everything else
 * as a String to a single, non-overloaded setter.
 */
class BpmPlatformPropertiesTest {

    private static final Set<Class<?>> CONVERTIBLE =
            Set.of(String.class, int.class, long.class, float.class, boolean.class);

    @Test
    void everyDocumentedSettingCanBeAppliedLikeTheEngineDoes() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("enabled", "false");
        properties.put("logBreaches", "false");
        properties.put("defaultSlasLines", "support-ticket=PT4H\norder=P2D");
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();

        PropertyHelper.applyProperties(plugin, properties);

        assertThat(plugin.getEnabled()).isFalse();
        assertThat(plugin.getLogBreaches()).isFalse();
        assertThat(plugin.getDefaultSlasLines()).isEqualTo("support-ticket=PT4H\norder=P2D");
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
    }

    /** Class guard: every setting of the plugin has a type the engine can convert, so it works in bpm-platform.xml. */
    @Test
    void everySettingHasATypeTheEngineCanConvert() {
        List<String> unconvertible = new ArrayList<>();
        for (Method setter : SlaDeadlinesPlugin.class.getMethods()) {
            if (setter.getName().startsWith("set")
                    && setter.getParameterCount() == 1
                    && !CONVERTIBLE.contains(setter.getParameterTypes()[0])) {
                unconvertible.add(setter.getName());
            }
        }
        assertThat(unconvertible).as("setters bpm-platform.xml cannot call").isEmpty();
    }
}
