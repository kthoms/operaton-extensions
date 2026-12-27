/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Answers a real Kinesis cannot be told to give: a 2xx the client cannot read (ERR-9), an error whose message carries the
 * payload, an answer that never comes (timeouts). A local stub of the Kinesis JSON protocol; LocalStack covers the
 * ordinary behaviour in {@link OutboundTest}.
 */
class StubEndpointTest {

    private static final AtomicReference<Handler> HANDLER = new AtomicReference<>();
    /** The bodies of the requests the stub got, in order (CBOR bytes read as Latin-1, so text can be searched). */
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();

    private static HttpServer server;
    static AwsKinesisConnectorPlugin plugin;

    @FunctionalInterface
    interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                plugin = new AwsKinesisConnectorPlugin();
                AwsConnectionConfig config = new AwsConnectionConfig();
                config.setEndpoint("http://127.0.0.1:" + server.getAddress().getPort());
                config.setRegion("eu-west-1");
                config.setAccessKey("test");
                config.setSecretKey("test");
                config.setApiCallAttemptTimeout(Duration.ofSeconds(1));
                config.setApiCallTimeout(Duration.ofSeconds(2));
                config.setCheckpointStore(AwsConnectionConfig.CheckpointStoreType.MEMORY);
                plugin.setConnections(Map.of("aws", config));
                plugin.setAutoStartConsumers(false);
                configuration.setProcessEnginePlugins(
                        List.of(new org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin(), plugin));
                configuration.setBeans(new java.util.HashMap<>());
            })
            .build();

    static {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                REQUESTS.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
                HANDLER.get().handle(exchange);
                exchange.close();
            });
            server.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stop() {
        plugin.close();
        server.stop(0);
    }

    private static void reply(HttpExchange exchange, int status, String errorType, Map<String, Object> body)
            throws IOException {
        Cbor.reply(exchange, status, errorType, body);
    }

    private static Object historic(ProcessInstance instance, String variable) {
        var found = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return found == null ? null : found.getValue();
    }

    private static String chain(Throwable throwable) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            all.append(t.getClass().getName())
                    .append(": ")
                    .append(t.getMessage())
                    .append('\n');
        }
        return all.toString();
    }

    private ProcessInstance putNow(String payload) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-record-delegate",
                        Variables.putValue("stream", "orders")
                                .putValue("payload", payload)
                                .putValue("partition", "k")
                                .putValue("mode", "IMMEDIATE"));
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void anAcceptedRecordWhoseAnswerCannotBeReadIsNotAFailure() {
        // 200 without ShardId and SequenceNumber: the record is stored, a failure now would store it again
        HANDLER.set(exchange -> reply(exchange, 200, null, Map.of()));
        try (LogCapture log = new LogCapture()) {
            ProcessInstance instance = putNow("stored-payload");

            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceId(instance.getId())
                            .count())
                    .isZero();
            assertThat(historic(instance, "kinesisShardId")).isNull();
            assertThat(historic(instance, "kinesisSequenceNumber")).isNull();
            assertThat(log.text()).contains("WARN").contains("orders").doesNotContain("stored-payload");
        }
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void aServiceErrorFailsTheStepAndItsMessageIsNotCarried() {
        String leaked = "leaked-secret-payload-99";
        HANDLER.set(exchange ->
                reply(exchange, 400, "InvalidArgumentException", Map.of("message", "bad record " + leaked)));

        assertThatThrownBy(() -> putNow("x"))
                .satisfies(e -> assertThat(chain(e))
                        .contains("InvalidArgumentException")
                        .doesNotContain(leaked));
    }

    @Test
    @Deployment(resources = "bpmn/put-record-delegate.bpmn")
    void anAnswerThatNeverComesEndsAtTheApiCallTimeout() {
        HANDLER.set(exchange -> {
            try {
                // the stub withholds its answer (this sleep is the remote side, not a wait of the test): the SDK must
                // give up at the api-call timeout of 2 s, long before the 20 s pass
                Thread.sleep(Duration.ofSeconds(20).toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        long start = System.nanoTime();

        assertThatThrownBy(() -> putNow("x"))
                .satisfies(e -> assertThat(chain(e)).containsIgnoringCase("timeout"));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    }

    @Test
    @Deployment(resources = "bpmn/put-records-delegate.bpmn")
    void aRejectedBatchRecordIsRetriedAndThenFailsLoudly() {
        // PutRecords reporting every record as failed: the sender retries the rejected ones, then gives up
        HANDLER.set(exchange -> reply(
                exchange,
                200,
                null,
                Map.of(
                        "FailedRecordCount",
                        1,
                        "Records",
                        List.of(Map.of(
                                "ErrorCode",
                                "ProvisionedThroughputExceededException",
                                "ErrorMessage",
                                "secret-detail-77")))));
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-records-delegate",
                                Variables.putValue("stream", "orders")
                                        .putValue("partition", "k")
                                        .putValue("mode", "IMMEDIATE")
                                        .putValue("records", List.of("a"))))
                .satisfies(e -> assertThat(chain(e))
                        .contains("ProvisionedThroughputExceededException")
                        .doesNotContain("secret-detail-77"));
    }

    private static Map<String, Object> stored(int n) {
        return Map.of("SequenceNumber", "49" + n, "ShardId", "shardId-000000000000");
    }

    private static Map<String, Object> rejected() {
        return Map.of("ErrorCode", "ProvisionedThroughputExceededException", "ErrorMessage", "secret-detail-77");
    }

    @Test
    @Deployment(resources = "bpmn/put-records-delegate.bpmn")
    void aPartlyRejectedBatchSendsOnlyTheRejectedRecordAgainAndSucceeds() {
        REQUESTS.clear();
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        HANDLER.set(exchange -> {
            if (calls.incrementAndGet() == 1) {
                reply(
                        exchange,
                        200,
                        null,
                        Map.of("FailedRecordCount", 1, "Records", List.of(stored(1), rejected(), stored(3))));
            } else {
                reply(exchange, 200, null, Map.of("FailedRecordCount", 0, "Records", List.of(stored(2))));
            }
        });

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "put-records-delegate",
                        Variables.putValue("stream", "orders")
                                .putValue("partition", "k")
                                .putValue("mode", "IMMEDIATE")
                                .putValue("records", List.of("rec-A", "rec-B", "rec-C")));

        assertThat(calls.get()).isEqualTo(2);
        assertThat(REQUESTS).hasSize(2);
        assertThat(REQUESTS.get(0)).contains("rec-A").contains("rec-B").contains("rec-C");
        assertThat(REQUESTS.get(1)).contains("rec-B").doesNotContain("rec-A").doesNotContain("rec-C");
        assertThat(((Number) historic(instance, "kinesisRecordCount")).intValue())
                .isEqualTo(3);
    }

    @Test
    @Deployment(resources = "bpmn/put-records-delegate.bpmn")
    void aBatchThatStaysPartlyRejectedFailsAndNamesTheRejectedRecordIndexesWithoutTheData() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        HANDLER.set(exchange -> {
            // record 0 is stored by the first call; records 1 and 2 are rejected every time
            if (calls.incrementAndGet() == 1) {
                reply(
                        exchange,
                        200,
                        null,
                        Map.of("FailedRecordCount", 2, "Records", List.of(stored(1), rejected(), rejected())));
            } else {
                reply(exchange, 200, null, Map.of("FailedRecordCount", 2, "Records", List.of(rejected(), rejected())));
            }
        });

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "put-records-delegate",
                                Variables.putValue("stream", "orders")
                                        .putValue("partition", "k")
                                        .putValue("mode", "IMMEDIATE")
                                        .putValue("records", List.of("rec-A", "rec-B", "rec-C"))))
                .satisfies(e -> assertThat(chain(e))
                        .contains("rejected record indexes [1, 2]")
                        .doesNotContain("rec-")
                        .doesNotContain("secret-detail-77"));
        assertThat(calls.get()).isEqualTo(3);
    }

    /**
     * A PutRecords call against its own stub with a short max-call-duration: the stub answers on a thread pool, so a
     * withheld answer does not hold up the stub of the other tests.
     */
    private static void withBoundedConnection(Handler handler, java.util.function.Consumer<Sender> test)
            throws IOException {
        withBoundedConnection(MAX_CALL_DURATION, handler, test);
    }

    private static void withBoundedConnection(
            Duration maxCallDuration, Handler handler, java.util.function.Consumer<Sender> test) throws IOException {
        HttpServer bounded = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        java.util.concurrent.ExecutorService threads = java.util.concurrent.Executors.newCachedThreadPool();
        bounded.setExecutor(threads);
        bounded.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            handler.handle(exchange);
            exchange.close();
        });
        bounded.start();
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint("http://127.0.0.1:" + bounded.getAddress().getPort());
        config.setRegion("eu-west-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        config.setApiCallAttemptTimeout(Duration.ofSeconds(3));
        config.setApiCallTimeout(Duration.ofSeconds(3));
        config.setMaxCallDuration(maxCallDuration);
        config.setPutRecordsMaxAttempts(AwsConnectionConfig.MAX_PUT_ATTEMPTS_LIMIT);
        config.setCheckpointStore(AwsConnectionConfig.CheckpointStoreType.MEMORY);
        try (AwsConnectionRegistry registry = new AwsConnectionRegistry(
                Map.of("bounded", config),
                null,
                io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryFailureMode.THROW.handler())) {
            test.accept(() -> registry.sender()
                    .sendNow(
                            registry.connection("bounded"),
                            new io.github.kthoms.operaton.connector.awskinesis.outbound.OutboundMessage(
                                    io.github.kthoms.operaton.connector.awskinesis.outbound.OutboundMessage.Operation
                                            .PUT_RECORDS,
                                    "orders",
                                    List.of(record("rec-A"), record("rec-B")),
                                    io.github.kthoms.operaton.connector.awskinesis.outbound.OutboundMessage.Limits.of(
                                            config))));
        } finally {
            bounded.stop(0);
            threads.shutdownNow();
        }
    }

    private static final Duration MAX_CALL_DURATION = Duration.ofSeconds(4);
    /** Scheduling slack of the assertions on elapsed time; far below what a missing deadline would add. */
    private static final Duration SLACK = Duration.ofMillis(800);

    @FunctionalInterface
    private interface Sender {
        void send();
    }

    private static io.github.kthoms.operaton.connector.awskinesis.outbound.OutboundRecord record(String data) {
        return new io.github.kthoms.operaton.connector.awskinesis.outbound.OutboundRecord(
                "k", data.getBytes(StandardCharsets.UTF_8), null);
    }

    /** The remote side withholds its answer (not a wait of the test). */
    private static void delay(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aBatchThatIsRejectedAgainAndAgainWithSlowAnswersEndsWithinMaxCallDuration() throws IOException {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        // every entry rejected, each answer after 0.7 s: ten attempts and their waits would take about 17.7 s
        withBoundedConnection(
                exchange -> {
                    calls.incrementAndGet();
                    delay(Duration.ofMillis(700));
                    reply(
                            exchange,
                            200,
                            null,
                            Map.of("FailedRecordCount", 2, "Records", List.of(rejected(), rejected())));
                },
                sender -> {
                    long start = System.nanoTime();

                    assertThatThrownBy(sender::send)
                            .isInstanceOf(
                                    io.github.kthoms.operaton.connector.awskinesis.outbound.AwsDeliveryException.class)
                            .hasMessageContaining("max-call-duration (PT4S)")
                            .hasMessageContaining("rejected record indexes [0, 1]")
                            .hasMessageNotContaining("rec-")
                            .hasMessageNotContaining("secret-detail-77");

                    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(MAX_CALL_DURATION.plus(SLACK));
                    assertThat(calls.get()).isBetween(2, AwsConnectionConfig.MAX_PUT_ATTEMPTS_LIMIT - 1);
                });
    }

    @Test
    void theLastAttemptGetsOnlyTheTimeLeftOfMaxCallDuration() throws IOException {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        // the first answer comes after 2.5 s and rejects both records; the second never comes. With the full
        // api-call-timeout of 3 s the call would end after about 5.6 s; cut to the time left it ends at about 4 s
        withBoundedConnection(
                exchange -> {
                    if (calls.incrementAndGet() == 1) {
                        delay(Duration.ofMillis(2500));
                        reply(
                                exchange,
                                200,
                                null,
                                Map.of("FailedRecordCount", 2, "Records", List.of(rejected(), rejected())));
                    } else {
                        delay(Duration.ofSeconds(20));
                    }
                },
                sender -> {
                    long start = System.nanoTime();

                    assertThatThrownBy(sender::send)
                            .isInstanceOf(
                                    io.github.kthoms.operaton.connector.awskinesis.outbound.AwsDeliveryException.class)
                            .hasMessageContaining("max-call-duration (PT4S)")
                            .hasMessageContaining("ran out during the attempt")
                            .hasMessageContaining("error codes {")
                            .hasMessageContaining("rejected record indexes [0, 1]")
                            .hasMessageNotContaining("rec-");

                    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(MAX_CALL_DURATION.plus(SLACK));
                });
    }

    @Test
    void aFirstAttemptCutToMaxCallDurationThatTimesOutSaysNothingWasRejected() throws IOException {
        // max-call-duration equals api-call-timeout (3 s, the least validation allows), so the time left at the first
        // attempt is a few microseconds short of api-call-timeout and the attempt is cut; the answer would come after
        // 20 s
        withBoundedConnection(Duration.ofSeconds(3), exchange -> delay(Duration.ofSeconds(20)), sender -> {
            long start = System.nanoTime();

            assertThatThrownBy(sender::send)
                    .isInstanceOf(io.github.kthoms.operaton.connector.awskinesis.outbound.AwsDeliveryException.class)
                    .hasMessageContaining("failed at attempt 1")
                    .hasMessageContaining("max-call-duration (PT3S) ran out during the attempt")
                    .hasMessageContaining("none of the 2 record(s) is confirmed")
                    .hasMessageContaining("duplicates")
                    .hasMessageNotContaining("still rejected")
                    .hasMessageNotContaining("rec-");

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isLessThan(Duration.ofSeconds(3).plus(SLACK));
        });
    }
}
