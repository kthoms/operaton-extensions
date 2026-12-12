/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.redis.CountingFailingDelegate;
import io.github.kthoms.operaton.connector.redis.EngineSupport;
import io.github.kthoms.operaton.connector.redis.RedisConnectorPlugin;
import io.github.kthoms.operaton.connector.redis.RedisServer;
import io.lettuce.core.Consumer;
import io.lettuce.core.Range;
import io.lettuce.core.XReadArgs.StreamOffset;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side against an embedded engine and a real Redis. */
class InboundTest {

    static final RedisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private RedisStreamConsumer consumer;

    @AfterEach
    void stop() {
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private RedisStreamConsumer start(StreamSubscription subscription) {
        consumer = RedisStreamConsumer.create(
                subscription,
                PLUGIN.getConnections().get(null),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumer.start();
        return consumer;
    }

    private StreamSubscription.Builder startOrders(String name, String stream) {
        return StreamSubscription.builder(name).stream(stream)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "field:payload#$.amount")
                .variable("customer", "field:payload#$.customer.name")
                .variable("orderId", "$.orderId")
                .variable("trace", "field:traceparent?")
                .variable("entryId", "id")
                .pollTimeout(Duration.ofMillis(300))
                .initialBackoff(Duration.ofMillis(200))
                .maxBackoff(Duration.ofMillis(400));
    }

    private static long pending(String stream, String group) {
        return RedisServer.redis().xpending(stream, group).getCount();
    }

    private static long count(String processKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey(processKey)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void entryStartsAProcessWithMappedBusinessKeyAndTypedVariablesAndIsAcknowledged() {
        String stream = RedisServer.key("orders");
        StreamSubscription sub = startOrders("start", stream).build();
        start(sub);

        String id = RedisServer.redis()
                .xadd(
                        stream,
                        Map.of(
                                "orderId",
                                "o-1",
                                "payload",
                                "{\"amount\":250,\"customer\":{\"name\":\"alice\"}}",
                                "traceparent",
                                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));

        await().atMost(Duration.ofSeconds(20)).until(() -> count("wait-task") == 1);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "amount"))
                .isEqualTo(250L);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "customer"))
                .isEqualTo("alice");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "orderId"))
                .isEqualTo("o-1");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "trace"))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "entryId"))
                .isEqualTo(id);
        await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, sub.group()) == 0);
        assertThat(RedisServer.redis().exists(stream + ".dlq")).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void withoutVariablesThePayloadIsAllFieldsAsJson() {
        String stream = RedisServer.key("orders");
        start(StreamSubscription.builder("payload").stream(stream)
                .startProcess("wait-task")
                .pollTimeout(Duration.ofMillis(300))
                .build());

        RedisServer.redis().xadd(stream, Map.of("a", "1"));

        await().atMost(Duration.ofSeconds(20)).until(() -> count("wait-task") == 1);
        ProcessInstance instance =
                engine.getRuntimeService().createProcessInstanceQuery().singleResult();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "payload"))
                .isEqualTo("{\"a\":\"1\"}");
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void entryCorrelatesAMessageToTheWaitingInstance() {
        String stream = RedisServer.key("payments");
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", "bk-77", Variables.putValue("orderId", "o-77"));
        start(StreamSubscription.builder("correlate").stream(stream)
                .correlateMessage("payment-received")
                .correlationKey("orderId", "$.orderId")
                .variable("paid", "$.paid")
                .pollTimeout(Duration.ofMillis(300))
                .build());

        RedisServer.redis().xadd(stream, Map.of("orderId", "o-77", "paid", "true"));

        await().atMost(Duration.ofSeconds(20))
                .until(() -> engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .count()
                        == 0);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(waiting.getId())
                        .variableName("paid")
                        .singleResult()
                        .getValue())
                .isEqualTo("true");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void entryThatDoesNotFitTheMappingGoesToTheDeadLetterStreamAndIsAcknowledged() {
        String stream = RedisServer.key("orders");
        StreamSubscription sub = startOrders("poison", stream).build();
        start(sub);

        String id = RedisServer.redis().xadd(stream, Map.of("orderId", "o-bad", "payload", "this is not json"));

        await().atMost(Duration.ofSeconds(20)).until(() -> RedisServer.redis().xlen(sub.deadLetterStream()) == 1);
        var dead = RedisServer.redis()
                .xrange(sub.deadLetterStream(), Range.create("-", "+"))
                .get(0)
                .getBody();
        assertThat(dead)
                .containsEntry("orderId", "o-bad")
                .containsEntry("payload", "this is not json")
                .containsEntry("dlt-subscription", "poison")
                .containsEntry("dlt-original-stream", stream)
                .containsEntry("dlt-original-id", id)
                .containsEntry("dlt-group", sub.group());
        assertThat(dead.get("dlt-reason")).contains("not valid JSON");
        await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, sub.group()) == 0);
        assertThat(count("wait-task")).isZero();
    }

    @Test
    void skipDropsThePoisonEntryWithoutADeadLetterStream() {
        String stream = RedisServer.key("orders");
        StreamSubscription sub =
                startOrders("skip", stream).onPoison(PoisonHandling.SKIP).build();
        start(sub);

        RedisServer.redis().xadd(stream, Map.of("payload", "{}"));

        await().atMost(Duration.ofSeconds(20))
                .until(() -> RedisServer.redis().xinfoGroups(stream).stream()
                        .anyMatch(g -> g.toString().contains("lag")));
        await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, sub.group()) == 0);
        assertThat(RedisServer.redis().exists(stream + ".dlq")).isZero();
    }

    @Test
    void engineFailureIsRetriedThenDeadLettered() {
        String stream = RedisServer.key("orders");
        // no such process definition: the engine call fails every time
        StreamSubscription sub = StreamSubscription.builder("failing").stream(stream)
                .startProcess("no-such-process")
                .maxAttempts(3)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .claimIdle(Duration.ofSeconds(30))
                .pollTimeout(Duration.ofMillis(300))
                .build();
        start(sub);

        RedisServer.redis().xadd(stream, Map.of("a", "1"));

        await().atMost(Duration.ofSeconds(20)).until(() -> RedisServer.redis().xlen(sub.deadLetterStream()) == 1);
        var dead = RedisServer.redis()
                .xrange(sub.deadLetterStream(), Range.create("-", "+"))
                .get(0)
                .getBody();
        assertThat(dead.get("dlt-reason")).contains("the engine call failed 3 times");
        await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, sub.group()) == 0);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void entryOfADeadConsumerIsClaimedAndProcessed() {
        String stream = RedisServer.key("orders");
        String group = "operaton-claim";
        RedisServer.redis()
                .xgroupCreate(
                        StreamOffset.from(stream, "0"), group, new io.lettuce.core.XGroupCreateArgs().mkstream(true));
        RedisServer.redis().xadd(stream, Map.of("orderId", "o-orphan"));
        // a consumer that read the entry and died without acknowledging it
        var read = RedisServer.redis()
                .xreadgroup(Consumer.from(group, "dead-consumer"), StreamOffset.lastConsumed(stream));
        assertThat(read).hasSize(1);
        StreamSubscription sub = StreamSubscription.builder("claim").stream(stream)
                .group(group)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .claimIdle(Duration.ofSeconds(2))
                .maxAttempts(2)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .pollTimeout(Duration.ofMillis(300))
                .build();

        start(sub);

        await().atMost(Duration.ofSeconds(30)).until(() -> count("wait-task") == 1);
        await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, group) == 0);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("o-orphan")
                        .count())
                .isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void groupStartIdOfNowIgnoresHistory() {
        String stream = RedisServer.key("orders");
        RedisServer.redis().xadd(stream, Map.of("orderId", "old"));
        start(StreamSubscription.builder("fresh").stream(stream)
                .groupStartId("$")
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .pollTimeout(Duration.ofMillis(300))
                .build());

        RedisServer.redis().xadd(stream, Map.of("orderId", "new"));

        await().atMost(Duration.ofSeconds(20)).until(() -> count("wait-task") == 1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("new")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void missingGroupWithoutCreateGroupFailsTheStart() {
        String stream = RedisServer.key("orders");
        RedisServer.redis().xadd(stream, Map.of("a", "1"));
        StreamSubscription sub = StreamSubscription.builder("nogroup").stream(stream)
                .createGroup(false)
                .startProcess("wait-task")
                .build();
        consumer = RedisStreamConsumer.create(
                sub,
                PLUGIN.getConnections().get(null),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(5));

        org.assertj.core.api.Assertions.assertThatThrownBy(consumer::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("the consumer group 'operaton-nogroup' does not exist");
    }

    @Test
    void stoppingLeavesTheGroupWithoutAStaleConsumerAndIsIdempotent() {
        String stream = RedisServer.key("orders");
        StreamSubscription sub = startOrders("leave", stream).concurrency(2).build();
        start(sub);
        await().atMost(Duration.ofSeconds(10))
                .until(() ->
                        RedisServer.redis().xinfoConsumers(stream, sub.group()).size() == 2);
        assertThat(consumer.isRunning()).isTrue();

        consumer.close();
        consumer.close();

        assertThat(consumer.isRunning()).isFalse();
        assertThat(RedisServer.redis().xinfoConsumers(stream, sub.group())).isEmpty();
        assertThat(consumer.failures()).isEmpty();
    }

    @Test
    void isRunningIsFalseTheMomentCloseReturns() {
        for (int cycle = 0; cycle < 50; cycle++) {
            StreamSubscription sub = startOrders("stoprace" + cycle, RedisServer.key("orders-stoprace" + cycle))
                    .concurrency(2)
                    .build();
            start(sub);
            assertThat(consumer.isRunning())
                    .as("running after start, cycle %d", cycle)
                    .isTrue();

            consumer.close();

            assertThat(consumer.isRunning())
                    .as("isRunning right after close(), cycle %d", cycle)
                    .isFalse();
        }
    }

    @Test
    void commandTimeoutMustExceedThePollTimeout() {
        StreamSubscription sub = StreamSubscription.builder("slow").stream(RedisServer.key("orders"))
                .startProcess("wait-task")
                .pollTimeout(Duration.ofSeconds(30))
                .build();
        consumer = RedisStreamConsumer.create(
                sub,
                PLUGIN.getConnections().get(null),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(5));

        org.assertj.core.api.Assertions.assertThatThrownBy(consumer::start)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must exceed the pollTimeout");
    }

    @Test
    void pluginStartsAndStopsTheConfiguredSubscriptions() {
        RedisConnectorPlugin plugin = EngineSupport.plugin();
        String stream = RedisServer.key("orders");
        plugin.setSubscriptions(List.of(StreamSubscription.builder("plugin").stream(stream)
                .startProcess("wait-task")
                .pollTimeout(Duration.ofMillis(300))
                .build()));
        try {
            plugin.startConsumers(engine.getProcessEngine());
            assertThat(plugin.getConsumers()).hasSize(1);
            assertThat(plugin.getConsumers().get(0).isRunning()).isTrue();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> plugin.startConsumers(engine.getProcessEngine()))
                    .hasMessageContaining("already started");
        } finally {
            plugin.close();
        }
        assertThat(plugin.getConsumers()).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/count-and-fail.bpmn")
    void entriesOfABatchAreNotHandledTwiceWhenAnotherConsumerClaims() {
        String stream = RedisServer.key("batch");
        // 2 attempts, 700 ms back-off, claimIdle 1.5 s: entries 3 and 4 of a batch of 4 wait more than claimIdle
        // after the read before the first consumer reaches them
        StreamSubscription.Builder template = StreamSubscription.builder("batch").stream(stream)
                .startProcess("count-and-fail")
                .businessKey("$.orderId")
                .batchSize(4)
                .maxAttempts(2)
                .initialBackoff(Duration.ofMillis(700))
                .maxBackoff(Duration.ofMillis(700))
                .claimIdle(Duration.ofMillis(1500))
                .pollTimeout(Duration.ofMillis(300));
        StreamSubscription sub = template.build();
        for (int i = 1; i <= 4; i++) {
            RedisServer.redis().xadd(stream, Map.of("orderId", "batch-" + i));
        }
        RedisStreamConsumer first = RedisStreamConsumer.create(
                sub,
                PLUGIN.getConnections().get(null),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        RedisStreamConsumer second = RedisStreamConsumer.create(
                sub,
                PLUGIN.getConnections().get(null),
                engine.getRuntimeService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        try {
            first.start();
            second.start();

            await().atMost(Duration.ofSeconds(60))
                    .until(() -> RedisServer.redis().xlen(sub.deadLetterStream()) == 4);
            await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, sub.group()) == 0);

            for (int i = 1; i <= 4; i++) {
                assertThat(CountingFailingDelegate.calls("batch-" + i))
                        .as("engine attempts of entry %d", i)
                        .isEqualTo(2);
            }
            assertThat(RedisServer.redis().xlen(sub.deadLetterStream())).isEqualTo(4);
        } finally {
            first.close();
            second.close();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anEntryDeliveredMoreOftenThanMaxAttemptsIsDeadLetteredWithoutCallingTheEngine() {
        String stream = RedisServer.key("crashy");
        String group = "operaton-crashy";
        RedisServer.redis()
                .xgroupCreate(
                        StreamOffset.from(stream, "0"), group, new io.lettuce.core.XGroupCreateArgs().mkstream(true));
        String id = RedisServer.redis().xadd(stream, Map.of("orderId", "o-crashy"));
        RedisServer.redis().xreadgroup(Consumer.from(group, "crashed-0"), StreamOffset.lastConsumed(stream));
        // four more deliveries to consumers that died: five in all, one more than maxAttempts 3 allows once claimed
        for (int i = 1; i <= 4; i++) {
            RedisServer.redis()
                    .xclaim(
                            stream,
                            Consumer.from(group, "crashed-" + i),
                            io.lettuce.core.XClaimArgs.Builder.minIdleTime(0),
                            id);
        }
        StreamSubscription sub = StreamSubscription.builder("crashy").stream(stream)
                .group(group)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .claimIdle(Duration.ofSeconds(1))
                .maxAttempts(3)
                .initialBackoff(Duration.ofMillis(100))
                .maxBackoff(Duration.ofMillis(200))
                .pollTimeout(Duration.ofMillis(300))
                .build();

        start(sub);

        await().atMost(Duration.ofSeconds(30)).until(() -> RedisServer.redis().xlen(sub.deadLetterStream()) == 1);
        var dead = RedisServer.redis()
                .xrange(sub.deadLetterStream(), Range.create("-", "+"))
                .get(0)
                .getBody();
        assertThat(dead).containsEntry("orderId", "o-crashy").containsEntry("dlt-original-id", id);
        assertThat(dead.get("dlt-reason")).contains("delivered 6 times without being acknowledged (maxAttempts 3)");
        await().atMost(Duration.ofSeconds(10)).until(() -> pending(stream, group) == 0);
        assertThat(count("wait-task")).isZero();
    }
}
