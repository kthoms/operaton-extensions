/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventRoute;
import java.lang.reflect.Proxy;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;

/**
 * ERR-5: a setting that cannot work stops the engine at startup instead of being accepted silently: the retired
 * {@code maxVariableLength} of a {@code bpm-platform.xml}, and an engine whose configuration cannot say whether it can
 * store a JSON object value.
 */
class PluginEngineSettingsTest {

    @Test
    void theRetiredMaxVariableLengthPropertyIsRefusedWithTheReplacementNamed() {
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();

        assertThatThrownBy(() -> plugin.setMaxVariableLength(4000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxVariableLength was replaced by the plugin property stringVariableLimit")
                .hasMessageContaining("1 to 4000, default 2000");
    }

    /** A ProcessEngine whose configuration is not a ProcessEngineConfigurationImpl. */
    private static ProcessEngine engineWithForeignConfiguration() {
        ProcessEngineConfiguration foreign = new ProcessEngineConfiguration() {
            @Override
            public ProcessEngine buildProcessEngine() {
                throw new UnsupportedOperationException("not needed by the test");
            }
        };
        return (ProcessEngine) Proxy.newProxyInstance(
                PluginEngineSettingsTest.class.getClassLoader(),
                new Class<?>[] {ProcessEngine.class},
                (proxy, m, a) -> {
                    return switch (m.getName()) {
                        case "getProcessEngineConfiguration" -> foreign;
                        case "getRuntimeService" -> service(RuntimeService.class);
                        case "getRepositoryService" -> service(RepositoryService.class);
                        default -> throw new UnsupportedOperationException(m.getName());
                    };
                });
    }

    private static Object service(Class<?> type) {
        return Proxy.newProxyInstance(
                PluginEngineSettingsTest.class.getClassLoader(), new Class<?>[] {type}, (p, m, a) -> {
                    throw new UnsupportedOperationException(m.getName());
                });
    }

    @Test
    void anEngineConfigurationThatIsNotAnImplementationStopsTheInboundSideAtStartup() {
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setRoutes(List.of(
                CloudEventRoute.builder("r").type("t").processDefinitionKey("p").build()));
        plugin.setAllowUnauthenticated(true);
        ProcessEngine engine = engineWithForeignConfiguration();

        assertThatThrownBy(() -> plugin.postProcessEngineBuild(engine))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not a ProcessEngineConfigurationImpl")
                .hasMessageContaining("string-variable-limit");
    }
}
