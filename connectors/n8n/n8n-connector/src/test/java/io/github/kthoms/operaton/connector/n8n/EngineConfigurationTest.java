/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Structure copied from connectors/pagerduty (EngineConfigurationTest.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.n8n.delegate.N8nDelegate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.slf4j.LoggerFactory;

/**
 * Engines that are built in code, as an application or a bpm-platform / shared-engine installation does: a plugin
 * subclass that sets its own configuration works without any property, a bad configuration refuses the start, and the
 * delegate refuses a trigger before the call when the engine could not store its result.
 */
class EngineConfigurationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static final String WEBHOOK = "/webhook/onboarding-abc";
    private static WireMockServer wireMock;

    @BeforeAll
    static void start() {
        wireMock = TestSupport.startServer();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    @BeforeEach
    void reset() {
        wireMock.resetAll();
        stubExecutionId("77");
    }

    private static void stubExecutionId(String id) {
        wireMock.stubFor(post(urlEqualTo(WEBHOOK))
                .willReturn(aResponse().withStatus(200).withBody("{\"executionId\":\"" + id + "\"}")));
    }

    private static N8nConfig config() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl(TestSupport.baseUrl(wireMock));
        config.setWebhooks(Map.of("onboarding", "onboarding-abc"));
        return config;
    }

    private static ProcessEngine build(ProcessEnginePlugin... plugins) {
        String name = "n8n-config-" + COUNTER.incrementAndGet();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(new ArrayList<>(List.of(plugins)));
        return configuration.buildProcessEngine();
    }

    private static N8nPlugin plugin(N8nConfig config) {
        N8nPlugin plugin = new N8nPlugin();
        plugin.setConfig(config);
        return plugin;
    }

    /** Deploys a delegate trigger followed by a user task (so the variables stay readable) and starts it. */
    private static String trigger(ProcessEngine engine, boolean includeResponse) {
        BpmnModelInstance model = Bpmn.createExecutableProcess("n8n-config-trigger")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("trigger")
                .operatonClass(N8nDelegate.class.getName())
                .operatonInputParameter("operation", "trigger")
                .operatonInputParameter("webhook", "onboarding")
                .operatonInputParameter("includeResponse", Boolean.toString(includeResponse))
                .userTask("wait")
                .endEvent()
                .done();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("n8n-config-trigger.bpmn", model)
                .deploy();
        return engine.getRuntimeService()
                .startProcessInstanceByKey("n8n-config-trigger")
                .getId();
    }

    private static void refused(N8nConfig config, String message) {
        N8nPlugin plugin = plugin(config);
        assertThatThrownBy(() -> build(plugin))
                .hasStackTraceContaining("N8nException")
                .hasStackTraceContaining(message);
    }

    /** What a shared engine (bpm-platform) registers by class name in bpm-platform.xml: no properties. */
    public static final class SharedEngineN8nPlugin extends N8nPlugin {
        public SharedEngineN8nPlugin() {
            N8nConfig config = config();
            config.setStringVariableLimit(1500);
            setConfig(config);
        }
    }

    @Test
    void aPluginSubclassThatSetsItsConfigurationWorksRegisteredWithoutProperties() {
        SharedEngineN8nPlugin plugin = new SharedEngineN8nPlugin();
        ProcessEngine engine = build(plugin);
        try {
            String instanceId = trigger(engine, false);

            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(1500);
            assertThat(engine.getRuntimeService().getVariable(instanceId, "n8nExecutionId"))
                    .isEqualTo("77");
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(WEBHOOK)))).hasSize(1);
        } finally {
            engine.close();
        }
    }

    @Test
    void maxRetriesAboveTheBoundRefusesTheEngineStart() {
        N8nConfig config = config();
        config.setMaxRetries(11);
        refused(config, "max-retries must be between 0 and 10, was 11");
    }

    @Test
    void aMissingBaseUrlRefusesTheEngineStart() {
        N8nConfig config = config();
        config.setBaseUrl(null);
        refused(config, "base-url is required");
    }

    @Test
    void aMissingConfigurationRefusesTheEngineStart() {
        assertThatThrownBy(() -> build(new N8nPlugin())).hasStackTraceContaining("No n8n configuration");
    }

    @Test
    void includeResponseOnAnEngineWithoutSpinIsRefusedBeforeTheWorkflowIsTriggered() {
        ProcessEngine engine = build(plugin(config()));
        try {
            assertThatThrownBy(() -> trigger(engine, true))
                    .hasStackTraceContaining("Refused the n8n operation 'trigger' before the call")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(wireMock.getAllServeEvents())
                    .as("n8n must not be called when the result could not be stored")
                    .isEmpty();
        } finally {
            engine.close();
        }
    }

    @Test
    void aLimitBelowAnExecutionIdOnAnEngineWithoutSpinIsRefusedBeforeTheWorkflowIsTriggered() {
        N8nConfig config = config();
        config.setStringVariableLimit(10);
        ProcessEngine engine = build(plugin(config));
        try {
            assertThatThrownBy(() -> trigger(engine, false))
                    .hasStackTraceContaining("Refused the n8n operation 'trigger' before the call")
                    .hasStackTraceContaining("string-variable-limit is only 10");
            assertThat(wireMock.getAllServeEvents())
                    .as("n8n must not be called when the result could not be stored")
                    .isEmpty();
        } finally {
            engine.close();
        }
    }

    @Test
    void aLimitOfAnExecutionIdOnAnEngineWithoutSpinTriggers() {
        N8nConfig config = config();
        config.setStringVariableLimit(64);
        ProcessEngine engine = build(plugin(config));
        try {
            String instanceId = trigger(engine, false);
            assertThat(engine.getRuntimeService().getVariable(instanceId, "n8nExecutionId"))
                    .isEqualTo("77");
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(WEBHOOK)))).hasSize(1);
        } finally {
            engine.close();
        }
    }

    /** An execution id of exactly the limit is stored as a String, one character more as a JSON ObjectValue. */
    @ParameterizedTest
    @ValueSource(ints = {10, 11})
    void anExecutionIdAtTheLimitIsAStringAndOneBeyondIsAJsonObjectValue(int length) {
        N8nConfig config = config();
        config.setStringVariableLimit(10);
        String id = "7".repeat(length);
        stubExecutionId(id);
        ProcessEngine engine = build(new SpinProcessEnginePlugin(), plugin(config));
        try {
            String instanceId = trigger(engine, false);

            Object typed = engine.getRuntimeService().getVariableTyped(instanceId, "n8nExecutionId");
            if (length == 10) {
                assertThat(typed).isNotInstanceOf(ObjectValue.class);
                assertThat(engine.getRuntimeService().getVariable(instanceId, "n8nExecutionId"))
                        .isEqualTo(id);
            } else {
                assertThat(typed).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) typed).getSerializationDataFormat()).isEqualTo("application/json");
                assertThat(((ObjectValue) typed).getValue()).isEqualTo(id);
            }
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo(WEBHOOK)))).hasSize(1);
        } finally {
            engine.close();
        }
    }

    // SEC-3: the opt-in allow-insecure-http warns when it lets plain http to a non-loopback host through

    private static List<ILoggingEvent> logged(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(N8nRegistry.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list;
    }

    @Test
    void allowInsecureHttpToARemoteHostLogsAWarningAtStartup() {
        N8nConfig config = config();
        config.setBaseUrl("http://n8n.internal:5678");
        config.setAllowInsecureHttp(true);

        assertThat(logged(() -> new N8nRegistry(config))).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("allow-insecure-http")
                    .contains("http://n8n.internal:5678")
                    .contains("without TLS");
        });
    }

    @Test
    void loopbackHttpAndHttpsLogNothing() {
        N8nConfig loopback = config();
        loopback.setAllowInsecureHttp(true);
        N8nConfig https = config();
        https.setBaseUrl("https://n8n.example.com");
        https.setAllowInsecureHttp(true);

        assertThat(logged(() -> {
                    new N8nRegistry(loopback);
                    new N8nRegistry(https);
                }))
                .isEmpty();
    }
}
