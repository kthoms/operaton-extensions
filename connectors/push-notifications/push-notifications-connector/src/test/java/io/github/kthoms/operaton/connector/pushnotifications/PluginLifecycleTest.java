/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** Registration, invalid state and a missing plugin fail loudly (TEST-10, ERR-5). */
class PluginLifecycleTest {

    private static ProcessEngineConfigurationImpl configuration() {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("push-lifecycle-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        return configuration;
    }

    @Test
    void anInvalidConfigurationStopsTheEngineFromStarting() {
        ProcessEngineConfigurationImpl configuration = configuration();
        PushProviderConfig bad = new PushProviderConfig();
        bad.setProvider("fcm");
        PushNotificationsPlugin plugin = new PushNotificationsPlugin();
        plugin.setProviders(Map.of("fcm", bad));
        configuration.getProcessEnginePlugins().add(plugin);

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("Invalid push provider configuration 'fcm'")
                .hasMessageContaining("service-account-json is required for fcm");
    }

    @Test
    void theRegistryIsUnavailableBeforeTheEngineInitialisedThePlugin() {
        assertThatThrownBy(() -> new PushNotificationsPlugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised");
    }

    @Test
    void aTaskInAnEngineWithoutThePluginFailsNamingTheMissingPlugin() {
        ProcessEngine engine = configuration().buildProcessEngine();
        try {
            BpmnModelInstance model = Bpmn.createExecutableProcess("noPlugin")
                    .operatonHistoryTimeToLive(1)
                    .startEvent()
                    .serviceTask("send")
                    .operatonClass(
                            io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate.class)
                    .operatonInputParameter("body", "b")
                    .operatonInputParameter("tokens", "t1")
                    .endEvent()
                    .done();
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance("noPlugin.bpmn", model)
                    .deploy();

            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("noPlugin"))
                    .hasStackTraceContaining("PushNotificationsPlugin is not registered with process engine");
        } finally {
            engine.close();
        }
    }

    @Test
    void thePluginHandsOutTheRegistryItWasGivenAndTheEngineKeepsRunningWithIt() {
        PushRegistry registry = new PushRegistry(Map.of("fcm", TestSupport.fcm("http://localhost:9")), null);
        PushNotificationsPlugin plugin = new PushNotificationsPlugin(registry);
        ProcessEngineConfigurationImpl configuration = configuration();
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(plugin.getRegistry()).isSameAs(registry);
            assertThat(plugin.getRegistry().names()).containsExactly("fcm");
            assertThatThrownBy(PushRegistry::current)
                    .isInstanceOf(PushNotificationsException.class)
                    .hasMessageContaining("inside a process engine command");
        } finally {
            engine.close();
        }
    }
}
