/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awskinesis.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.awskinesis.inbound.FailureHandling;
import io.github.kthoms.operaton.connector.awskinesis.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awskinesis.inbound.StartPosition;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2) fed by and putting to a real Kinesis (LocalStack), with and
 * without Spin JSON. Inbound: a mapped text up to the limit is a string variable, one character more a JSON object
 * value that reads back as the same text; without a JSON serializer the longer record is a mapping failure (BLOCK holds
 * the shard, SKIP logs it as lost). Outbound: an {@code IMMEDIATE} put with a limit below the 129 characters of a
 * sequence number is refused before the call without Spin, and stores the sequence number as JSON with it.
 */
class StringVariableLimitTest {

    private static ProcessEngine build(String name, AwsKinesisConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/wait-task.bpmn")
                .addClasspathResource("bpmn/put-record-delegate.bpmn")
                .deploy();
        return engine;
    }

    private static InboundSubscription.Builder bodies(String stream) {
        return InboundSubscription.builder("limit").stream(stream)
                .startProcess("wait-task")
                .bodyFormat(BodyFormat.TEXT)
                .variable("body", "body")
                .variable("partition", "partitionKey")
                .deduplicate(false)
                .startPosition(StartPosition.EARLIEST)
                .pollInterval(Duration.ofMillis(200))
                .retryBackoff(Duration.ofMillis(500))
                .maxRetryBackoff(Duration.ofSeconds(1));
    }

    private static long instances(ProcessEngine engine) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("wait-task")
                .count();
    }

    @ParameterizedTest(name = "limit {0}: {1} characters stored as a string: {2}")
    @CsvSource({"2000, 2000, true", "2000, 2001, false", "4000, 4000, true", "4000, 4001, false"})
    void aMappedTextUpToTheLimitIsAStringAndOneCharacterMoreAJsonObjectValue(int limit, int length, boolean string) {
        String stream = LocalStackSupport.createStream("limit", 1);
        String body = "x".repeat(length);
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(limit);
        plugin.setSubscriptions(List.of(bodies(stream).build()));
        ProcessEngine engine = build("kinesis-limit-" + limit + "-" + length, plugin, true);
        try {
            LocalStackSupport.put(stream, "p-1", body);
            plugin.startConsumers(engine);

            await().atMost(Duration.ofSeconds(30)).until(() -> instances(engine) == 1);
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("wait-task")
                    .singleResult();
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "body");
            if (string) {
                assertThat(stored).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(stored.getValue()).isEqualTo(body);
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("body")
                            .singleResult()
                            .getValue())
                    .isEqualTo(body);
            assertThat((Object) engine.getRuntimeService().getVariableTyped(instance.getId(), "partition"))
                    .as("a short text stays a plain string variable")
                    .isInstanceOf(StringValue.class);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void withoutSpinALongerTextIsAMappingFailureThatBlocksTheShard() {
        String stream = LocalStackSupport.createStream("limit-block", 1);
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(bodies(stream).build()));
        ProcessEngine engine = build("kinesis-limit-block", plugin, false);
        try (LogCapture log = new LogCapture()) {
            LocalStackSupport.put(stream, "p-1", "y".repeat(2001));
            LocalStackSupport.put(stream, "p-2", "short");
            plugin.startConsumers(engine);

            await().atMost(Duration.ofSeconds(30)).until(() -> log.text().contains("on-failure BLOCK"));
            assertThat(log.text())
                    .contains("variable 'body' cannot be stored")
                    .contains("operaton-spin-dataformat-json-jackson");
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(5)).until(() -> instances(engine) == 0);
            assertThat(plugin.getConsumers().get(0).skippedCount()).isZero();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void withoutSpinALongerTextUnderSkipIsLoggedAsLostAndTheNextRecordRuns() {
        String stream = LocalStackSupport.createStream("limit-skip", 1);
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(
                List.of(bodies(stream).onFailure(FailureHandling.SKIP).build()));
        ProcessEngine engine = build("kinesis-limit-skip", plugin, false);
        try (LogCapture log = new LogCapture()) {
            LocalStackSupport.put(stream, "p-1", "y".repeat(2001));
            LocalStackSupport.put(stream, "p-2", "z".repeat(2000));
            plugin.startConsumers(engine);

            await().atMost(Duration.ofSeconds(30)).until(() -> instances(engine) == 1);
            assertThat(log.text()).contains("SKIPPED and lost").contains("variable 'body' cannot be stored");
            assertThat(plugin.getConsumers().get(0).skippedCount()).isEqualTo(1);
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("wait-task")
                    .singleResult();
            assertThat((Object) engine.getRuntimeService().getVariableTyped(instance.getId(), "body"))
                    .isInstanceOf(StringValue.class);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anImmediatePutIsRefusedBeforeTheCallWhenTheLimitIsBelowASequenceNumberAndTheEngineHasNoSpin() {
        String stream = LocalStackSupport.createStream("limit-refused", 1);
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(20);
        ProcessEngine engine = build("kinesis-limit-refused", plugin, false);
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "put-record-delegate",
                                    Variables.putValue("stream", stream)
                                            .putValue("payload", "hi")
                                            .putValue("partition", "k")
                                            .putValue("mode", "IMMEDIATE")))
                    .hasStackTraceContaining("before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 20")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 129");
            await().during(Duration.ofSeconds(2))
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> LocalStackSupport.readAll(stream).isEmpty());
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anImmediatePutStoresTheSequenceNumberAsAJsonObjectValueWithSpin() {
        String stream = LocalStackSupport.createStream("limit-json", 1);
        AwsKinesisConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(20);
        ProcessEngine engine = build("kinesis-limit-json", plugin, true);
        try {
            String instanceId = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "put-record-delegate",
                            Variables.putValue("stream", stream)
                                    .putValue("payload", "hi")
                                    .putValue("partition", "k")
                                    .putValue("mode", "IMMEDIATE"))
                    .getId();

            var records = LocalStackSupport.awaitRecords(stream, 1);
            var stored = engine.getHistoryService()
                    .createHistoricVariableInstanceQuery()
                    .processInstanceId(instanceId)
                    .variableName("kinesisSequenceNumber")
                    .singleResult();
            assertThat(stored.getTypedValue()).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored.getTypedValue()).getSerializationDataFormat())
                    .isEqualTo("application/json");
            assertThat(stored.getValue())
                    .as("a sequence number longer than the limit of 20, read back as the same text")
                    .isEqualTo(records.get(0).sequenceNumber());
        } finally {
            plugin.close();
            engine.close();
        }
    }
}
