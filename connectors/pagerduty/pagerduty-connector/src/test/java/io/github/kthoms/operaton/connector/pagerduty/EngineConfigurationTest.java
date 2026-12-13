/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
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
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * Engines that are built in code, as an application or a bpm-platform / shared-engine installation
 * does: a bad configuration refuses the start, a missing plugin fails the call with an explanation,
 * and a plugin subclass that sets its own configuration works without any property.
 */
class EngineConfigurationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();
    private static WireMockServer wireMock;

    @BeforeAll
    static void start() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    @BeforeEach
    void reset() {
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"k-1\"}")));
    }

    private static PagerDutyConfig config() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        config.setBaseUrl("http://localhost:" + wireMock.port());
        return config;
    }

    private static ProcessEngine build(ProcessEnginePlugin... plugins) {
        String name = "pagerduty-config-" + COUNTER.incrementAndGet();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> list = new ArrayList<>();
        list.add(new ConnectProcessEnginePlugin());
        list.addAll(List.of(plugins));
        configuration.setProcessEnginePlugins(list);
        return configuration.buildProcessEngine();
    }

    private static PagerDutyPlugin plugin(PagerDutyConfig config) {
        PagerDutyPlugin plugin = new PagerDutyPlugin();
        plugin.setConfig(config);
        return plugin;
    }

    private static void runResolve(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/pagerduty-test.bpmn")
                .deploy();
        engine.getRuntimeService()
                .startProcessInstanceByKey("pagerduty-delegate", Map.of("dedupKey", "incident-7", "prefix", "pd"));
    }

    private static void refused(PagerDutyConfig config, String property) {
        PagerDutyPlugin plugin = plugin(config);
        assertThatThrownBy(() -> build(plugin))
                .hasStackTraceContaining("PagerDutyException")
                .hasStackTraceContaining(property);
    }

    @Test
    void maxRetriesAboveTheBoundRefusesTheEngineStart() {
        PagerDutyConfig config = config();
        config.setMaxRetries(11);
        refused(config, "max-retries must be between 0 and 10, was 11");
    }

    @Test
    void aMissingRoutingKeyRefusesTheEngineStart() {
        PagerDutyConfig config = config();
        config.setRoutingKey(null);
        refused(config, "routing-key is required");
    }

    @Test
    void aMaxCallDurationBelowTheRequestTimeoutRefusesTheEngineStart() {
        PagerDutyConfig config = config();
        config.setRequestTimeout(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        refused(config, "max-call-duration must be at least request-timeout");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void aStringVariableLimitOutsideTheBoundsRefusesTheEngineStart(int limit) {
        PagerDutyConfig config = config();
        config.setStringVariableLimit(limit);
        refused(config, "string-variable-limit must be between 1 and 4000");
    }

    @Test
    void aMissingConfigurationRefusesTheEngineStart() {
        assertThatThrownBy(() -> build(new PagerDutyPlugin())).hasStackTraceContaining("No PagerDuty configuration");
    }

    @Test
    void aDelegateWithoutTheRegisteredPluginFailsWithAnExplanation() {
        ProcessEngine engine = build();
        try {
            assertThatThrownBy(() -> runResolve(engine))
                    .hasStackTraceContaining("PagerDutyPlugin is not registered with process engine");
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .isEmpty();
        } finally {
            engine.close();
        }
    }

    /** What a shared engine (bpm-platform) registers by class name in bpm-platform.xml: no properties. */
    public static final class SharedEnginePagerDutyPlugin extends PagerDutyPlugin {
        public SharedEnginePagerDutyPlugin() {
            PagerDutyConfig config = new PagerDutyConfig();
            config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
            config.setBaseUrl("http://localhost:" + wireMock.port());
            config.setStringVariableLimit(1500);
            setConfig(config);
        }
    }

    @Test
    void aPluginSubclassThatSetsItsConfigurationWorksRegisteredWithoutProperties() {
        SharedEnginePagerDutyPlugin plugin = new SharedEnginePagerDutyPlugin();
        ProcessEngine engine = build(plugin);
        try {
            runResolve(engine);

            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(1500);
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .hasSize(1);
        } finally {
            engine.close();
        }
    }

    @Test
    void aRegisteredPluginWithAValidConfigurationStartsAndRuns() {
        ProcessEngine engine = build(plugin(config()));
        try {
            runResolve(engine);
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .hasSize(1);
        } finally {
            engine.close();
        }
    }

    @Test
    void aLimitBelowTheResultSizeOnAnEngineWithoutSpinIsRefusedBeforeTheEventIsSent() {
        PagerDutyConfig config = config();
        config.setStringVariableLimit(511);
        ProcessEngine engine = build(plugin(config));
        try {
            assertThatThrownBy(() -> runResolve(engine))
                    .hasStackTraceContaining("Refused the PagerDuty operation 'resolve' before the call")
                    .hasStackTraceContaining("string-variable-limit is only 511")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .as("no event may reach PagerDuty when the result could not be stored")
                    .isEmpty();
        } finally {
            engine.close();
        }
    }

    @Test
    void aLimitOfTheResultSizeOnAnEngineWithoutSpinSendsTheEvent() {
        PagerDutyConfig config = config();
        config.setStringVariableLimit(512);
        ProcessEngine engine = build(plugin(config));
        try {
            runResolve(engine);
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .hasSize(1);
        } finally {
            engine.close();
        }
    }

    @Test
    void theRegistryOutsideACommandFailsWithAnExplanation() {
        assertThatThrownBy(PagerDutyRegistry::current)
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("must run inside a process engine command");
    }

    @Test
    void aLimitBelowTheResultSizeOnAnEngineWithoutSpinNamesTheTriggerOperation() {
        PagerDutyConfig config = config();
        config.setStringVariableLimit(511);
        ProcessEngine engine = build(plugin(config));
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/pagerduty-operations.bpmn")
                    .deploy();
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey("pagerduty-delegate-trigger", Map.of("summary", "Disk full")))
                    .hasStackTraceContaining("Refused the PagerDuty operation 'trigger' before the call")
                    .hasStackTraceContaining("string-variable-limit is only 511");
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .as("no event may reach PagerDuty when the result could not be stored")
                    .isEmpty();
        } finally {
            engine.close();
        }
    }

    private static void stubDedupKey(String dedupKey) {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"status\":\"success\",\"message\":\"Event processed\",\"dedup_key\":\"" + dedupKey
                                + "\"}")));
    }

    private static String startLong(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/pagerduty-test.bpmn")
                .deploy();
        return engine.getRuntimeService()
                .startProcessInstanceByKey("pagerduty-delegate-long")
                .getId();
    }

    @Test
    void aLimitBelowTheResultSizeOnAnEngineWithSpinStillSendsAndStoresTheResult() {
        PagerDutyConfig config = config();
        config.setStringVariableLimit(511);
        ProcessEngine engine = build(new SpinProcessEnginePlugin(), plugin(config));
        try {
            String instanceId = startLong(engine);

            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .hasSize(1);
            assertThat(engine.getRuntimeService().getVariable(instanceId, "pdDedupKey"))
                    .isEqualTo("k-1");
        } finally {
            engine.close();
        }
    }

    /**
     * A dedup key of exactly the limit is stored as a String and one character more as a JSON
     * ObjectValue. PagerDuty would reject a dedup key over 255 characters; WireMock echoes whatever it
     * is told to, which is all the storage boundary needs.
     */
    @ParameterizedTest
    @ValueSource(ints = {300, 301})
    void aDedupKeyAtTheLimitIsAStringAndOneBeyondIsAJsonObjectValue(int length) {
        PagerDutyConfig config = config();
        config.setStringVariableLimit(300);
        String key = "k".repeat(length);
        stubDedupKey(key);
        ProcessEngine engine = build(new SpinProcessEnginePlugin(), plugin(config));
        try {
            String instanceId = startLong(engine);

            Object typed = engine.getRuntimeService().getVariableTyped(instanceId, "pdDedupKey");
            if (length == 300) {
                assertThat(typed).isNotInstanceOf(ObjectValue.class);
                assertThat(engine.getRuntimeService().getVariable(instanceId, "pdDedupKey"))
                        .isEqualTo(key);
            } else {
                assertThat(typed).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) typed).getSerializationDataFormat()).isEqualTo("application/json");
                assertThat(((ObjectValue) typed).getValue()).isEqualTo(key);
            }
        } finally {
            engine.close();
        }
    }

    @Test
    void twoEnginesInOneJvmEachSendTheirOwnRoutingKey() {
        String keyA = "a".repeat(32);
        String keyB = "b".repeat(32);
        PagerDutyConfig configA = config();
        configA.setRoutingKey(keyA);
        PagerDutyConfig configB = config();
        configB.setRoutingKey(keyB);
        ProcessEngine engineA = build(plugin(configA));
        ProcessEngine engineB = build(plugin(configB));
        try {
            runResolve(engineA);
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .hasSize(1);
            runResolve(engineB);

            wireMock.verify(
                    1,
                    postRequestedFor(urlEqualTo("/v2/enqueue"))
                            .withRequestBody(matchingJsonPath("$.routing_key", equalTo(keyA))));
            wireMock.verify(
                    1,
                    postRequestedFor(urlEqualTo("/v2/enqueue"))
                            .withRequestBody(matchingJsonPath("$.routing_key", equalTo(keyB))));
            assertThat(wireMock.findAll(postRequestedFor(urlEqualTo("/v2/enqueue"))))
                    .hasSize(2);
        } finally {
            engineB.close();
            engineA.close();
        }
    }
}
