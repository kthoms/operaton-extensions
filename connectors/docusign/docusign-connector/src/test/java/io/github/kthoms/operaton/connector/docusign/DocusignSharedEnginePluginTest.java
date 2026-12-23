/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.docusign.delegate.GetEnvelopeStatusDelegate;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;

/**
 * The shared-engine installation of the README: a subclass of {@link DocusignPlugin} that builds its configuration in
 * its no-argument constructor, instantiated by class name with no properties, as the {@code bpm-platform.xml}
 * {@code <plugin><class>} entry does.
 */
class DocusignSharedEnginePluginTest {

    /** Stands in for the environment the README's subclass reads; set before the engine is built. */
    static volatile WireMockServer environment;

    /** The README's subclass, with the WireMock stand-in instead of the environment variables. */
    public static class EnvDocusignPlugin extends DocusignPlugin {
        public EnvDocusignPlugin() {
            DocusignConfig config = TestSupport.config(environment);
            config.setStringVariableLimit(1500);
            setConfig(config);
        }
    }

    private WireMockServer server;
    private ProcessEngine engine;

    @BeforeEach
    void start() {
        server = TestSupport.startServer();
        TestSupport.stubOAuth(server, 3600);
        environment = server;
    }

    @AfterEach
    void stop() {
        if (engine != null) {
            engine.close();
        }
        server.stop();
    }

    @Test
    void aSubclassRegisteredByClassNameWithoutPropertiesRunsTheDelegates() throws Exception {
        // what the bpm-platform deployer does with <plugin><class>...EnvDocusignPlugin</class></plugin>
        ProcessEnginePlugin plugin = (ProcessEnginePlugin) Class.forName(EnvDocusignPlugin.class.getName())
                .getDeclaredConstructor()
                .newInstance();
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("docusign-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "status.bpmn",
                        Bpmn.createExecutableProcess("status")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .serviceTask("read")
                                .operatonClass(GetEnvelopeStatusDelegate.class)
                                .operatonInputParameter("envelopeId", ENVELOPE)
                                .userTask("wait")
                                .endEvent()
                                .done())
                .deploy();
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("status");

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "docusignStatus"))
                .isEqualTo("sent");
        assertThat(((DocusignPlugin) plugin).client().stringVariableLimit()).isEqualTo(1500);
        assertThat(server.findAll(getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))))
                .hasSize(1);
    }
}
