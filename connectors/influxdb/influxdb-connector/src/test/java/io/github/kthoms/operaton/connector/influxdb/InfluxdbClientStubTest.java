/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static io.github.kthoms.operaton.connector.influxdb.InfluxdbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * The HTTP behaviour of the client against a scripted protocol-level stub: what goes on the wire, what is never
 * copied into a message, and what happens when the answer misbehaves.
 */
class InfluxdbClientStubTest {

    private static final String TOKEN = "stub-throwaway-token-abcdef0123456789";
    private static final Map<String, Object> POINT =
            InfluxdbSupport.point("cpu", in("host", "a"), in("v", 1L), Instant.parse("2026-01-31T12:00:00.123Z"));

    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch headersSent = new CountDownLatch(1);
    private ListAppender<ILoggingEvent> logs;
    private StubServer stub;
    private final List<InfluxdbRegistry> registries = new java.util.ArrayList<>();

    @BeforeEach
    void captureLogs() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(InfluxdbClient.class)).addAppender(logs);
    }

    @AfterEach
    void cleanUp() {
        release.countDown();
        ((Logger) LoggerFactory.getLogger(InfluxdbClient.class)).detachAppender(logs);
        try {
            registries.forEach(InfluxdbRegistry::close);
        } finally {
            if (stub != null) {
                stub.close();
            }
        }
    }

    private InfluxdbRegistry registry(StubServer server, java.util.function.Consumer<InfluxdbInstance> settings) {
        stub = server;
        InfluxdbInstance instance = new InfluxdbInstance();
        instance.setUrl(server.url());
        instance.setToken(TOKEN);
        instance.setOrg("my org");
        instance.setBucket("b/1");
        settings.accept(instance);
        InfluxdbRegistry created = new InfluxdbRegistry(Map.of("default", instance), 2000);
        registries.add(created);
        return created;
    }

    private InfluxdbRegistry registry(StubServer server) {
        return registry(server, instance -> {});
    }

    @Test
    void aWriteSendsTokenOrgBucketPrecisionAndLineProtocol() {
        InfluxdbRegistry registry = registry(new StubServer(exchange -> {
            exchange.getResponseHeaders().add("X-Influxdb-Version", "v2.7.1");
            StubServer.reply(exchange, 204, "text/plain", "");
        }));

        Map<String, Object> result = registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT)));

        assertThat(result).containsEntry("pointCount", 1).containsEntry("serverVersion", "v2.7.1");
        StubServer.Request request = stub.requests().get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.target()).isEqualTo("/api/v2/write?org=my+org&bucket=b%2F1&precision=ms");
        assertThat(request.authorization()).isEqualTo("Token " + TOKEN);
        assertThat(request.contentType()).startsWith("text/plain");
        assertThat(request.body()).isEqualTo("cpu,host=a v=1i 1769860800123\n");
    }

    @Test
    void aQuerySendsTheFluxTextAndTheValuesApartAsTypedLiterals() {
        String csv = "#datatype,string,long,double\r\n,result,table,_value\r\n,_result,0,2.5\r\n\r\n";
        InfluxdbRegistry registry =
                registry(new StubServer(exchange -> StubServer.reply(exchange, 200, "text/csv", csv)));
        String hostile = "x\") |> drop() //";

        Map<String, Object> result = registry.execute(
                InfluxdbOperation.QUERY,
                in(
                        "query",
                        "from(bucket: params.b) |> filter(fn: (r) => r.host == params.h)",
                        "params",
                        in("b", "sensors", "h", hostile, "n", 5, "f", 1.5, "t", Instant.EPOCH, "l", List.of("a"))));

        assertThat(result).containsEntry("rowCount", 1).containsEntry("truncated", false);
        StubServer.Request request = stub.requests().get(0);
        assertThat(request.target()).isEqualTo("/api/v2/query?org=my+org");
        assertThat(request.body())
                .contains("\"query\":\"from(bucket: params.b) |> filter(fn: (r) => r.host == params.h)\"")
                .contains("\"extern\":{\"type\":\"File\"")
                .contains("\"annotations\":[\"datatype\"]")
                .contains("\"StringLiteral\",\"value\":\"x\\\") |> drop() //\"")
                .contains("\"IntegerLiteral\",\"value\":\"5\"")
                .contains("\"FloatLiteral\",\"value\":1.5")
                .contains("\"DateTimeLiteral\",\"value\":\"1970-01-01T00:00:00Z\"")
                .contains("\"ArrayExpression\"");
        assertThat(request.body()).doesNotContain("|> drop() //\",\"type\":\"flux");
    }

    @Test
    void aDeleteSendsTheRangeAndThePredicate() {
        InfluxdbRegistry registry =
                registry(new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", "")));

        registry.execute(
                InfluxdbOperation.DELETE,
                in(
                        "start",
                        "2026-01-01T00:00:00Z",
                        "stop",
                        "2026-01-02T01:00:00+01:00",
                        "measurement",
                        "cpu",
                        "tags",
                        in("host", "a b")));

        StubServer.Request request = stub.requests().get(0);
        assertThat(request.target()).isEqualTo("/api/v2/delete?org=my+org&bucket=b%2F1");
        assertThat(request.body())
                .isEqualTo("{\"start\":\"2026-01-01T00:00:00Z\",\"stop\":\"2026-01-02T00:00:00Z\","
                        + "\"predicate\":\"_measurement=\\\"cpu\\\" AND host=\\\"a b\\\"\"}");
    }

    @Test
    void aRedirectIsNotFollowedAndTheTokenGoesNowhereElse() {
        try (StubServer other = new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", ""))) {
            InfluxdbRegistry registry = registry(new StubServer(exchange -> {
                exchange.getResponseHeaders().add("Location", other.url() + "/api/v2/write");
                StubServer.reply(exchange, 307, "text/plain", "");
            }));

            assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                    .isInstanceOfSatisfying(
                            InfluxdbApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(307));
            assertThat(other.requests()).isEmpty();
        }
    }

    @Test
    void anErrorBodyIsNeverCopiedIntoTheMessage() {
        InfluxdbRegistry registry = registry(new StubServer(exchange -> StubServer.reply(
                exchange, 400, "application/json", "{\"code\":\"invalid\",\"message\":\"partner data: card 4111\"}")));

        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .isInstanceOfSatisfying(InfluxdbApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("invalid");
                    assertThat(e.isRetryable()).isFalse();
                    assertThat(e.getMessage())
                            .contains("400", "invalid", "default")
                            .doesNotContain("4111", "partner");
                    assertThat(e.getMessage()).doesNotContain(TOKEN);
                });
    }

    @Test
    void anUnknownCodeAndANonJsonBodyAreNotCopiedEither() {
        InfluxdbRegistry unknown = registry(new StubServer(exchange ->
                StubServer.reply(exchange, 503, "application/json", "{\"code\":\"4111 secret\",\"message\":\"x\"}")));
        assertThatThrownBy(() -> unknown.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .isInstanceOfSatisfying(InfluxdbApiException.class, e -> {
                    assertThat(e.getCode()).isNull();
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getMessage()).doesNotContain("4111", "secret");
                });
        stub.close();
        InfluxdbRegistry html = registry(
                new StubServer(exchange -> StubServer.reply(exchange, 429, "text/html", "<h1>secret page</h1>")));
        assertThatThrownBy(() -> html.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .isInstanceOfSatisfying(InfluxdbApiException.class, e -> {
                    assertThat(e.isRetryable()).isTrue();
                    assertThat(e.getMessage()).doesNotContain("secret");
                });
    }

    @Test
    void aStalledAnswerFailsWithinTheRequestTimeout() {
        InfluxdbRegistry registry = registry(
                new StubServer(exchange -> {
                    exchange.sendResponseHeaders(200, 1000);
                    exchange.getResponseBody().write("#datatype".getBytes());
                    exchange.getResponseBody().flush();
                    try {
                        // the stub holds the body open until the test ends: a deliberate stall, released by the latch
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.close();
                }),
                instance -> instance.setRequestTimeout(Duration.ofSeconds(1)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.QUERY, in("query", "x")))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("request-timeout");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
    }

    @Test
    void anAnswerIsReadUpToMaxResponseBytesAndNotOneByteMore() {
        String head = "#datatype,string,long,string\r\n,result,table,v\r\n,_result,0,";
        int cap = 1024;
        String exact = head + "x".repeat(cap - head.length() - 4) + "\r\n\r\n";
        assertThat(exact.getBytes()).hasSize(cap);
        InfluxdbRegistry atCap = registry(
                new StubServer(exchange -> StubServer.reply(exchange, 200, "text/csv", exact)),
                instance -> instance.setMaxResponseBytes(cap));
        assertThat(atCap.execute(InfluxdbOperation.QUERY, in("query", "x"))).containsEntry("rowCount", 1);
        stub.close();

        InfluxdbRegistry over = registry(
                new StubServer(exchange -> StubServer.reply(exchange, 200, "text/csv", exact + "x")),
                instance -> instance.setMaxResponseBytes(cap));
        assertThatThrownBy(() -> over.execute(InfluxdbOperation.QUERY, in("query", "x")))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("max-response-bytes (1024");
    }

    @Test
    void aConfirmedWriteWhoseAnswerBreaksCompletesTheCallAndLeavesTheServerVersionUnset() {
        InfluxdbRegistry registry = registry(new StubServer(exchange -> {
            exchange.getResponseHeaders().add("X-Influxdb-Version", "v2.7.9");
            exchange.sendResponseHeaders(200, 500);
            exchange.getResponseBody().write("part".getBytes());
            exchange.getResponseBody().flush();
            // closing before the announced 500 bytes were sent breaks the answer after the status was read
            exchange.getResponseBody().close();
            exchange.close();
        }));

        Map<String, Object> result = registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT)));

        assertThat(result).containsEntry("pointCount", 1).containsEntry("serverVersion", null);
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("influxdb-write", "'default'", "confirmed", "status 200")
                    .doesNotContain(TOKEN);
        });
    }

    @Test
    void aConfirmedDeleteWhoseAnswerBreaksCompletesTheCall() {
        InfluxdbRegistry registry = registry(new StubServer(exchange -> {
            exchange.sendResponseHeaders(200, 500);
            exchange.getResponseBody().write("part".getBytes());
            exchange.getResponseBody().flush();
            exchange.getResponseBody().close();
            exchange.close();
        }));

        Map<String, Object> result = registry.execute(
                InfluxdbOperation.DELETE,
                in("start", "2026-01-01T00:00:00Z", "stop", "2026-01-02T00:00:00Z", "deleteAll", true));

        assertThat(result).containsEntry("serverVersion", null);
        assertThat(logs.list)
                .anySatisfy(event -> assertThat(event.getFormattedMessage()).contains("influxdb-delete", "confirmed"));
    }

    /** Status 200 and a part of a body announced longer, then silence until the test ends. */
    private StubServer confirmedThenStalled() {
        return new StubServer(exchange -> {
            exchange.getResponseHeaders().add("X-Influxdb-Version", "v2.7.9");
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("part".getBytes());
            exchange.getResponseBody().flush();
            headersSent.countDown();
            try {
                // a deliberate stall after the confirming status, released by the latch
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
    }

    @Test
    void aConfirmedWriteWhoseAnswerStallsCompletesTheCallWithinTheRequestTimeout() {
        InfluxdbRegistry registry =
                registry(confirmedThenStalled(), instance -> instance.setRequestTimeout(Duration.ofSeconds(1)));

        long start = System.nanoTime();
        Map<String, Object> result = registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT)));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
        assertThat(result).containsEntry("pointCount", 1).containsEntry("serverVersion", null);
        assertThat(stub.requests()).hasSize(1);
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("influxdb-write", "'default'", "confirmed", "status 200", "request-timeout")
                    .doesNotContain(TOKEN, "cpu", "host");
        });
    }

    @Test
    void aConfirmedDeleteWhoseAnswerStallsCompletesTheCallWithinTheRequestTimeout() {
        InfluxdbRegistry registry =
                registry(confirmedThenStalled(), instance -> instance.setRequestTimeout(Duration.ofSeconds(1)));

        Map<String, Object> result = registry.execute(
                InfluxdbOperation.DELETE,
                in("start", "2026-01-01T00:00:00Z", "stop", "2026-01-02T00:00:00Z", "deleteAll", true));

        assertThat(result).containsEntry("serverVersion", null);
        assertThat(stub.requests()).hasSize(1);
        assertThat(logs.list)
                .anySatisfy(event -> assertThat(event.getFormattedMessage())
                        .contains("influxdb-delete", "confirmed", "request-timeout"));
    }

    @Test
    void aStalledAnswerWithAFailureStatusStillFailsTheCall() {
        InfluxdbRegistry registry = registry(
                new StubServer(exchange -> {
                    exchange.sendResponseHeaders(503, 1000);
                    exchange.getResponseBody().write("part".getBytes());
                    exchange.getResponseBody().flush();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.close();
                }),
                instance -> instance.setRequestTimeout(Duration.ofSeconds(1)));

        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("request-timeout");
    }

    @Test
    void aBlankBucketOrConnectionOrPrecisionFailsNamingTheParameterAndSendsNothing() {
        InfluxdbRegistry registry =
                registry(new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", "")));

        for (String name : List.of("bucket", "connection", "precision")) {
            assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT), name, " ")))
                    .isInstanceOf(InfluxdbException.class)
                    .hasMessageContaining("parameter '" + name + "' must not be blank");
        }
        assertThat(stub.requests()).isEmpty();
        // absent still means the default
        assertThat(registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .containsEntry("pointCount", 1);
        assertThat(stub.requests()).hasSize(1);
    }

    @Test
    void blankNumbersAndMapsAndListsFailNamingTheParameterAndSendNothing() {
        InfluxdbRegistry registry =
                registry(new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", "")));

        for (String name : List.of("maxRows", "params", "tags", "points")) {
            InfluxdbOperation operation = switch (name) {
                case "maxRows", "params" -> InfluxdbOperation.QUERY;
                case "tags" -> InfluxdbOperation.DELETE;
                default -> InfluxdbOperation.WRITE;
            };
            Map<String, Object> call = switch (operation) {
                case QUERY -> in("query", "x");
                case DELETE -> in("start", "2026-01-01T00:00:00Z", "stop", "2026-01-02T00:00:00Z");
                case WRITE -> in();
            };
            call.put(name, "  ");
            assertThatThrownBy(() -> registry.execute(operation, call))
                    .isInstanceOf(InfluxdbException.class)
                    .hasMessageContaining("parameter '" + name + "' must not be blank");
        }
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void emptyTagsNeverBecomeAnEmptyPredicateAndSendNothing() {
        InfluxdbRegistry registry =
                registry(new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", "")));

        for (Object tags : List.of(Map.of(), "{}", "")) {
            for (boolean withMeasurement : List.of(false, true)) {
                Map<String, Object> call = in("start", "2026-01-01T00:00:00Z", "stop", "2026-01-02T00:00:00Z");
                call.put("tags", tags);
                if (withMeasurement) {
                    call.put("measurement", "cpu");
                }
                assertThatThrownBy(() -> registry.execute(InfluxdbOperation.DELETE, call))
                        .isInstanceOf(InfluxdbException.class)
                        .hasMessageContaining("parameter 'tags'");
            }
        }
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void everyFailureOfACallNamesTheConnectorIdAndTheConnection() {
        String head = "#datatype,string,long,string\r\n,result,table,v\r\n";
        String twoRows = head + ",_result,0,a\r\n,_result,0,b\r\n\r\n";
        String malformed = "#datatype,string,long,long\r\n,result,table,v\r\n,_result,0,not-a-number\r\n\r\n";
        int cap = 1024;
        String overCap = head + ",_result,0," + "x".repeat(cap) + "\r\n\r\n";
        record Case(String id, InfluxdbOperation operation, Map<String, Object> input, String csv, int maxRows) {}
        List<Case> cases = List.of(
                new Case(
                        "influxdb-write",
                        InfluxdbOperation.WRITE,
                        in("points", List.of(in("measurement", "m"))),
                        null,
                        10),
                new Case("influxdb-query", InfluxdbOperation.QUERY, in("query", "x", "maxRows", 1), twoRows, 1),
                new Case("influxdb-query", InfluxdbOperation.QUERY, in("query", "x"), malformed, 10),
                new Case("influxdb-query", InfluxdbOperation.QUERY, in("query", "x"), overCap, 10));
        for (Case c : cases) {
            InfluxdbRegistry registry = registry(
                    new StubServer(
                            exchange -> StubServer.reply(exchange, 200, "text/csv", c.csv() == null ? "" : c.csv())),
                    instance -> instance.setMaxResponseBytes(cap));
            try {
                assertThatThrownBy(() -> registry.execute(c.operation(), c.input()))
                        .isInstanceOf(InfluxdbException.class)
                        .isNotInstanceOf(InfluxdbApiException.class)
                        .satisfies(e -> assertThat(e.getMessage())
                                .startsWith(c.id() + " on connection 'default': ")
                                .hasSizeGreaterThan((c.id() + " on connection 'default': ").length()));
            } finally {
                stub.close();
            }
        }
    }

    @Test
    void anInterruptAfterAConfirmedWriteCompletesTheCallAndKeepsTheInterruptFlag() throws Exception {
        InfluxdbRegistry registry = registry(confirmedThenStalled());
        java.util.concurrent.atomic.AtomicReference<Object> outcome =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean flag = new java.util.concurrent.atomic.AtomicBoolean();
        Thread caller = new Thread(() -> {
            try {
                outcome.set(registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))));
            } catch (RuntimeException e) {
                outcome.set(e);
            }
            flag.set(Thread.currentThread().isInterrupted());
        });
        caller.start();
        assertThat(headersSent.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        // the call stays in flight for a while after the status line was sent: it is stalled, not finished
        Awaitility.await()
                .during(Duration.ofMillis(300))
                .atMost(Duration.ofSeconds(5))
                .until(caller::isAlive);
        caller.interrupt();
        caller.join(10_000);

        assertThat(outcome.get()).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) outcome.get();
        assertThat(result).containsEntry("pointCount", 1).containsEntry("serverVersion", null);
        assertThat(flag.get()).isTrue();
    }

    @Test
    void aServerVersionThatIsNoPlainIdentifierIsDroppedWithAWarning() {
        InfluxdbRegistry registry = registry(new StubServer(exchange -> {
            exchange.getResponseHeaders().add("X-Influxdb-Version", "not a version!");
            StubServer.reply(exchange, 204, "text/plain", "");
        }));

        assertThat(registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .containsEntry("pointCount", 1)
                .containsEntry("serverVersion", null);
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
    }

    @Test
    void anUnreachableServerFailsTheCallWithoutTheToken() {
        StubServer closed = new StubServer(exchange -> {});
        InfluxdbRegistry registry = registry(closed);
        closed.close();

        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("influxdb-write", "'default'")
                .hasMessageNotContaining(TOKEN);
    }

    @Test
    void anUnknownConnectionAndABucketlessCallFailBeforeAnyRequest() {
        InfluxdbRegistry registry = registry(
                new StubServer(exchange -> StubServer.reply(exchange, 204, "text/plain", "")),
                instance -> instance.setBucket(null));

        assertThatThrownBy(() ->
                        registry.execute(InfluxdbOperation.WRITE, in("connection", "other", "points", List.of(POINT))))
                .hasMessageContaining("unknown connection")
                .hasMessageNotContaining("other");
        assertThatThrownBy(() -> registry.execute(InfluxdbOperation.WRITE, in("points", List.of(POINT))))
                .hasMessageContaining("no bucket");
        assertThat(stub.requests()).isEmpty();
    }
}
