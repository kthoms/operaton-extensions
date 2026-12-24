/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisPlugin;
import io.github.kthoms.operaton.connector.awskinesis.EngineSupport;
import io.github.kthoms.operaton.connector.awskinesis.LocalStackSupport;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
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

/** The inbound side against an embedded engine and a real Kinesis and DynamoDB (LocalStack). */
class InboundTest {

    static final AwsKinesisPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private final List<KinesisProcessConsumer> consumers = new ArrayList<>();
    private final List<AwsConnectionRegistry> extraRegistries = new ArrayList<>();

    @AfterEach
    void stop() {
        consumers.forEach(KinesisProcessConsumer::close);
        consumers.clear();
        extraRegistries.forEach(AwsConnectionRegistry::close);
        extraRegistries.clear();
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private KinesisProcessConsumer start(InboundSubscription subscription) {
        return start(subscription, PLUGIN.getRegistry());
    }

    private KinesisProcessConsumer start(InboundSubscription subscription, AwsConnectionRegistry registry) {
        KinesisProcessConsumer consumer = KinesisProcessConsumer.create(
                subscription,
                registry.connection("aws"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumers.add(consumer);
        consumer.start();
        return consumer;
    }

    /** A second node: another registry with its own worker id and the same checkpoint table. */
    private AwsConnectionRegistry secondNode(String workerId) {
        AwsConnectionConfig config = PLUGIN.getRegistry().connection("aws").config();
        config.setWorkerId(workerId);
        AwsConnectionRegistry registry =
                new AwsConnectionRegistry(Map.of("aws", config), "aws", DeliveryFailureMode.LOG.handler());
        extraRegistries.add(registry);
        return registry;
    }

    private static InboundSubscription.Builder orders(String stream) {
        return InboundSubscription.builder("orders").stream(stream)
                .startProcess("wait-task")
                .businessKey("$.orderId")
                .variable("amount", "$.amount")
                .variable("customer", "$.customer.name?")
                .variable("shard", "shardId")
                .variable("partition", "partitionKey")
                .startPosition(StartPosition.EARLIEST)
                .pollInterval(Duration.ofMillis(200))
                .retryBackoff(Duration.ofMillis(500))
                .maxRetryBackoff(Duration.ofSeconds(1));
    }

    private static long instances(String businessKey) {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .count();
    }

    private static long allInstances() {
        return engine.getRuntimeService().createProcessInstanceQuery().count();
    }

    private static String order(String id) {
        return "{\"orderId\":\"" + id + "\",\"amount\":99,\"customer\":{\"name\":\"Ada\"}}";
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void recordStartsAProcessWithMappedValues() {
        String stream = LocalStackSupport.createStream("start", 1);
        start(orders(stream).build());

        LocalStackSupport.put(stream, "cust-1", order("o-1"));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("o-1") == 1);
        ProcessInstance instance = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("o-1")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariables(instance.getId()))
                .containsEntry("amount", 99L)
                .containsEntry("customer", "Ada")
                .containsEntry("partition", "cust-1")
                .containsKey(InboundSubscription.EVENT_ID_VARIABLE);
        assertThat((String) engine.getRuntimeService().getVariable(instance.getId(), "shard"))
                .startsWith("shardId-");
    }

    @Test
    @Deployment(resources = "bpmn/wait-message.bpmn")
    void recordCorrelatesAMessageToTheWaitingInstance() {
        String stream = LocalStackSupport.createStream("correlate", 1);
        ProcessInstance waiting = engine.getRuntimeService()
                .startProcessInstanceByKey("wait-message", Variables.putValue("orderId", "o-9"));
        start(InboundSubscription.builder("payments").stream(stream)
                .correlateMessage("payment-received")
                .correlationKey("orderId", "$.orderId")
                .startPosition(StartPosition.EARLIEST)
                .pollInterval(Duration.ofMillis(200))
                .build());

        LocalStackSupport.put(stream, "k", "{\"orderId\":\"o-9\"}");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(waiting.getId())
                                .count()
                        == 0);
    }

    @Test
    @Deployment(resources = "bpmn/message-start.bpmn")
    void recordStartsAProcessByItsMessageStartEvent() {
        String stream = LocalStackSupport.createStream("bymessage", 1);
        start(InboundSubscription.builder("placed").stream(stream)
                .startByMessage("order-placed")
                .businessKey("$.orderId")
                .startPosition(StartPosition.EARLIEST)
                .pollInterval(Duration.ofMillis(200))
                .build());

        LocalStackSupport.put(stream, "k", "{\"orderId\":\"o-5\"}");

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("o-5") == 1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aRestartGoesOnAfterTheCheckpointWithoutDuplicates() {
        String stream = LocalStackSupport.createStream("resume", 1);
        KinesisProcessConsumer first = start(orders(stream).build());
        LocalStackSupport.put(stream, "k", order("r-1"));
        LocalStackSupport.put(stream, "k", order("r-2"));
        await().atMost(Duration.ofSeconds(30)).until(() -> first.handledCount() == 2);
        first.close();
        assertThat(first.ownedShards()).isEmpty();

        LocalStackSupport.put(stream, "k", order("r-3"));
        KinesisProcessConsumer second = start(orders(stream).build());

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("r-3") == 1);
        assertThat(second.handledCount()).isEqualTo(1);
        assertThat(allInstances()).isEqualTo(3);
        assertThat(instances("r-1")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void latestSkipsRecordsThatWereThereBeforeTheStart() {
        try (io.github.kthoms.operaton.connector.awskinesis.LogCapture log =
                new io.github.kthoms.operaton.connector.awskinesis.LogCapture()) {
            latest(log);
        }
    }

    private void latest(io.github.kthoms.operaton.connector.awskinesis.LogCapture log) {
        String stream = LocalStackSupport.createStream("latest", 1);
        LocalStackSupport.put(stream, "k", order("old"));
        // LATEST is a point in time: let the old record be clearly in the past
        await().pollDelay(Duration.ofSeconds(2)).until(() -> true);
        start(orders(stream).startPosition(StartPosition.LATEST).build());
        // the consumer thread needs a moment to take its iterator before the new record is written
        await().pollDelay(Duration.ofSeconds(2)).until(() -> true);
        LocalStackSupport.put(stream, "k", order("new"));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("new") == 1);
        assertThat(
                        engine
                                .getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("old")
                                .list()
                                .stream()
                                .map(i -> engine.getRuntimeService()
                                        .getVariable(i.getId(), InboundSubscription.EVENT_ID_VARIABLE))
                                .toList())
                .as("the stream is " + stream + "\n" + log.text())
                .isEmpty();
        assertThat(instances("old")).isZero();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void blockHoldsTheShardAtTheFailingRecordAndNothingIsLost() {
        String stream = LocalStackSupport.createStream("block", 1);
        KinesisProcessConsumer consumer = start(orders(stream).build());
        LocalStackSupport.put(stream, "k", order("b-1"));
        // no orderId: the business key mapping cannot be satisfied
        LocalStackSupport.put(stream, "k", "{\"amount\":1}");
        LocalStackSupport.put(stream, "k", order("b-3"));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("b-1") == 1);
        await().pollDelay(Duration.ofSeconds(3)).until(() -> true);
        assertThat(instances("b-3"))
                .as("the record behind the failing one waits")
                .isZero();
        assertThat(consumer.skippedCount()).isZero();
        assertThat(consumer.handledCount()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void skipGivesTheFailingRecordUpAndGoesOn() {
        String stream = LocalStackSupport.createStream("skip", 1);
        KinesisProcessConsumer consumer = start(
                orders(stream).onFailure(FailureHandling.SKIP).maxAttempts(2).build());
        LocalStackSupport.put(stream, "k", "{\"amount\":1}");
        LocalStackSupport.put(stream, "k", order("s-2"));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("s-2") == 1);
        assertThat(consumer.skippedCount()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void notJsonAndNotUtf8RecordsAreNotHandled() {
        String stream = LocalStackSupport.createStream("poison", 1);
        KinesisProcessConsumer consumer =
                start(orders(stream).onFailure(FailureHandling.SKIP).build());
        LocalStackSupport.put(stream, "k", "this is not json");
        LocalStackSupport.kinesis()
                .putRecord(b -> b.streamName(stream)
                        .partitionKey("k")
                        .data(software.amazon.awssdk.core.SdkBytes.fromByteArray(new byte[] {(byte) 0xC3, 0x28})));
        LocalStackSupport.put(stream, "k", order("p-3"));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("p-3") == 1);
        assertThat(consumer.skippedCount()).isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void jsonDepthCapPassesAtTheCapAndFailsOneAbove() {
        String stream = LocalStackSupport.createStream("depth", 1);
        int cap = 5;
        KinesisProcessConsumer consumer = start(
                orders(stream).onFailure(FailureHandling.SKIP).maxJsonDepth(cap).build());
        // the document {"orderId":"d-ok","amount":1,"x":{...}} nests the object itself (1) plus the nested objects
        LocalStackSupport.put(stream, "k", nested("d-ok", cap - 1));
        LocalStackSupport.put(stream, "k", nested("d-too-deep", cap));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("d-ok") == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> consumer.skippedCount() == 1);
        assertThat(instances("d-too-deep")).isZero();
    }

    private static String nested(String id, int extraLevels) {
        StringBuilder open = new StringBuilder();
        StringBuilder close = new StringBuilder();
        for (int i = 0; i < extraLevels; i++) {
            open.append("{\"n\":");
            close.append('}');
        }
        return "{\"orderId\":\"" + id + "\",\"amount\":1,\"x\":" + open + "1" + close + "}";
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void bodyLimitPassesAtTheCapAndFailsOneAbove() {
        String stream = LocalStackSupport.createStream("size", 1);
        int cap = order("size-ok").length() + 20;
        KinesisProcessConsumer consumer = start(
                orders(stream).onFailure(FailureHandling.SKIP).maxBodyBytes(cap).build());
        LocalStackSupport.put(stream, "k", padded(order("size-ok"), cap));
        LocalStackSupport.put(stream, "k", padded(order("size-big"), cap + 1));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("size-ok") == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> consumer.skippedCount() == 1);
        assertThat(instances("size-big")).isZero();
    }

    private static String padded(String json, int bytes) {
        return json + " ".repeat(bytes - json.length());
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void twoNodesShareTheShardsAndEveryRecordIsHandledOnce() {
        String stream = LocalStackSupport.createStream("lease", 2);
        KinesisProcessConsumer a = start(orders(stream).build());
        KinesisProcessConsumer b = start(orders(stream).build(), secondNode("node-b"));
        for (int i = 0; i < 10; i++) {
            LocalStackSupport.put(stream, "key-" + i, order("l-" + i));
        }

        await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() == 10);
        await().pollDelay(Duration.ofSeconds(2)).until(() -> true);
        assertThat(allInstances()).isEqualTo(10);
        assertThat(a.handledCount() + b.handledCount()).isEqualTo(10);
        // a shard is owned by one node at a time
        assertThat(java.util.Collections.disjoint(a.ownedShards(), b.ownedShards()))
                .isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void childShardsAreReadAfterTheirParentWasReadToTheEnd() {
        String stream = LocalStackSupport.createStream("split", 1);
        start(orders(stream).shardRefreshInterval(Duration.ofSeconds(1)).build());
        LocalStackSupport.put(stream, "k", order("sp-1"));
        await().atMost(Duration.ofSeconds(30)).until(() -> instances("sp-1") == 1);

        var shard = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0);
        java.math.BigInteger start =
                new java.math.BigInteger(shard.hashKeyRange().startingHashKey());
        java.math.BigInteger end = new java.math.BigInteger(shard.hashKeyRange().endingHashKey());
        String middle = start.add(end).shiftRight(1).toString();
        LocalStackSupport.kinesis()
                .splitShard(
                        b -> b.streamName(stream).shardToSplit(shard.shardId()).newStartingHashKey(middle));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> LocalStackSupport.kinesis()
                        .describeStreamSummary(b -> b.streamName(stream))
                        .streamDescriptionSummary()
                        .streamStatusAsString()
                        .equals("ACTIVE"));
        for (int i = 0; i < 6; i++) {
            LocalStackSupport.put(stream, "key-" + i, order("sp-new-" + i));
        }

        await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() == 7);
    }
}
