/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

/**
 * The shared-engine installation the README documents: {@code bpm-platform.xml} can set only text, number and boolean
 * plugin properties, so the credentials provider comes from a subclass that the container instantiates by its class
 * name, with no properties for the secrets.
 */
class SharedEnginePluginTest {

    /** The subclass a shared engine registers in {@code bpm-platform.xml}; the secret comes from the environment. */
    public static class PartnerEventbridgePlugin extends AwsEventbridgePlugin {
        public PartnerEventbridgePlugin() {
            setCredentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                    System.getProperty("aws.test.accessKey"), System.getProperty("aws.test.secretKey"))));
        }
    }

    @BeforeAll
    static void container() {
        LocalStackSupport.ensureStarted();
        AwsEventbridgeConfig config = LocalStackSupport.config();
        System.setProperty("aws.test.accessKey", config.getAccessKey());
        System.setProperty("aws.test.secretKey", config.getSecretKey());
    }

    @Test
    void bpmPlatformXmlCannotSetTheCredentialsProviderProperty() {
        assertThatThrownBy(() -> PropertyHelper.applyProperties(
                        new AwsEventbridgePlugin(), Map.of("credentialsProvider", "anything")))
                .isInstanceOf(ProcessEngineException.class);
    }

    @Test
    void aSubclassRegisteredByClassNameServesTheEngineWithTextAndNumberProperties() throws Exception {
        // what the container does with <plugin><class>...</class><properties>...</properties></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(PartnerEventbridgePlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        PropertyHelper.applyProperties(
                plugin,
                Map.of(
                        "endpoint", LocalStackSupport.endpoint(),
                        "region", "us-east-1",
                        "maxEntries", "5",
                        "requestTimeoutMillis", "8000",
                        "allowInsecureHttp", "false",
                        "defaultEventBus", "default"));
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                        .setProcessEngineName("eventbridge-shared-engine")
                        .setJdbcUrl("jdbc:h2:mem:eventbridge-shared-engine;DB_CLOSE_DELAY=-1")
                        .setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            String bus = LocalStackSupport.createBus("shared");
            String sink = LocalStackSupport.routeToQueue(bus);
            String id = ProcessSupport.id("shared");
            ProcessSupport.deploy(
                    engine,
                    id,
                    EngineSupport.model(
                            id, true, "eventbridge-put-events", EngineSupport.putEventsInputs(), Map.of(), null));
            Map<String, Object> variables = EngineSupport.variables(EngineSupport.putEventsInputs(), Map.of());
            variables.put("eventBus", bus);
            variables.put("source", "s");
            variables.put("detailType", "t");
            variables.put("detail", Map.of("k", "v"));

            ProcessSupport.start(engine, id, variables);

            assertThat(LocalStackSupport.drain(sink, 1)).hasSize(1);
            assertThat(((AwsEventbridgePlugin) plugin).getConfig().getMaxEntries())
                    .isEqualTo(5);
        } finally {
            engine.close();
            ((AwsEventbridgePlugin) plugin).close();
        }
    }
}
