/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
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
    private static HttpServer server;
    static AwsKinesisPlugin plugin;

    @FunctionalInterface
    interface Handler {
        void handle(com.sun.net.httpserver.HttpExchange exchange) throws IOException;
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                plugin = new AwsKinesisPlugin();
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
                        java.util.List.of(new org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin(), plugin));
                configuration.setBeans(new java.util.HashMap<>());
            })
            .build();

    static {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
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

    /** Kinesis speaks CBOR (application/x-amz-cbor-1.1): this answers with a CBOR body and an optional error type. */
    private static void reply(
            com.sun.net.httpserver.HttpExchange exchange, int status, String errorType, Map<String, Object> body)
            throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        cbor(out, body);
        byte[] bytes = out.toByteArray();
        exchange.getResponseHeaders().add("Content-Type", "application/x-amz-cbor-1.1");
        if (errorType != null) {
            exchange.getResponseHeaders().add("x-amzn-ErrorType", errorType);
        }
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void cbor(java.io.ByteArrayOutputStream out, Object value) {
        if (value instanceof Map<?, ?> map) {
            head(out, 5, map.size());
            map.forEach((k, v) -> {
                cbor(out, k);
                cbor(out, v);
            });
        } else if (value instanceof java.util.List<?> list) {
            head(out, 4, list.size());
            list.forEach(v -> cbor(out, v));
        } else if (value instanceof String text) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            head(out, 3, bytes.length);
            out.writeBytes(bytes);
        } else if (value instanceof Integer number) {
            head(out, 0, number);
        } else {
            throw new IllegalArgumentException("not encodable in this stub: " + value);
        }
    }

    private static void head(java.io.ByteArrayOutputStream out, int type, int length) {
        if (length < 24) {
            out.write((type << 5) | length);
        } else {
            out.write((type << 5) | 25);
            out.write(length >> 8);
            out.write(length & 0xff);
        }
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
                        java.util.List.of(Map.of(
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
                                        .putValue("records", java.util.List.of("a"))))
                .satisfies(e -> assertThat(chain(e))
                        .contains("ProvisionedThroughputExceededException")
                        .doesNotContain("secret-detail-77"));
    }
}
