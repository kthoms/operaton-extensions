/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * CFG-9 for the delegate: the text outputs (id, type, source, target) are known before the send. With the
 * {@code string-variable-limit} 10, an id of exactly 10 characters is a string variable and one of 11 a JSON object
 * value that reads back as the same string; without a JSON serializer an event with an output that does not fit is
 * refused before anything is sent (the receiver sees no request); the limit is validated (1 to 4000).
 */
class StringVariableLimitOutboundTest {

    /** The configured defaultSource: 16 characters. */
    private static final String DEFAULT_SOURCE = "/operaton/orders";

    private final WireMockServer receiver =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    private CloudEventsConnectorPlugin plugin;
    private ProcessEngine engine;

    @BeforeEach
    void startReceiver() {
        receiver.start();
        receiver.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(202)));
    }

    @AfterEach
    void shutDown() {
        if (engine != null) {
            engine.close();
        }
        if (plugin != null) {
            plugin.close();
        }
        receiver.stop();
    }

    private StandaloneInMemProcessEngineConfiguration configuration(String name, boolean spin) {
        return configuration(name, spin, "main");
    }

    private StandaloneInMemProcessEngineConfiguration configuration(String name, boolean spin, String targetName) {
        plugin = new CloudEventsConnectorPlugin();
        plugin.setTargets(List.of(CloudEventTarget.builder(targetName)
                .url("http://localhost:" + receiver.port() + "/events")
                .defaultSource(DEFAULT_SOURCE)
                .build()));
        plugin.setDefaultTarget(targetName);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setBeans(new HashMap<>());
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        return configuration;
    }

    private void start(boolean spin, Integer limit) {
        start(spin, limit, "main");
    }

    private void start(boolean spin, Integer limit, String targetName) {
        StandaloneInMemProcessEngineConfiguration configuration =
                configuration("ce-outbound-limit-" + System.nanoTime(), spin, targetName);
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/emit.bpmn")
                .deploy();
    }

    private ProcessInstance emit(String id) {
        return emit(id, Map.of());
    }

    private ProcessInstance emit(String id, Map<String, Object> more) {
        Map<String, Object> variables = new HashMap<>(more);
        variables.putIfAbsent("type", "t.x");
        variables.put("id", id);
        variables.put("deliveryMode", "IMMEDIATE");
        return engine.getRuntimeService().startProcessInstanceByKey("emit-delegate", variables);
    }

    private TypedValue stored(ProcessInstance instance) {
        return stored(instance, "cloudeventsId");
    }

    private TypedValue stored(ProcessInstance instance, String variable) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult()
                .getTypedValue();
    }

    /** CFG-9: an id, type and source the process supplied are its own input handed back: strings at any length. */
    @ParameterizedTest(name = "a supplied id of {0} characters with the limit 10")
    @ValueSource(ints = {9, 10, 11, 80})
    void aSuppliedIdIsStoredUnconverted(int length) {
        start(true, 10);
        String id = "i".repeat(length);

        ProcessInstance instance = emit(id);

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        TypedValue value = stored(instance);
        assertThat(value).isInstanceOf(StringValue.class);
        assertThat(value.getValue()).isEqualTo(id);
    }

    /** CFG-9: a type, source and target the process passed in are its own input handed back, at any length. */
    @Test
    void aTypeSourceAndTargetTheProcessSuppliedAreStoredUnconvertedEvenWhenLongerThanTheLimit() {
        start(false, 3);

        ProcessInstance instance = emit("abc", Map.of("type", "t.x", "source", "/supplied/source", "target", "main"));

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        for (String name : new String[] {"cloudeventsType", "cloudeventsSource", "cloudeventsTarget"}) {
            assertThat(stored(instance, name)).as(name).isInstanceOf(StringValue.class);
        }
        assertThat(stored(instance, "cloudeventsSource").getValue()).isEqualTo("/supplied/source");
    }

    /**
     * The source of the target's defaultSource is the connector's text, not the process's: LongText, a JSON object value
     * over the limit with Spin, a refusal before the request without it. The source has 16 characters.
     */
    @Test
    void aDefaultSourceLongerThanTheLimitIsAJsonObjectValueThatReadsBackTheSame() {
        start(true, 10);

        ProcessInstance instance = emit("abc");

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        TypedValue source = stored(instance, "cloudeventsSource");
        assertThat(source).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) source).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(source.getValue()).isEqualTo(DEFAULT_SOURCE);
        assertThat(stored(instance, "cloudeventsTarget")).isInstanceOf(StringValue.class);
    }

    @ParameterizedTest(name = "limit {0}: {1}")
    @CsvSource({"16, sent", "15, refused"})
    void withoutAJsonSerializerADefaultSourceLongerThanTheLimitIsRefusedBeforeTheRequest(int limit, String outcome) {
        start(false, limit);

        if (outcome.equals("sent")) {
            ProcessInstance instance = emit("abc");
            assertThat(receiver.getAllServeEvents()).hasSize(1);
            assertThat(stored(instance, "cloudeventsSource")).isInstanceOf(StringValue.class);
        } else {
            assertThatThrownBy(() -> emit("abc"))
                    .hasStackTraceContaining("Refused the CloudEvents operation 'emit' before the call")
                    .hasStackTraceContaining("the source (the target's defaultSource) has 16 characters"
                            + " and the string-variable-limit is only 15");
            assertThat(receiver.getAllServeEvents()).as("no request").isEmpty();
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }

    @ParameterizedTest(name = "default target name of 18 characters, limit {0}: {1}")
    @CsvSource({"18, sent", "17, refused"})
    void aDefaultTargetNameLongerThanTheLimitIsRefusedBeforeTheRequestWithoutSpin(int limit, String outcome) {
        start(false, limit, "a-long-target-name");

        if (outcome.equals("sent")) {
            ProcessInstance instance = emit("abc", Map.of("source", "/s"));
            assertThat(receiver.getAllServeEvents()).hasSize(1);
            assertThat(stored(instance, "cloudeventsTarget")).isInstanceOf(StringValue.class);
        } else {
            assertThatThrownBy(() -> emit("abc", Map.of("source", "/s")))
                    .hasStackTraceContaining("the target name (the default target) has 18 characters"
                            + " and the string-variable-limit is only 17");
            assertThat(receiver.getAllServeEvents()).as("no request").isEmpty();
        }
    }

    /** TEST-9: a generated id is a UUID of 36 characters: the boundary is 36 (fits) and 35 (does not). */
    @ParameterizedTest(name = "generated id with the limit {0}: with Spin a {1}")
    @CsvSource({"36, StringValue", "35, ObjectValue"})
    void aGeneratedIdAtTheBoundaryIsAStringAtThirtySixAndAJsonObjectValueAtThirtyFive(int limit, String type) {
        start(true, limit);

        ProcessInstance instance = emit(null, Map.of("source", "/s"));

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        TypedValue value = stored(instance);
        assertThat((String) value.getValue()).hasSize(36);
        assertThat(value.getClass().getInterfaces())
                .anyMatch(i -> i.getSimpleName().equals(type));
    }

    @ParameterizedTest(name = "generated id with the limit {0}, no Spin: {1}")
    @CsvSource({"36, sent", "35, refused"})
    void withoutAJsonSerializerAGeneratedIdIsSentAtLimit36AndRefusedBeforeTheRequestAtLimit35(
            int limit, String outcome) {
        start(false, limit);

        if (outcome.equals("sent")) {
            ProcessInstance instance = emit(null, Map.of("source", "/s"));
            assertThat(receiver.getAllServeEvents()).hasSize(1);
            assertThat(stored(instance)).isInstanceOf(StringValue.class);
        } else {
            assertThatThrownBy(() -> emit(null, Map.of("source", "/s")))
                    .hasStackTraceContaining(
                            "the generated event id has 36 characters and the string-variable-limit is only 35");
            assertThat(receiver.getAllServeEvents()).as("no request").isEmpty();
        }
    }

    /** The generated id (a UUID of 36 characters) is the connector's text: LongText, a JSON object value over the limit. */
    @Test
    void aGeneratedIdOverTheLimitIsAJsonObjectValueThatReadsBackTheSame() {
        start(true, 10);

        ProcessInstance instance = emit(null);

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        TypedValue value = stored(instance);
        assertThat(value).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat((String) value.getValue()).hasSize(36);
    }

    @Test
    void withoutAJsonSerializerAnEventWhoseGeneratedIdDoesNotFitIsRefusedBeforeTheRequest() {
        start(false, 10);

        assertThatThrownBy(() -> emit(null))
                .hasStackTraceContaining("Refused the CloudEvents operation 'emit' before the call")
                .hasStackTraceContaining(
                        "the generated event id has 36 characters and the string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(receiver.getAllServeEvents())
                .as("the receiver saw no request")
                .isEmpty();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the refused send leaves no process instance")
                .isZero();
    }

    @Test
    void withoutAJsonSerializerAnEventWithASuppliedIdLongerThanTheLimitIsSent() {
        start(false, 10);

        ProcessInstance instance = emit("j".repeat(11), Map.of("source", "/s"));

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
    }

    @Test
    void withoutAJsonSerializerAnEventWhoseGeneratedIdFitsIsSent() {
        start(false, 36);

        ProcessInstance instance = emit(null);

        assertThat(receiver.getAllServeEvents()).hasSize(1);
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
    }

    @Test
    void theDefaultLimitIs2000() {
        assertThat(new CloudEventsConnectorPlugin().getStringVariableLimit()).isEqualTo(2000);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineNamingTheSetting(int limit) {
        StandaloneInMemProcessEngineConfiguration configuration =
                configuration("ce-outbound-limit-bad-" + limit, false);
        plugin.setStringVariableLimit(limit);

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void aDelegateIsNotCreatedWithALimitOutsideOneTo4000(int limit) {
        configuration("ce-outbound-limit-del-" + limit, false);
        plugin.setStringVariableLimit(limit);

        assertThatThrownBy(plugin::getDelegate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }
}
