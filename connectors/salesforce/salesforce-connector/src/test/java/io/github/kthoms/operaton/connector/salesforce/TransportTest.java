/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.DATA;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.json;
import static io.github.kthoms.operaton.connector.salesforce.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The transport: {@code Retry-After} in both forms, the 429 path, the deadline over a stalled body,
 * the 32 MiB cap, the backoff clamp, token endpoint retries with a fresh JWT per attempt, a single
 * token refresh under concurrent 401s, and {@code max-call-duration} over the pages of a query.
 */
class TransportTest {

    static final WireMockServer SF = new WireMockServer(wireMockConfig().dynamicPort());
    static final String TASK = "00T5g00000AbCdEEAV";

    static {
        SF.start();
    }

    String base;

    @AfterAll
    static void stop() {
        SF.stop();
    }

    @BeforeEach
    void reset() {
        SF.resetAll();
        Fixture.stubToken(SF);
        base = "http://localhost:" + SF.port();
    }

    private static Map<String, Object> deleteCall() {
        return params("operation", "delete", "sObject", "Task", "recordId", TASK);
    }

    private static HttpHeaders headers(String name, String value) {
        return HttpHeaders.of(Map.of(name, List.of(value)), (a, b) -> true);
    }

    // --- Retry-After ----------------------------------------------------------------------------

    @Test
    void retryAfterInSecondsIsTheWait() {
        Clock clock = Clock.fixed(Instant.parse("2026-01-15T10:00:00Z"), ZoneOffset.UTC);

        assertThat(SalesforceHttp.retryAfter(headers("Retry-After", "7"), clock))
                .isEqualTo(Duration.ofSeconds(7));
        assertThat(SalesforceHttp.retryAfter(headers("Retry-After", " 0 "), clock))
                .isEqualTo(Duration.ZERO);
        assertThat(SalesforceHttp.retryAfter(headers("Retry-After", "99999999999999999999999"), clock))
                .isGreaterThan(Duration.ofDays(365 * 1000));
        assertThat(SalesforceHttp.retryAfter(HttpHeaders.of(Map.of(), (a, b) -> true), clock))
                .isNull();
    }

    @Test
    void retryAfterAsHttpDateIsTheTimeUntilThen() {
        Clock clock = Clock.fixed(Instant.parse("2026-01-15T10:00:00Z"), ZoneOffset.UTC);
        String inNinetySeconds = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.parse("2026-01-15T10:01:30Z").withZoneSameInstant(ZoneOffset.UTC));

        assertThat(SalesforceHttp.retryAfter(headers("Retry-After", inNinetySeconds), clock))
                .isEqualTo(Duration.ofSeconds(90));
        assertThat(SalesforceHttp.retryAfter(headers("Retry-After", "Thu, 01 Jan 2026 00:00:00 GMT"), clock))
                .isEqualTo(Duration.ZERO);
    }

    @Test
    void retryAfterThatIsNeitherDigitsNorADateIsIgnored() {
        Clock clock = Clock.systemUTC();
        // "NaN" parsed as a double used to give a wait of zero: a retry storm instead of the backoff
        for (String value : List.of("NaN", "Infinity", "1.5", "-5", "soon", "")) {
            assertThat(SalesforceHttp.retryAfter(headers("Retry-After", value), clock))
                    .as(value)
                    .isNull();
        }
    }

    @Test
    void a429IsRetriedForCreateTooHonouringRetryAfterSeconds() {
        SF.stubFor(post(urlEqualTo(DATA + "/sobjects/Task/"))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(json(429, "[{\"message\":\"slow down\",\"errorCode\":\"REQUEST_LIMIT_EXCEEDED\"}]")
                        .withHeader("Retry-After", "2"))
                .willSetStateTo("ok"));
        SF.stubFor(post(urlEqualTo(DATA + "/sobjects/Task/"))
                .inScenario("limit")
                .whenScenarioStateIs("ok")
                .willReturn(json(201, "{\"id\":\"" + TASK + "\",\"success\":true,\"errors\":[]}")));
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();

        Map<String, Object> result = Fixture.client(Fixture.clientCredentials(base), sleeper, Clock.systemUTC())
                .execute(params("operation", "create", "sObject", "Task", "record", Map.of("Subject", "x")), true);

        assertThat(result).containsEntry("id", TASK).containsEntry("status", 201);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void a429RetryAfterAsHttpDateIsHonoured() {
        Fixture.MovableClock clock = new Fixture.MovableClock();
        String inThreeSeconds = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.ofInstant(clock.instant().plusSeconds(3), ZoneOffset.UTC));
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                .inScenario("limit")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", inThreeSeconds))
                .willSetStateTo("ok"));
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                .inScenario("limit")
                .whenScenarioStateIs("ok")
                .willReturn(noContent()));
        Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();

        assertThat(Fixture.client(Fixture.clientCredentials(base), sleeper, clock)
                        .execute(deleteCall(), true))
                .containsEntry("status", 204);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(3));
    }

    // --- backoff ---------------------------------------------------------------------------------

    @Test
    void theBackoffDoublesWithJitterAndNeverExceedsMaxRetryWait() {
        SalesforceOrgConfig config = Fixture.clientCredentials(base);
        config.setRetryDelay(Duration.ofMillis(100));
        config.setMaxRetryWait(Duration.ofMillis(1000));
        SalesforceHttp http = new SalesforceHttp("crm", config, null, d -> {}, Clock.systemUTC());

        for (int i = 0; i < 50; i++) {
            assertThat(http.backoff(0)).isBetween(Duration.ofMillis(100), Duration.ofMillis(125));
            assertThat(http.backoff(2)).isBetween(Duration.ofMillis(400), Duration.ofMillis(500));
            assertThat(http.backoff(10)).isEqualTo(Duration.ofMillis(1000));
            assertThat(http.backoff(62)).isEqualTo(Duration.ofMillis(1000));
            assertThat(http.backoff(63)).isEqualTo(Duration.ofMillis(1000));
            assertThat(http.backoff(1000)).isEqualTo(Duration.ofMillis(1000));
        }
    }

    @Test
    void anOverflowingBackoffIsClampedToMaxRetryWaitAndNeverNegative() {
        // (2^54 + 2^52) << 10 wraps around to 2^62, a positive value the old "shifted < base" check
        // took for the real one; with max-retry-wait Long.MAX_VALUE ms the old jitter then overflowed
        SalesforceOrgConfig config = Fixture.clientCredentials(base);
        config.setRetryDelay(Duration.ofMillis((1L << 54) + (1L << 52)));
        config.setMaxRetryWait(Duration.ofMillis(Long.MAX_VALUE));
        SalesforceHttp http = new SalesforceHttp("crm", config, null, d -> {}, Clock.systemUTC());

        for (int retry : new int[] {9, 10, 29, 30, 62}) {
            for (int i = 0; i < 20; i++) {
                assertThat(http.backoff(retry)).as("retry " + retry).isEqualTo(Duration.ofMillis(Long.MAX_VALUE));
            }
        }
    }

    // --- deadline and size limit -----------------------------------------------------------------

    @Test
    void awaitWithinReturnsACompleteAnswerAndTimesOutAnIncompleteOne() throws Exception {
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> answer = (HttpResponse<byte[]>) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {HttpResponse.class}, (p, m, a) -> {
                    throw new UnsupportedOperationException(m.getName());
                });
        assertThat(SalesforceHttp.awaitWithin(CompletableFuture.completedFuture(answer), Duration.ofMillis(1)))
                .isSameAs(answer);

        CompletableFuture<HttpResponse<byte[]>> never = new CompletableFuture<>();
        long start = System.nanoTime();
        assertThatThrownBy(() -> SalesforceHttp.awaitWithin(never, Duration.ofMillis(200)))
                .isInstanceOf(HttpTimeoutException.class)
                .hasMessageContaining("no complete response (headers and body) within 200 ms");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(never).isCancelled();

        CompletableFuture<HttpResponse<byte[]>> failed = CompletableFuture.failedFuture(new IOException("reset"));
        assertThatThrownBy(() -> SalesforceHttp.awaitWithin(failed, Duration.ofSeconds(1)))
                .isInstanceOf(IOException.class)
                .hasMessage("reset");
    }

    @Test
    void aBodyThatStallsAfterTheHeadersFailsAtTheRequestTimeout() throws Exception {
        try (RawServer server = new RawServer(out -> {
            write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"Id\":");
            sleepQuietly(30_000);
        })) {
            SalesforceOrgConfig config = Fixture.clientCredentials(base);
            config.setInstanceUrl(server.url());
            config.setRequestTimeout(Duration.ofSeconds(1));
            config.setMaxRetries(0);

            long start = System.nanoTime();
            assertThatThrownBy(() -> Fixture.client(config)
                            .execute(params("operation", "get", "sObject", "Task", "recordId", TASK), true))
                    .isInstanceOf(SalesforceException.class)
                    .hasMessageContaining("Cannot call Salesforce get Task")
                    .hasMessageContaining("HttpTimeoutException");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        }
    }

    @Test
    void anAnnouncedBodyAboveTheCapIsRefusedWithoutReadingIt() throws Exception {
        long announced = 40L * 1024 * 1024;
        try (RawServer server = new RawServer(out -> {
            write(
                    out,
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + announced + "\r\n\r\n");
            byte[] chunk = new byte[64 * 1024];
            // the client stops reading after one byte; the write then fails and the handler ends
            for (long sent = 0; sent < announced; sent += chunk.length) {
                out.write(chunk);
            }
        })) {
            SalesforceOrgConfig config = Fixture.clientCredentials(base);
            config.setInstanceUrl(server.url());

            assertThatThrownBy(() -> Fixture.client(config)
                            .execute(params("operation", "get", "sObject", "Task", "recordId", TASK), true))
                    .isInstanceOf(SalesforceException.class)
                    .hasMessageContaining("answers with " + announced + " bytes, more than the allowed 33554432");
        }
    }

    @Test
    void aChunkedBodyAboveTheCapIsCutAtTheCapAndRefused() throws Exception {
        try (RawServer server = new RawServer(out -> {
            write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n");
            byte[] chunk = new byte[1024 * 1024];
            java.util.Arrays.fill(chunk, (byte) ' ');
            String size = Integer.toHexString(chunk.length) + "\r\n";
            // 40 MiB in total: more than the cap; the client cancels after the cap and the write fails
            for (int i = 0; i < 40; i++) {
                write(out, size);
                out.write(chunk);
                write(out, "\r\n");
            }
            write(out, "0\r\n\r\n");
        })) {
            SalesforceOrgConfig config = Fixture.clientCredentials(base);
            config.setInstanceUrl(server.url());

            assertThatThrownBy(() -> Fixture.client(config)
                            .execute(params("operation", "get", "sObject", "Task", "recordId", TASK), true))
                    .isInstanceOf(SalesforceException.class)
                    .hasMessageContaining("answers with more than the allowed 33554432 bytes");
        }
    }

    // --- token endpoint --------------------------------------------------------------------------

    @Test
    void aTokenEndpointRetrySignsAFreshJwtAssertion() {
        SF.resetAll();
        SF.stubFor(post("/services/oauth2/token")
                .inScenario("login")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("up"));
        SF.stubFor(Fixture.tokenStub(base, Fixture.ACCESS_TOKEN)
                .inScenario("login")
                .whenScenarioStateIs("up"));
        SF.stubFor(delete(urlEqualTo(DATA + "/sobjects/Task/" + TASK)).willReturn(noContent()));
        Fixture.MovableClock clock = new Fixture.MovableClock();
        // the failed attempt and the wait take time: two minutes later the first assertion has expired
        Sleeper slow = wait -> clock.advance(Duration.ofSeconds(121));

        SalesforceClient client =
                new SalesforceRegistry(Map.of("crm", Fixture.jwtBearer(base)), null, slow, clock).org("crm");
        assertThat(client.execute(deleteCall(), true)).containsEntry("status", 204);

        List<LoggedRequest> tokenRequests = SF.findAll(postRequestedFor(urlEqualTo("/services/oauth2/token")));
        assertThat(tokenRequests).hasSize(2);
        List<Map<String, Object>> claims = new ArrayList<>();
        List<String> assertions = new ArrayList<>();
        for (LoggedRequest request : tokenRequests) {
            String assertion = formValue(request.getBodyAsString(), "assertion");
            assertions.add(assertion);
            claims.add(Json.readObject(
                    new String(Base64.getUrlDecoder().decode(assertion.split("\\.")[1]), StandardCharsets.UTF_8)));
        }
        assertThat(assertions.get(1)).isNotEqualTo(assertions.get(0));
        long firstExp = (Long) claims.get(0).get("exp");
        long secondExp = (Long) claims.get(1).get("exp");
        assertThat(secondExp - firstExp).isEqualTo(121);
        assertThat(secondExp).isGreaterThan(clock.instant().getEpochSecond());
    }

    @Test
    void concurrent401sRefreshTheTokenOnlyOnce() throws Exception {
        SF.resetAll();
        SF.stubFor(Fixture.tokenStub(base, "old-token")
                .inScenario("tokens")
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("renewed"));
        SF.stubFor(Fixture.tokenStub(base, "new-token").inScenario("tokens").whenScenarioStateIs("renewed"));
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                .withHeader("Authorization", equalTo("Bearer old-token"))
                .willReturn(json(
                        401, "[{\"message\":\"Session expired or invalid\",\"errorCode\":\"INVALID_SESSION_ID\"}]")));
        SF.stubFor(get(urlEqualTo(DATA + "/sobjects/Task/" + TASK))
                .withHeader("Authorization", equalTo("Bearer new-token"))
                .willReturn(json(200, "{\"attributes\":{\"type\":\"Task\"},\"Id\":\"" + TASK + "\"}")));
        SalesforceClient client = Fixture.client(Fixture.clientCredentials(base));
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Map<String, Object>>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return client.execute(params("operation", "get", "sObject", "Task", "recordId", TASK), true);
                }));
            }
            go.countDown();
            for (Future<Map<String, Object>> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).containsEntry("status", 200);
            }
        } finally {
            pool.shutdownNow();
        }

        SF.verify(2, postRequestedFor(urlEqualTo("/services/oauth2/token")));
    }

    // --- max-call-duration -----------------------------------------------------------------------

    @Test
    void aQueryWhosePagesWouldOutlastMaxCallDurationFailsInsteadOfOutlivingTheJobLock() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .willReturn(json(
                        200,
                        "{\"totalSize\":4000,\"done\":false,\"nextRecordsUrl\":\"" + DATA
                                + "/query/01gD0000002HU6KIAW-2000\",\"records\":[{\"Id\":\"00Q5g00000AAAAA001\"}]}")));
        SF.stubFor(get(urlEqualTo(DATA + "/query/01gD0000002HU6KIAW-2000"))
                .willReturn(aResponse().withStatus(503)));
        Fixture.MovableClock clock = new Fixture.MovableClock();
        List<Duration> waits = new ArrayList<>();
        Sleeper slow = wait -> {
            waits.add(wait);
            clock.advance(Duration.ofSeconds(100));
        };
        SalesforceClient client =
                new SalesforceRegistry(Map.of("crm", Fixture.clientCredentials(base)), null, slow, clock).org("crm");

        assertThatThrownBy(() -> client.execute(params("operation", "query", "soql", "SELECT Id FROM Lead"), true))
                .isInstanceOf(SalesforceException.class)
                .hasMessageContaining("max-call-duration PT4M")
                .hasMessageContaining("job lock");
        // 3 waits of "100 s" each: the 4th attempt would start after the 240 s budget
        assertThat(waits).hasSize(3);
    }

    @Test
    void anExpiryInTheMiddleOfAnExchangeNamesMaxCallDuration() {
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .inScenario("expiry")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("second"));
        SF.stubFor(get(urlPathEqualTo(DATA + "/query"))
                .inScenario("expiry")
                .whenScenarioStateIs("second")
                .willReturn(json(200, "{\"totalSize\":0,\"done\":true,\"records\":[]}")
                        .withFixedDelay(3000)));
        Fixture.MovableClock clock = new Fixture.MovableClock();
        // after the first retry wait only 400 ms of the 240 s are left: the attempt timeout is shortened to that
        Sleeper nearlyTheWholeBudget =
                wait -> clock.advance(Duration.ofSeconds(240).minusMillis(400));
        SalesforceClient client = new SalesforceRegistry(
                        Map.of("crm", Fixture.clientCredentials(base)), null, nearlyTheWholeBudget, clock)
                .org("crm");

        assertThatThrownBy(() -> client.execute(params("operation", "query", "soql", "SELECT Id FROM Lead"), true))
                .isInstanceOf(SalesforceException.class)
                .hasMessageContaining("ran into max-call-duration PT4M")
                .hasMessageContaining("job lock")
                .hasMessageNotContaining("check the network");
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static String formValue(String form, String name) {
        for (String pair : form.split("&")) {
            int eq = pair.indexOf('=');
            if (pair.substring(0, eq).equals(name)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("no form value " + name + " in the token request");
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** What the raw server answers on one connection. */
    @FunctionalInterface
    interface Answer {
        void write(OutputStream out) throws IOException;
    }

    /**
     * A one-request-per-connection HTTP server on a random loopback port that writes raw bytes:
     * WireMock cannot stall a body after the headers or stream past 32 MiB without a length.
     */
    static final class RawServer implements AutoCloseable {
        private final ServerSocket socket;
        private final Thread acceptor;
        private final List<Socket> connections = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final List<IOException> endings = new java.util.concurrent.CopyOnWriteArrayList<>();

        RawServer(Answer answer) throws IOException {
            socket = new ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress());
            acceptor = new Thread(() -> serve(answer), "raw-http");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        String url() {
            return "http://localhost:" + socket.getLocalPort();
        }

        private void serve(Answer answer) {
            while (!socket.isClosed()) {
                try (Socket connection = socket.accept()) {
                    connections.add(connection);
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(connection.getInputStream(), StandardCharsets.US_ASCII));
                    String line = reader.readLine();
                    while (line != null && !line.isEmpty()) {
                        line = reader.readLine();
                    }
                    answer.write(connection.getOutputStream());
                } catch (IOException endOfConnection) {
                    // the client closed or cancelled the connection (expected in these tests), or close()
                    // closed the server socket: recorded, and the loop condition decides whether to go on
                    endings.add(endOfConnection);
                }
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
            for (Socket connection : connections) {
                connection.close();
            }
            acceptor.interrupt();
        }
    }
}
