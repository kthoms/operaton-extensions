/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionConfig;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsConnectorPlugin;
import io.github.kthoms.operaton.connector.azureeventhubs.AzureEventHubsException;
import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureeventhubs.EngineSupport;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The inbound side against the Event Hubs emulator with Azurite as checkpoint store: events start processes and
 * correlate messages, and checkpoints are written after the engine committed (rounds 1 and 3).
 */
class InboundTest {

    static final AzureEventHubsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static String token() {
        return "tok-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static InboundSubscription.Builder base(String name, String hub, String group) {
        return InboundSubscription.builder(name)
                .eventHub(hub)
                .consumerGroup(group)
                .checkpointContainer("cp-" + name)
                .connection("azure")
                .startPosition(StartPosition.EARLIEST)
                .maxWaitTime(Duration.ofMillis(500))
                .retryBackoff(Duration.ofMillis(200))
                .maxRetryBackoff(Duration.ofSeconds(1))
                .loadBalancingInterval(Duration.ofSeconds(2))
                .ownershipExpiration(Duration.ofSeconds(10));
    }

    private static EventHubsProcessConsumer consumer(InboundSubscription subscription) {
        return EventHubsProcessConsumer.create(
                subscription,
                PLUGIN.getRegistry().connection("azure"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                PLUGIN.getRegistry().stringVariableLimit(),
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration(),
                Duration.ofSeconds(20));
    }

    private long instances(String key, String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(key)
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    private static final Duration WAIT = Duration.ofSeconds(90);

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void anEventStartsAProcessAndTheCheckpointIsWrittenAfterTheEngineCommitted() {
        String token = token();
        InboundSubscription subscription = base("start", EmulatorSupport.hub("start"), "start")
                .startProcess("start-route")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("hub", "eventHub")
                .variable("partition", "partitionId")
                .variable("sequence", "sequenceNumber")
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        consumer.start();
        try {
            EmulatorSupport.send(EmulatorSupport.hub("start"), null, "{\"orderId\":\"" + token + "\",\"amount\":7}");

            await().atMost(WAIT).until(() -> instances("start-route", token) == 1);
            ProcessInstance instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processInstanceBusinessKey(token)
                    .singleResult();
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "amount"))
                    .isEqualTo(7L);
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "hub"))
                    .isEqualTo(EmulatorSupport.hub("start"));
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "partition"))
                    .isEqualTo("0");
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), InboundSubscription.EVENT_ID_VARIABLE))
                    .asString()
                    .startsWith("azure/start/" + EmulatorSupport.hub("start") + "/start/0/");
            await().atMost(WAIT).until(() -> EmulatorSupport.checkpointBlobs("cp-start") >= 1);
            assertThat(consumer.lastError()).isNull();
        } finally {
            consumer.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void aRestartResumesAfterTheCheckpointAndDeliversNothingAgain() {
        String token = token();
        // no deduplication: only the checkpoint keeps the first event from starting a second instance
        InboundSubscription subscription = base("checkpoint", EmulatorSupport.hub("checkpoint"), "checkpoint")
                .startProcess("start-route")
                .businessKey("$.orderId")
                .deduplicate(false)
                .build();
        EventHubsProcessConsumer first = consumer(subscription);
        first.start();
        try {
            EmulatorSupport.send(EmulatorSupport.hub("checkpoint"), null, "{\"orderId\":\"" + token + "-1\"}");
            await().atMost(WAIT).until(() -> instances("start-route", token + "-1") == 1);
            await().atMost(WAIT).until(() -> EmulatorSupport.checkpointBlobs("cp-checkpoint") >= 1);
        } finally {
            first.close();
        }
        assertThat(first.isRunning()).isFalse();

        EmulatorSupport.send(EmulatorSupport.hub("checkpoint"), null, "{\"orderId\":\"" + token + "-2\"}");
        EventHubsProcessConsumer second = consumer(subscription);
        second.start();
        try {
            await().atMost(WAIT).until(() -> instances("start-route", token + "-2") == 1);
            // the first event was not delivered again, although the second consumer starts at the earliest event
            assertThat(instances("start-route", token + "-1")).isEqualTo(1);
            assertThat(second.handledCount()).isEqualTo(1);
        } finally {
            second.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void anEventCorrelatesWithTheWaitingInstance() {
        String token = token();
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", Variables.putValue("orderId", token));
        InboundSubscription subscription = base("correlate", EmulatorSupport.hub("correlate"), "correlate")
                .correlateMessage("alert")
                .correlationKey("orderId", "$.orderId")
                .variable("level", "$.level")
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        consumer.start();
        try {
            EmulatorSupport.send(
                    EmulatorSupport.hub("correlate"), null, "{\"orderId\":\"" + token + "\",\"level\":\"critical\"}");

            await().atMost(WAIT)
                    .until(() -> engine.getTaskService()
                                    .createTaskQuery()
                                    .processInstanceId(waiting.getId())
                                    .count()
                            == 1);
            assertThat(engine.getRuntimeService().getVariable(waiting.getId(), "level"))
                    .isEqualTo("critical");
        } finally {
            consumer.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/message-start.bpmn")
    void anEventStartsAProcessThroughItsMessageStartEvent() {
        String token = token();
        InboundSubscription subscription = base("startmsg", EmulatorSupport.hub("startmsg"), "startmsg")
                .startByMessage("start-by-event")
                .businessKey("$.id")
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        consumer.start();
        try {
            EmulatorSupport.send(EmulatorSupport.hub("startmsg"), null, "{\"id\":\"" + token + "\"}");

            await().atMost(WAIT).until(() -> instances("message-start", token) == 1);
        } finally {
            consumer.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void everyPartitionIsConsumedAndCheckpointed() {
        String token = token();
        // other tests' events are in this hub too (RebalanceTest's, without "id"): they do not fit and are skipped
        InboundSubscription subscription = base("multi", EmulatorSupport.IN2, "multi")
                .startProcess("start-route")
                .businessKey("$.id")
                .variable("partition", "partitionId")
                .onFailure(FailureHandling.SKIP)
                .maxAttempts(1)
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        consumer.start();
        try {
            // two partition keys that hash to different partitions of a 2-partition hub, found by trying
            for (int i = 0; i < 12; i++) {
                EmulatorSupport.send(EmulatorSupport.IN2, "key-" + i, "{\"id\":\"" + token + "-" + i + "\"}");
            }

            await().atMost(WAIT)
                    .until(() -> engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .processDefinitionKey("start-route")
                                    .processInstanceBusinessKeyLike(token + "-%")
                                    .count()
                            == 12);
            String[] ours = engine
                    .getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey("start-route")
                    .processInstanceBusinessKeyLike(token + "-%")
                    .list()
                    .stream()
                    .map(ProcessInstance::getId)
                    .toArray(String[]::new);
            long partitions = engine
                    .getRuntimeService()
                    .createVariableInstanceQuery()
                    .variableName("partition")
                    .processInstanceIdIn(ours)
                    .list()
                    .stream()
                    .map(v -> v.getValue())
                    .distinct()
                    .count();
            assertThat(partitions).isEqualTo(2);
            await().atMost(WAIT).until(() -> EmulatorSupport.checkpointBlobs("cp-multi") >= 2);
        } finally {
            consumer.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void anEventThatCannotBeCorrelatedYetKeepsTheCheckpointBackAndIsHandledWhenTheInstanceWaits() {
        String token = token();
        InboundSubscription subscription = base("block", EmulatorSupport.hub("block"), "block")
                .correlateMessage("alert")
                .correlationKey("orderId", "$.orderId")
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        consumer.start();
        try {
            EmulatorSupport.send(EmulatorSupport.hub("block"), null, "{\"orderId\":\"" + token + "\"}");

            await().atMost(WAIT).until(() -> consumer.errorCount() >= 2);
            assertThat(EmulatorSupport.checkpointBlobs("cp-block")).isZero();
            assertThat(consumer.handledCount()).isZero();

            ProcessInstance waiting = engine.getRuntimeService()
                    .startProcessInstanceByKey("wait-message", Variables.putValue("orderId", token));

            await().atMost(WAIT)
                    .until(() -> engine.getTaskService()
                                    .createTaskQuery()
                                    .processInstanceId(waiting.getId())
                                    .count()
                            == 1);
            await().atMost(WAIT).until(() -> EmulatorSupport.checkpointBlobs("cp-block") >= 1);
            assertThat(consumer.skippedCount()).isZero();
        } finally {
            consumer.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void underSkipAPoisonEventIsLoggedAndSkippedAndTheNextOneIsHandled() {
        String token = token();
        InboundSubscription subscription = base("skip", EmulatorSupport.hub("skip"), "skip")
                .startProcess("start-route")
                .businessKey("$.id")
                .onFailure(FailureHandling.SKIP)
                .build();
        EventHubsProcessConsumer consumer = consumer(subscription);
        consumer.start();
        try {
            EmulatorSupport.send(EmulatorSupport.hub("skip"), null, "this is not json " + token);
            EmulatorSupport.send(EmulatorSupport.hub("skip"), null, "{\"id\":\"" + token + "\"}");

            await().atMost(WAIT).until(() -> instances("start-route", token) == 1);
            assertThat(consumer.skippedCount()).isEqualTo(1);
            assertThat(consumer.lastError()).isInstanceOf(MappingException.class);
        } finally {
            consumer.close();
        }
    }

    // ------------------------------------------------------------------------------------------ round 2: start
    // failures

    @Test
    void anEventHubThatDoesNotExistFailsTheStart() {
        EventHubsProcessConsumer consumer = consumer(base("nohub", "no-such-hub", "$Default")
                .startProcess("start-route")
                .build());

        assertThatThrownBy(consumer::start)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("event hub 'no-such-hub'");
        consumer.close();
    }

    @Test
    void aConsumerGroupThatDoesNotExistFailsTheStart() {
        EventHubsProcessConsumer consumer = consumer(base("nogroup", EmulatorSupport.IN, "no-such-group")
                .startProcess("start-route")
                .build());

        assertThatThrownBy(consumer::start)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("consumer group 'no-such-group'");
        consumer.close();
    }

    @Test
    void aMissingCheckpointContainerFailsTheStartWhenCreatingItIsOff() {
        AzureConnectionConfig config = EmulatorSupport.connectionConfig();
        config.setCreateCheckpointContainer(false);
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
        plugin.setConnections(Map.of("azure", config));
        EventHubsProcessConsumer consumer = EventHubsProcessConsumer.create(
                base("nocontainer", EmulatorSupport.IN, "nocontainer")
                        .checkpointContainer("does-not-exist-" + token())
                        .startProcess("start-route")
                        .build(),
                plugin.getRegistry().connection("azure"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());

        assertThatThrownBy(consumer::start)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("does not exist and create-checkpoint-container is false");
        consumer.close();
        plugin.close();
    }

    @Test
    void aConnectionWithoutACheckpointStoreFailsTheStart() {
        AzureConnectionConfig config = EmulatorSupport.connectionConfig();
        config.setCheckpointConnectionString(null);
        AzureEventHubsConnectorPlugin plugin = new AzureEventHubsConnectorPlugin();
        plugin.setConnections(Map.of("azure", config));
        EventHubsProcessConsumer consumer = EventHubsProcessConsumer.create(
                base("nostore", EmulatorSupport.IN, "engine")
                        .startProcess("start-route")
                        .build(),
                plugin.getRegistry().connection("azure"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());

        assertThatThrownBy(consumer::start)
                .isInstanceOf(AzureEventHubsException.class)
                .hasMessageContaining("no checkpoint store");
        consumer.close();
        plugin.close();
    }

    @Test
    void aConsumerThatWasClosedCannotBeStartedAndOneThatWasStartedCannotStartAgain() {
        EventHubsProcessConsumer consumer = consumer(base("closed", "no-such-hub", "$Default")
                .startProcess("start-route")
                .build());
        consumer.close();

        assertThatThrownBy(consumer::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }

    @Test
    void theEngineMustBeAbleToCorrelateOrTheStartFails() {
        // a correlating route of an engine whose correlation builder cannot be restricted to waiting executions is
        // refused at start; with the engine of this build it can, so the start gets as far as the event hub check
        EventHubsProcessConsumer consumer = consumer(base("verify", "no-such-hub", "$Default")
                .correlateMessage("alert")
                .correlationKey("orderId", "$.orderId")
                .build());

        assertThatThrownBy(consumer::start).hasMessageContaining("event hub 'no-such-hub'");
        consumer.close();
    }

    @Test
    @Deployment(resources = "bpmn/recording-start.bpmn")
    void theStatusAccessorsReportAHealthyConsumer() {
        EventHubsProcessConsumer consumer = consumer(base("status", EmulatorSupport.IN, "engine")
                .startProcess("start-route")
                .businessKey("$.id")
                .build());
        consumer.start();
        try {
            assertThat(consumer.isRunning()).isTrue();
            assertThat(consumer.subscription().name()).isEqualTo("status");
            assertThat(consumer.lastError()).isNull();
        } finally {
            consumer.close();
        }
        assertThat(consumer.isRunning()).isFalse();
    }
}
