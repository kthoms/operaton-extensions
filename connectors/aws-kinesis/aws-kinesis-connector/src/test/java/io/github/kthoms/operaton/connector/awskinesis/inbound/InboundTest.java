/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionConfig;
import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisConnectorPlugin;
import io.github.kthoms.operaton.connector.awskinesis.EngineSupport;
import io.github.kthoms.operaton.connector.awskinesis.LocalStackSupport;
import io.github.kthoms.operaton.connector.awskinesis.LogCapture;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The inbound side against an embedded engine and a real Kinesis and DynamoDB (LocalStack). */
class InboundTest {

    static final AwsKinesisConnectorPlugin PLUGIN = EngineSupport.plugin();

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
        return start(subscription, null, registry);
    }

    private KinesisProcessConsumer start(
            InboundSubscription subscription, CheckpointStore store, AwsConnectionRegistry registry) {
        return start(subscription, store, registry, null);
    }

    /** Starts a consumer whose Kinesis calls go through {@code client} (a recording proxy) from its first call on. */
    private KinesisProcessConsumer start(
            InboundSubscription subscription,
            CheckpointStore store,
            AwsConnectionRegistry registry,
            software.amazon.awssdk.services.kinesis.KinesisClient client) {
        KinesisProcessConsumer consumer = KinesisProcessConsumer.create(
                subscription,
                registry.connection("aws"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10),
                store);
        consumers.add(consumer);
        consumer.kinesisOverride = client;
        consumer.start();
        return consumer;
    }

    /**
     * The real client of the connection, with every requested shard iterator type recorded (in call order). When
     * {@code onFirstGetRecords} is given, the first GetRecords call runs it and then fails as an AWS 500 would.
     */
    private static software.amazon.awssdk.services.kinesis.KinesisClient recording(
            AwsConnectionRegistry registry, List<String> iteratorTypes, Runnable onFirstGetRecords) {
        var real = registry.connection("aws").kinesis();
        java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
        return (software.amazon.awssdk.services.kinesis.KinesisClient) java.lang.reflect.Proxy.newProxyInstance(
                InboundTest.class.getClassLoader(),
                new Class<?>[] {software.amazon.awssdk.services.kinesis.KinesisClient.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getShardIterator")
                            && args != null
                            && args[0]
                                    instanceof
                                    software.amazon.awssdk.services.kinesis.model.GetShardIteratorRequest request) {
                        iteratorTypes.add(request.shardIteratorTypeAsString());
                    }
                    if (method.getName().equals("getRecords")
                            && onFirstGetRecords != null
                            && failed.compareAndSet(false, true)) {
                        onFirstGetRecords.run();
                        throw software.amazon.awssdk.services.kinesis.model.KinesisException.builder()
                                .statusCode(500)
                                .message("failed-by-test")
                                .build();
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    /**
     * The real client of the connection with one shard left out of every shard list, as after the stream's retention
     * trimmed a closed parent away (LocalStack cannot be told to trim); the requested iterator types are recorded.
     */
    private static software.amazon.awssdk.services.kinesis.KinesisClient withoutShard(
            AwsConnectionRegistry registry, String trimmedShardId, List<String> iteratorTypes) {
        var real = registry.connection("aws").kinesis();
        return (software.amazon.awssdk.services.kinesis.KinesisClient) java.lang.reflect.Proxy.newProxyInstance(
                InboundTest.class.getClassLoader(),
                new Class<?>[] {software.amazon.awssdk.services.kinesis.KinesisClient.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getShardIterator")
                            && args != null
                            && args[0]
                                    instanceof
                                    software.amazon.awssdk.services.kinesis.model.GetShardIteratorRequest request) {
                        iteratorTypes.add(request.shardIteratorTypeAsString());
                    }
                    Object result;
                    try {
                        result = method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                    if (result instanceof software.amazon.awssdk.services.kinesis.model.ListShardsResponse list) {
                        return list.toBuilder()
                                .shards(list.shards().stream()
                                        .filter(shard -> !shard.shardId().equals(trimmedShardId))
                                        .toList())
                                .build();
                    }
                    return result;
                });
    }

    /** Splits the only shard of the stream in the middle and waits until the stream is active again. */
    private static String split(String stream) {
        var shard = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0);
        java.math.BigInteger from =
                new java.math.BigInteger(shard.hashKeyRange().startingHashKey());
        java.math.BigInteger to = new java.math.BigInteger(shard.hashKeyRange().endingHashKey());
        LocalStackSupport.kinesis()
                .splitShard(b -> b.streamName(stream)
                        .shardToSplit(shard.shardId())
                        .newStartingHashKey(from.add(to).shiftRight(1).toString()));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> LocalStackSupport.kinesis()
                        .describeStreamSummary(b -> b.streamName(stream))
                        .streamDescriptionSummary()
                        .streamStatusAsString()
                        .equals("ACTIVE"));
        return shard.shardId();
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
    void latestReadsTheRecordsThatArriveAfterTheStart() {
        // What LATEST leaves out is decided by the service. LocalStack's kinesis-mock does not decide it reliably (in
        // about one run in six a record written before the iterator was made comes back anyway, see the README), so
        // this test asserts what the connector controls: it reads from the start on, and reads each new record once.
        String stream = LocalStackSupport.createStream("latest", 1);
        List<String> iteratorTypes = java.util.Collections.synchronizedList(new ArrayList<>());
        KinesisProcessConsumer consumer = start(
                orders(stream)
                        .startPosition(StartPosition.LATEST)
                        .deduplicate(false)
                        .build(),
                null,
                PLUGIN.getRegistry(),
                recording(PLUGIN.getRegistry(), iteratorTypes, null));
        // the consumer has its LATEST iterator once it has read the shard for the first time
        await().atMost(Duration.ofSeconds(30)).until(() -> consumer.pollCount() >= 1);
        LocalStackSupport.put(stream, "k", order("new-1"));
        LocalStackSupport.put(stream, "k", order("new-2"));

        await().atMost(Duration.ofSeconds(30)).until(() -> allInstances() >= 2);
        assertThat(instances("new-1")).isEqualTo(1);
        assertThat(instances("new-2")).isEqualTo(1);
        assertThat(consumer.handledCount()).isEqualTo(2);
        // the part the connector decides: the first and only iterator of the shard is LATEST (not TRIM_HORIZON)
        assertThat(iteratorTypes).containsExactly("LATEST");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aLatestIteratorBuiltAgainBeforeAnyRecordReadsFromTheStoredStartTime() {
        String stream = LocalStackSupport.createStream("latestrebuild", 1);
        List<String> iteratorTypes = java.util.Collections.synchronizedList(new ArrayList<>());
        // the first read fails after a record was put behind the LATEST iterator: a rebuild that resolved LATEST again
        // would never see it
        KinesisProcessConsumer consumer = start(
                orders(stream).startPosition(StartPosition.LATEST).build(),
                null,
                PLUGIN.getRegistry(),
                recording(
                        PLUGIN.getRegistry(), iteratorTypes, () -> LocalStackSupport.put(stream, "k", order("rb-1"))));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("rb-1") == 1);
        assertThat(iteratorTypes).containsExactly("LATEST", "AT_TIMESTAMP");
        assertThat(consumer.handledCount()).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void theStartTimeOfALatestShardIsStoredBeforeTheFirstReadMinusTheClockSkewMargin() {
        String stream = LocalStackSupport.createStream("latestmarker", 1);
        MemoryCheckpointStore store = new MemoryCheckpointStore();
        Duration margin = Duration.ofMinutes(2);
        java.time.Instant before = java.time.Instant.now();
        KinesisProcessConsumer consumer = start(
                orders(stream)
                        .startPosition(StartPosition.LATEST)
                        .clockSkewMargin(margin)
                        .build(),
                store,
                PLUGIN.getRegistry());
        await().atMost(Duration.ofSeconds(30)).until(() -> consumer.pollCount() >= 1);
        java.time.Instant after = java.time.Instant.now();

        String shardId = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0)
                .shardId();
        java.time.Instant stored = CheckpointStore.startOf(store.read("orders#" + stream + "#" + shardId));
        assertThat(stored)
                .as("the start time lies the margin before the node's clock at the first read")
                .isBetween(before.minus(margin).truncatedTo(java.time.temporal.ChronoUnit.MILLIS), after.minus(margin));
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aNodeThatTakesOverAQuietLatestShardReadsTheRecordsWrittenDuringTheHandover() {
        String stream = LocalStackSupport.createStream("handover", 1);
        // both nodes on the DynamoDB checkpoint table of the connection
        KinesisProcessConsumer a =
                start(orders(stream).startPosition(StartPosition.LATEST).build());
        await().atMost(Duration.ofSeconds(30)).until(() -> a.pollCount() >= 1);
        // a rolling deploy: node A stops before any record arrived (no checkpoint of a record)
        a.close();
        LocalStackSupport.put(stream, "k", order("ho-1"));

        List<String> iteratorTypes = java.util.Collections.synchronizedList(new ArrayList<>());
        AwsConnectionRegistry nodeB = secondNode("node-b-handover");
        KinesisProcessConsumer b = start(
                orders(stream).startPosition(StartPosition.LATEST).build(),
                null,
                nodeB,
                recording(nodeB, iteratorTypes, null));

        await().atMost(Duration.ofSeconds(30)).until(() -> instances("ho-1") == 1);
        assertThat(b.handledCount()).isEqualTo(1);
        assertThat(iteratorTypes).containsExactly("AT_TIMESTAMP");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aQuietLatestShardSplitWhileNoNodeRunsIsReadToItsEndAndItsChildrenFromTheirStart() {
        String stream = LocalStackSupport.createStream("quietsplit", 1);
        KinesisProcessConsumer first =
                start(orders(stream).startPosition(StartPosition.LATEST).build());
        await().atMost(Duration.ofSeconds(30)).until(() -> first.pollCount() >= 1);
        // every node stops before a record arrived: only the start marker is stored for the shard
        first.close();
        LocalStackSupport.put(stream, "k", order("qs-parent"));
        split(stream);
        for (int i = 0; i < 6; i++) {
            LocalStackSupport.put(stream, "key-" + i, order("qs-c" + i));
        }

        List<String> iteratorTypes = java.util.Collections.synchronizedList(new ArrayList<>());
        start(
                orders(stream).startPosition(StartPosition.LATEST).build(),
                null,
                PLUGIN.getRegistry(),
                recording(PLUGIN.getRegistry(), iteratorTypes, null));

        await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() == 7);
        await().pollDelay(Duration.ofSeconds(3)).until(() -> true);
        assertThat(allInstances()).isEqualTo(7);
        assertThat(instances("qs-parent")).isEqualTo(1);
        // the closed parent from its stored start, the children from their oldest record
        assertThat(iteratorTypes).containsExactlyInAnyOrder("AT_TIMESTAMP", "TRIM_HORIZON", "TRIM_HORIZON");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aQuietChildTakenOverAfterItsParentWasTrimmedIsStillReadFromItsOldestRecord() {
        String stream = LocalStackSupport.createStream("trimmedparent", 1);
        MemoryCheckpointStore store = new MemoryCheckpointStore();
        InboundSubscription subscription = orders(stream)
                .startPosition(StartPosition.LATEST)
                .shardRefreshInterval(Duration.ofSeconds(1))
                .build();
        KinesisProcessConsumer a = start(subscription, store, PLUGIN.getRegistry());
        await().atMost(Duration.ofSeconds(30)).until(() -> a.pollCount() >= 1);
        String parent = split(stream);
        List<String> children = LocalStackSupport.kinesis().listShards(b -> b.streamName(stream)).shards().stream()
                .filter(shard -> parent.equals(shard.parentShardId()))
                .map(software.amazon.awssdk.services.kinesis.model.Shard::shardId)
                .toList();
        assertThat(children).hasSize(2);
        // node A starts both children from their oldest record and stores that before reading them
        await().atMost(Duration.ofSeconds(60))
                .until(() -> children.stream()
                        .allMatch(child ->
                                CheckpointStore.START_AT_OLDEST.equals(store.read("orders#" + stream + "#" + child))));
        a.close();
        for (int i = 0; i < 6; i++) {
            LocalStackSupport.put(stream, "key-" + i, order("tp-" + i));
        }

        // node B no longer sees the parent: it cannot tell that the children start at their oldest record
        List<String> iteratorTypes = java.util.Collections.synchronizedList(new ArrayList<>());
        AwsConnectionRegistry nodeB = secondNode("node-b-trimmed");
        KinesisProcessConsumer b = start(subscription, store, nodeB, withoutShard(nodeB, parent, iteratorTypes));

        await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() == 6);
        assertThat(b.handledCount()).isEqualTo(6);
        assertThat(iteratorTypes).containsExactly("TRIM_HORIZON", "TRIM_HORIZON");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void throttledReadsAreCountedPerShardLoggedLouderAsTheyRepeatAndTheRecordStillArrives() {
        String stream = LocalStackSupport.createStream("throttled", 1);
        LocalStackSupport.put(stream, "k", order("th-1"));
        var real = PLUGIN.getRegistry().connection("aws").kinesis();
        java.util.concurrent.atomic.AtomicInteger throttled = new java.util.concurrent.atomic.AtomicInteger();
        // Kinesis answers GetRecords over the shard's read limit with ProvisionedThroughputExceededException
        var throttling =
                (software.amazon.awssdk.services.kinesis.KinesisClient) java.lang.reflect.Proxy.newProxyInstance(
                        getClass().getClassLoader(),
                        new Class<?>[] {software.amazon.awssdk.services.kinesis.KinesisClient.class},
                        (proxy, method, args) -> {
                            if (method.getName().equals("getRecords") && throttled.incrementAndGet() <= 10) {
                                throw software.amazon.awssdk.services.kinesis.model
                                        .ProvisionedThroughputExceededException.builder()
                                        .statusCode(400)
                                        .message("Rate exceeded for shard secret-detail-of-the-answer")
                                        .build();
                            }
                            try {
                                return method.invoke(real, args);
                            } catch (java.lang.reflect.InvocationTargetException e) {
                                throw e.getCause();
                            }
                        });
        try (LogCapture log = new LogCapture()) {
            start(orders(stream).build(), null, PLUGIN.getRegistry(), throttling);

            await().atMost(Duration.ofSeconds(60)).until(() -> instances("th-1") == 1);
            List<String> lines = log.events().stream()
                    .filter(e -> e.getFormattedMessage().contains("was throttled"))
                    .map(e -> e.getLevel() + " " + e.getFormattedMessage())
                    .toList();
            assertThat(lines).anyMatch(l -> l.startsWith("WARN") && l.contains("throttled 5 times in a row"));
            assertThat(lines).anyMatch(l -> l.startsWith("ERROR") && l.contains("throttled 10 times in a row"));
            assertThat(lines).noneMatch(l -> l.startsWith("WARN") && l.contains("throttled 4 times"));
            assertThat(log.text()).doesNotContain("secret-detail-of-the-answer");
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aDamagedStartMarkerIsNeitherReplacedNorReadFromAGuessedPosition() {
        String stream = LocalStackSupport.createStream("damaged", 1);
        String shardId = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0)
                .shardId();
        String key = "orders#" + stream + "#" + shardId;
        MemoryCheckpointStore store = new MemoryCheckpointStore();
        store.tryAcquire(key, "earlier-node", Duration.ofSeconds(5));
        store.checkpoint(key, "earlier-node", "AT_TIMESTAMP:not-a-time", Duration.ofSeconds(5));
        store.release(key, "earlier-node");

        try (LogCapture log = new LogCapture()) {
            KinesisProcessConsumer consumer =
                    start(orders(stream).startPosition(StartPosition.LATEST).build(), store, PLUGIN.getRegistry());
            await().atMost(Duration.ofSeconds(30)).until(() -> log.text().contains("is not read"));
            LocalStackSupport.put(stream, "k", order("dm-1"));
            await().pollDelay(Duration.ofSeconds(3)).until(() -> true);

            assertThat(log.text()).contains("ERROR").contains("damaged");
            assertThat(store.read(key)).isEqualTo("AT_TIMESTAMP:not-a-time");
            assertThat(consumer.pollCount()).isZero();
            assertThat(consumer.handledCount()).isZero();
            assertThat(consumer.ownedShards()).isEmpty();
            assertThat(instances("dm-1")).isZero();
        }
    }

    @ParameterizedTest(name = "checkpoint \"{0}\" under {1}")
    @CsvSource({"abc, LATEST", "abc, EARLIEST", "'', LATEST", "'', EARLIEST"})
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anUnknownCheckpointIsNeitherReplacedNorReadFromAGuessedPosition(String stored, StartPosition position) {
        String stream = LocalStackSupport.createStream("unknowncp", 1);
        String shardId = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0)
                .shardId();
        String key = "orders#" + stream + "#" + shardId;
        MemoryCheckpointStore store = new MemoryCheckpointStore();
        store.tryAcquire(key, "earlier-node", Duration.ofSeconds(5));
        store.checkpoint(key, "earlier-node", stored, Duration.ofSeconds(5));
        store.release(key, "earlier-node");
        // EARLIEST would replay this record, LATEST would skip the gap: neither may happen
        LocalStackSupport.put(stream, "k", order("uc-before"));

        try (LogCapture log = new LogCapture()) {
            KinesisProcessConsumer consumer =
                    start(orders(stream).startPosition(position).build(), store, PLUGIN.getRegistry());
            await().atMost(Duration.ofSeconds(30)).until(() -> log.text().contains("is not read"));
            LocalStackSupport.put(stream, "k", order("uc-after"));
            await().pollDelay(Duration.ofSeconds(3)).until(() -> true);

            assertThat(log.text())
                    .contains("ERROR")
                    .contains("shard " + shardId + " is not read")
                    .contains("the value is not shown");
            if (!stored.isEmpty()) {
                assertThat(log.text()).doesNotContain(stored);
            }
            assertThat(store.read(key)).isEqualTo(stored);
            assertThat(consumer.pollCount()).isZero();
            assertThat(consumer.handledCount()).isZero();
            assertThat(consumer.ownedShards()).isEmpty();
            assertThat(instances("uc-before")).isZero();
            assertThat(instances("uc-after")).isZero();
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aStoreThatFailsToAcquireIsAskedWithAGrowingBackoffNotOncePerPollInterval() {
        String stream = LocalStackSupport.createStream("acquirefail", 1);
        LocalStackSupport.put(stream, "k", order("af-1"));
        FailingAcquireStore store = new FailingAcquireStore(new MemoryCheckpointStore());
        // poll-interval 200 ms, retry-backoff 500 ms, max 1 s: asked at about 0, 0.5, 1.5 and 2.5 s
        start(orders(stream).build(), store, PLUGIN.getRegistry());

        await().pollDelay(Duration.ofSeconds(3)).until(() -> true);
        int whileDown = store.acquires.get();
        // once per poll-interval it would be about 15 calls
        assertThat(whileDown).isBetween(2, 5);
        assertThat(instances("af-1")).isZero();

        // the store is back: the shard is acquired and read
        store.failing = false;
        await().atMost(Duration.ofSeconds(30)).until(() -> instances("af-1") == 1);
    }

    @Test
    @Deployment(resources = "bpmn/slow-start.bpmn")
    void aNodeWhoseLeaseRenewalFailsStopsHandingRecordsToTheEngineAndGivesTheShardUp() {
        String stream = LocalStackSupport.createStream("renewfail", 1);
        for (int i = 0; i < 6; i++) {
            LocalStackSupport.put(stream, "k", order("rf-" + i));
        }
        // six records of 1.5 s in one batch, a lease of 5 s; the store goes down after the first record
        DownStore store = new DownStore(new MemoryCheckpointStore());
        KinesisProcessConsumer consumer = start(
                orders(stream)
                        .startProcess("slow-start")
                        .leaseDuration(Duration.ofSeconds(5))
                        .build(),
                store,
                PLUGIN.getRegistry());
        try (LogCapture log = new LogCapture()) {
            await().atMost(Duration.ofSeconds(30)).until(() -> consumer.handledCount() >= 1);
            store.down = true;

            await().atMost(Duration.ofSeconds(30)).until(() -> log.text().contains("gives the shard up"));
            long handedOver = consumer.handledCount();
            // without a lease another node may read the same records: no record goes to the engine any more
            await().pollDelay(Duration.ofSeconds(4)).until(() -> true);
            assertThat(consumer.handledCount()).isEqualTo(handedOver).isLessThan(6);
            assertThat(consumer.ownedShards()).isEmpty();

            // the store is back: the shard is taken again and every record ends with exactly one instance
            store.down = false;
            await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() == 6);
            await().pollDelay(Duration.ofSeconds(3)).until(() -> true);
            for (int i = 0; i < 6; i++) {
                assertThat(instances("rf-" + i)).isEqualTo(1);
            }
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void blockedRecordOfALatestSubscriptionIsRetriedAndNotLost() {
        String stream = LocalStackSupport.createStream("latestblock", 1);
        KinesisProcessConsumer consumer = start(orders(stream)
                .startProcess("late-process")
                .startPosition(StartPosition.LATEST)
                .build());
        await().atMost(Duration.ofSeconds(30)).until(() -> consumer.pollCount() >= 1);
        try (LogCapture log = new LogCapture()) {
            // the process of the route does not exist yet: the engine refuses the record, which blocks the shard
            LocalStackSupport.put(stream, "k", order("lb-1"));
            LocalStackSupport.put(stream, "k", order("lb-2"));
            await().atMost(Duration.ofSeconds(30)).until(() -> log.text().contains("on-failure BLOCK"));
            assertThat(consumer.handledCount()).isZero();

            String deploymentId = engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "late-process.bpmn",
                            org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("late-process")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .userTask()
                                    .endEvent()
                                    .done())
                    .deploy()
                    .getId();
            try {
                await().atMost(Duration.ofSeconds(30)).until(() -> instances("lb-1") == 1 && instances("lb-2") == 1);
                assertThat(consumer.handledCount()).isEqualTo(2);
            } finally {
                engine.getRepositoryService().deleteDeployment(deploymentId, true);
            }
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aLatestSubscriptionRestartedMidSplitReadsTheExistingChildrenFromTheirStart() {
        String stream = LocalStackSupport.createStream("midsplit", 1);
        KinesisProcessConsumer first =
                start(orders(stream).startPosition(StartPosition.LATEST).build());
        await().atMost(Duration.ofSeconds(30)).until(() -> first.pollCount() >= 1);
        LocalStackSupport.put(stream, "k", order("ms-1"));
        await().atMost(Duration.ofSeconds(30)).until(() -> instances("ms-1") == 1);
        first.close();

        var shard = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0);
        java.math.BigInteger from =
                new java.math.BigInteger(shard.hashKeyRange().startingHashKey());
        java.math.BigInteger to = new java.math.BigInteger(shard.hashKeyRange().endingHashKey());
        String middle = from.add(to).shiftRight(1).toString();
        LocalStackSupport.kinesis()
                .splitShard(
                        b -> b.streamName(stream).shardToSplit(shard.shardId()).newStartingHashKey(middle));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> LocalStackSupport.kinesis()
                        .describeStreamSummary(b -> b.streamName(stream))
                        .streamDescriptionSummary()
                        .streamStatusAsString()
                        .equals("ACTIVE"));
        // written to the children while no consumer runs
        for (int i = 0; i < 6; i++) {
            LocalStackSupport.put(stream, "key-" + i, order("ms-c" + i));
        }

        // the restarted subscription (LATEST, a checkpoint on the parent, the children already there)
        start(orders(stream).startPosition(StartPosition.LATEST).build());

        await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() == 7);
        // a child read twice would add an instance after the count first reached 7
        await().pollDelay(Duration.ofSeconds(3)).until(() -> true);
        assertThat(allInstances()).isEqualTo(7);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aFailedEndMarkerWriteDoesNotHandTheLastBatchToTheEngineAgain() {
        String stream = LocalStackSupport.createStream("endwrite", 1);
        LocalStackSupport.put(stream, "k", order("ew-1"));
        LocalStackSupport.put(stream, "k", order("ew-2"));
        var shard = LocalStackSupport.kinesis()
                .listShards(b -> b.streamName(stream))
                .shards()
                .get(0);
        java.math.BigInteger from =
                new java.math.BigInteger(shard.hashKeyRange().startingHashKey());
        java.math.BigInteger to = new java.math.BigInteger(shard.hashKeyRange().endingHashKey());
        LocalStackSupport.kinesis()
                .splitShard(b -> b.streamName(stream)
                        .shardToSplit(shard.shardId())
                        .newStartingHashKey(from.add(to).shiftRight(1).toString()));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> LocalStackSupport.kinesis()
                        .describeStreamSummary(b -> b.streamName(stream))
                        .streamDescriptionSummary()
                        .streamStatusAsString()
                        .equals("ACTIVE"));
        MemoryCheckpointStore memory = new MemoryCheckpointStore();
        FlakyStore store = new FlakyStore(memory, 3);

        // no de-duplication: a second delivery of a record would be a second instance
        KinesisProcessConsumer consumer =
                start(orders(stream).deduplicate(false).build(), store, PLUGIN.getRegistry());

        await().atMost(Duration.ofSeconds(60)).until(() -> store.endWrites.get() > 3);
        assertThat(CheckpointStore.SHARD_END).isEqualTo(memory.read("orders#" + stream + "#" + shard.shardId()));
        assertThat(allInstances()).isEqualTo(2);
        assertThat(consumer.handledCount()).isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anExpiredIteratorIsLoggedAndBuiltAgainFromTheCheckpointWithoutLosingOrRepeatingARecord() {
        String stream = LocalStackSupport.createStream("expired", 1);
        LocalStackSupport.put(stream, "k", order("ex-1"));
        KinesisProcessConsumer consumer =
                start(orders(stream).deduplicate(false).build());
        await().atMost(Duration.ofSeconds(30)).until(() -> instances("ex-1") == 1);

        try (LogCapture log = new LogCapture()) {
            // a shard iterator is only valid for 5 minutes: the next read is answered as AWS answers then
            var real = PLUGIN.getRegistry().connection("aws").kinesis();
            java.util.concurrent.atomic.AtomicBoolean expired = new java.util.concurrent.atomic.AtomicBoolean();
            consumer.kinesisOverride =
                    (software.amazon.awssdk.services.kinesis.KinesisClient) java.lang.reflect.Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[] {software.amazon.awssdk.services.kinesis.KinesisClient.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("getRecords") && expired.compareAndSet(false, true)) {
                                    throw software.amazon.awssdk.services.kinesis.model.ExpiredIteratorException
                                            .builder()
                                            .message("Iterator expired-by-test")
                                            .build();
                                }
                                try {
                                    return method.invoke(real, args);
                                } catch (java.lang.reflect.InvocationTargetException e) {
                                    throw e.getCause();
                                }
                            });
            LocalStackSupport.put(stream, "k", order("ex-2"));

            await().atMost(Duration.ofSeconds(30)).until(() -> instances("ex-2") == 1);
            assertThat(log.text()).contains("the shard iterator of shard").contains("expired");
            assertThat(log.text()).doesNotContain("Iterator expired-by-test");
            assertThat(instances("ex-1")).isEqualTo(1);
            assertThat(instances("ex-2")).isEqualTo(1);
            assertThat(consumer.handledCount()).isEqualTo(2);
        }
    }

    /** Fails the first writes of the end marker, as a DynamoDB that cannot be reached would. */
    private static final class FlakyStore implements CheckpointStore {
        private final CheckpointStore delegate;
        private final int failures;
        final java.util.concurrent.atomic.AtomicInteger endWrites = new java.util.concurrent.atomic.AtomicInteger();

        FlakyStore(CheckpointStore delegate, int failures) {
            this.delegate = delegate;
            this.failures = failures;
        }

        @Override
        public void prepare() {
            delegate.prepare();
        }

        @Override
        public Acquisition tryAcquire(String key, String owner, Duration leaseDuration) {
            return delegate.tryAcquire(key, owner, leaseDuration);
        }

        @Override
        public boolean renew(String key, String owner, Duration leaseDuration) {
            return delegate.renew(key, owner, leaseDuration);
        }

        @Override
        public boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration) {
            if (SHARD_END.equals(sequenceNumber) && endWrites.incrementAndGet() <= failures) {
                throw new IllegalStateException("the checkpoint store is down");
            }
            return delegate.checkpoint(key, owner, sequenceNumber, leaseDuration);
        }

        @Override
        public void release(String key, String owner) {
            delegate.release(key, owner);
        }

        @Override
        public String read(String key) {
            return delegate.read(key);
        }
    }

    /** A checkpoint store that cannot be reached while {@code down} is set (every call fails). */
    private static final class DownStore implements CheckpointStore {
        private final CheckpointStore delegate;
        volatile boolean down;

        DownStore(CheckpointStore delegate) {
            this.delegate = delegate;
        }

        private void check() {
            if (down) {
                throw new io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException(
                        "the checkpoint store is down (test)");
            }
        }

        @Override
        public void prepare() {
            delegate.prepare();
        }

        @Override
        public Acquisition tryAcquire(String key, String owner, Duration leaseDuration) {
            check();
            return delegate.tryAcquire(key, owner, leaseDuration);
        }

        @Override
        public boolean renew(String key, String owner, Duration leaseDuration) {
            check();
            return delegate.renew(key, owner, leaseDuration);
        }

        @Override
        public boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration) {
            check();
            return delegate.checkpoint(key, owner, sequenceNumber, leaseDuration);
        }

        @Override
        public void release(String key, String owner) {
            check();
            delegate.release(key, owner);
        }

        @Override
        public String read(String key) {
            check();
            return delegate.read(key);
        }
    }

    /** A store whose tryAcquire throws while {@code failing}; counts the calls. */
    private static final class FailingAcquireStore implements CheckpointStore {
        private final CheckpointStore delegate;
        final java.util.concurrent.atomic.AtomicInteger acquires = new java.util.concurrent.atomic.AtomicInteger();
        volatile boolean failing = true;

        FailingAcquireStore(CheckpointStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public void prepare() {
            delegate.prepare();
        }

        @Override
        public Acquisition tryAcquire(String key, String owner, Duration leaseDuration) {
            acquires.incrementAndGet();
            if (failing) {
                throw new io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException(
                        "the checkpoint store cannot acquire (test)");
            }
            return delegate.tryAcquire(key, owner, leaseDuration);
        }

        @Override
        public boolean renew(String key, String owner, Duration leaseDuration) {
            return delegate.renew(key, owner, leaseDuration);
        }

        @Override
        public boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration) {
            return delegate.checkpoint(key, owner, sequenceNumber, leaseDuration);
        }

        @Override
        public void release(String key, String owner) {
            delegate.release(key, owner);
        }

        @Override
        public String read(String key) {
            return delegate.read(key);
        }
    }

    /** Counts the renewals of the lease. */
    private static final class CountingStore implements CheckpointStore {
        private final CheckpointStore delegate;
        final java.util.concurrent.atomic.AtomicInteger renews = new java.util.concurrent.atomic.AtomicInteger();

        CountingStore(CheckpointStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public void prepare() {
            delegate.prepare();
        }

        @Override
        public Acquisition tryAcquire(String key, String owner, Duration leaseDuration) {
            return delegate.tryAcquire(key, owner, leaseDuration);
        }

        @Override
        public boolean renew(String key, String owner, Duration leaseDuration) {
            renews.incrementAndGet();
            return delegate.renew(key, owner, leaseDuration);
        }

        @Override
        public boolean checkpoint(String key, String owner, String sequenceNumber, Duration leaseDuration) {
            return delegate.checkpoint(key, owner, sequenceNumber, leaseDuration);
        }

        @Override
        public void release(String key, String owner) {
            delegate.release(key, owner);
        }

        @Override
        public String read(String key) {
            return delegate.read(key);
        }
    }

    @Test
    @Deployment(resources = "bpmn/slow-start.bpmn")
    void theLeaseIsRenewedInsideALongBatchSoNoOtherNodeTakesTheShardOver() {
        String stream = LocalStackSupport.createStream("longbatch", 1);
        for (int i = 0; i < 6; i++) {
            LocalStackSupport.put(stream, "k", order("lb-" + i));
        }
        // six records of 1.5 s are 9 s of one batch, the lease is 5 s
        CountingStore shared = new CountingStore(new MemoryCheckpointStore());
        InboundSubscription subscription = orders(stream)
                .startProcess("slow-start")
                .deduplicate(false)
                .leaseDuration(Duration.ofSeconds(5))
                .build();
        KinesisProcessConsumer a = start(subscription, shared, PLUGIN.getRegistry());
        KinesisProcessConsumer b = start(subscription, shared, secondNode("node-b"));

        await().atMost(Duration.ofSeconds(60)).until(() -> allInstances() >= 6);
        await().pollDelay(Duration.ofSeconds(3)).until(() -> true);
        assertThat(allInstances())
                .as("a record taken over by the other node would be a second instance")
                .isEqualTo(6);
        assertThat(a.handledCount()).isEqualTo(6);
        assertThat(b.handledCount()).isZero();
        assertThat(shared.renews.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void anEscapedFailureOfARoundDoesNotEndTheConsumerThread() {
        String stream = LocalStackSupport.createStream("guard", 1);
        KinesisProcessConsumer consumer = KinesisProcessConsumer.create(
                orders(stream).build(),
                PLUGIN.getRegistry().connection("aws"),
                engine.getRuntimeService(),
                engine.getHistoryService(),
                2000,
                (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration(),
                Duration.ofSeconds(10));
        consumers.add(consumer);
        java.util.concurrent.atomic.AtomicInteger thrown = new java.util.concurrent.atomic.AtomicInteger();
        consumer.beforeRound = () -> {
            if (thrown.incrementAndGet() <= 2) {
                throw new IllegalStateException("secret-detail-from-a-bug");
            }
        };
        try (LogCapture log = new LogCapture()) {
            consumer.start();
            LocalStackSupport.put(stream, "k", order("g-1"));

            await().atMost(Duration.ofSeconds(30)).until(() -> instances("g-1") == 1);
            assertThat(log.text())
                    .contains("a round of the consumer failed")
                    .doesNotContain("secret-detail-from-a-bug");
        }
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
