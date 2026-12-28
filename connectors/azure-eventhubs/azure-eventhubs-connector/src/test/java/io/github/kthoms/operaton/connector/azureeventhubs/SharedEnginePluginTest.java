/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureeventhubs.delegate.EventHubsSendDelegate;
import io.github.kthoms.operaton.connector.azureeventhubs.inbound.InboundSubscription;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text, number and boolean
 * plugin properties, so the connections and subscriptions come from a subclass that the container instantiates by its
 * class name, and the plain settings are applied as the container applies them ({@link PropertyHelper}). No Azure is
 * needed: the consumers are not started and nothing is sent.
 */
class SharedEnginePluginTest {

    private static final String FAKE_CONNECTION_STRING =
            "Endpoint=sb://ns.servicebus.windows.net/;SharedAccessKeyName=k;SharedAccessKey=c2VjcmV0";

    /** The subclass a shared engine names in {@code bpm-platform.xml}. */
    public static class TelemetryEventHubsPlugin extends AzureEventHubsConnectorPlugin {
        public TelemetryEventHubsPlugin() {
            AzureConnectionConfig azure = new AzureConnectionConfig();
            azure.setConnectionString(FAKE_CONNECTION_STRING);
            setConnections(Map.of("azure", azure));
            setSubscriptions(List.of(InboundSubscription.builder("readings")
                    .eventHub("telemetry")
                    .startProcess("cold-chain")
                    .businessKey("$.shipmentId")
                    .build()));
        }
    }

    /** What the container does with {@code <plugin><class>...</class><properties>...</properties></plugin>}. */
    private static ProcessEnginePlugin fromBpmPlatformXml(Map<String, String> properties) throws Exception {
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(TelemetryEventHubsPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(plugin, properties);
        return plugin;
    }

    private static ProcessEngine engine(String name, ProcessEnginePlugin plugin) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName(name)
                        .setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration.buildProcessEngine();
    }

    @Test
    void bpmPlatformXmlCannotSetTheConnectionsOrSubscriptions() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(
                        new AzureEventHubsConnectorPlugin(), Map.of("connections", "azure")))
                .isInstanceOf(ProcessEngineException.class);
        assertThatThrownBy(() -> PropertyHelper.applyProperties(
                        new AzureEventHubsConnectorPlugin(), Map.of("subscriptions", "readings")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngine() throws Exception {
        ProcessEnginePlugin plugin = fromBpmPlatformXml(Map.of(
                "shutdownTimeoutMillis", "60000",
                "stringVariableLimit", "3000",
                "autoStartConsumers", "false"));
        ProcessEngine engine = engine("eventhubs-shared-engine", plugin);
        try {
            ProcessEngineConfigurationImpl configuration =
                    (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
            // the connector and the delegate find the connections through the plugin of the engine that runs the task
            AzureConnectionRegistry registry =
                    configuration.getCommandExecutorTxRequired().execute(context -> AzureConnectionRegistry.current());
            assertThat(registry.connection(null).name()).isEqualTo("azure");
            assertThat(registry.stringVariableLimit()).isEqualTo(3000);
            assertThat(configuration.getBeans().get(AzureEventHubsConnectorPlugin.EVENTHUBS_SEND_BEAN))
                    .isInstanceOf(EventHubsSendDelegate.class);
            // autoStartConsumers=false from bpm-platform.xml: the subscription is configured but not started
            assertThat(((AzureEventHubsConnectorPlugin) plugin).getConsumers()).isEmpty();
        } finally {
            engine.close();
            ((AzureEventHubsConnectorPlugin) plugin).close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "0", "300001"})
    void aShutdownTimeoutOutsideOneMillisecondToFiveMinutesIsRefused(String millis) {
        assertThatThrownBy(() -> fromBpmPlatformXml(Map.of("shutdownTimeoutMillis", millis)))
                .hasStackTraceContaining("consumer.shutdown-timeout (shutdownTimeoutMillis) must be between 1 ms and"
                        + " 300000 ms (5 minutes), was " + millis + " ms");
        assertThatThrownBy(() -> new AzureEventHubsConnectorPlugin().setShutdownTimeoutMillis(Long.parseLong(millis)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("was " + millis + " ms");
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 300_000})
    void aShutdownTimeoutAtTheBoundsIsAccepted(long millis) {
        new AzureEventHubsConnectorPlugin().setShutdownTimeoutMillis(millis);
    }

    @ParameterizedTest
    @ValueSource(strings = {"password", "connectionString", "SECRET", "checkpointConnectionString", "url"})
    void theDelegateRefusesALocalVariableNamedLikeACredentialWithoutQuotingItsValue(String name) throws Exception {
        ProcessEnginePlugin plugin = fromBpmPlatformXml(Map.of("autoStartConsumers", "false"));
        ProcessEngine engine = engine("eventhubs-delegate-credentials-" + name.toLowerCase(), plugin);
        try {
            BpmnModelInstance model = Bpmn.createExecutableProcess("credential-in-model")
                    .operatonHistoryTimeToLive(1)
                    .startEvent()
                    .serviceTask("send")
                    .operatonDelegateExpression("${eventHubsSend}")
                    .operatonInputParameter("eventHub", "telemetry")
                    .operatonInputParameter("message", "reading")
                    .operatonInputParameter(name, "do-not-quote-me")
                    .endEvent()
                    .done();
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance("credential-in-model.bpmn", model)
                    .deploy();

            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("credential-in-model"))
                    .hasStackTraceContaining("eventhubs-send: the variable '" + name + "' looks like a credential")
                    .satisfies(e -> assertThat(stackTrace(e)).doesNotContain("do-not-quote-me"));
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        } finally {
            engine.close();
            ((AzureEventHubsConnectorPlugin) plugin).close();
        }
    }

    private static String stackTrace(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
