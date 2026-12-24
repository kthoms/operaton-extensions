/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Deadlines and waiting: one deadline over the whole exchange, and the Retry-After forms. */
class ConfluenceTransportTest extends WireMockSupport {

    private static final String PATH = "/wiki/api/v2/pages/4711";
    private static final String URL = PATH;

    private static ConfluenceInstanceConfig cloudWith(String baseUrl, Duration requestTimeout) {
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setBaseUrl(baseUrl);
        config.setRequestTimeout(requestTimeout);
        return config;
    }

    /** A server that accepts one connection, answers the headers of a 100 byte body and then sends nothing. */
    private static final class StallingServer implements AutoCloseable {
        final ServerSocket socket;
        final Thread thread;
        volatile Socket client;

        StallingServer() throws IOException {
            socket = new ServerSocket(0);
            thread = new Thread(() -> {
                try {
                    client = socket.accept();
                    client.getInputStream().read(new byte[4096]);
                    OutputStream out = client.getOutputStream();
                    out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"a\":")
                                    .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    // Not a wait for a result: the fake server holds the socket open and silent so that the client's
                    // read times out; the test closes the sockets (DOD-7: justified Thread.sleep).
                    Thread.sleep(30_000);
                } catch (IOException | InterruptedException e) {
                    // the test ends the server by closing the sockets
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            socket.close();
            if (client != null) {
                client.close();
            }
            thread.interrupt();
        }
    }

    @Test
    void aServerThatSendsTheHeadersAndThenStallsTheBodyIsCutOffAtRequestTimeout() throws Exception {
        try (StallingServer server = new StallingServer()) {
            ConfluenceClient client = new ConfluenceClient(
                    "stall", cloudWith("http://localhost:" + server.port(), Duration.ofMillis(800)));

            long start = System.nanoTime();
            assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                    .isInstanceOf(ConfluenceException.class)
                    .hasMessage(
                            "Confluence instance 'stall': GET page 4711 did not complete within request-timeout PT0.8S"
                                    + " (answer headers and body included)");
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void aServerThatDoesNotAnswerAtAllIsCutOffAtRequestTimeout() {
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson("{}").withFixedDelay(5_000)));
        ConfluenceClient client = new ConfluenceClient("slow", cloudWith(TestInstances.base(), Duration.ofMillis(500)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("did not complete within request-timeout PT0.5S");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    /** A JSON object {"pad":"xxx"} of exactly {@code total} bytes. */
    private static String objectOfBytes(int total) {
        return "{\"pad\":\"" + "x".repeat(total - "{\"pad\":\"\"}".length()) + "\"}";
    }

    @Test
    void anAnswerOfExactlyTheBodyLimitPassesAndOneByteMoreFails() {
        int limit = 8 * 1024 * 1024;
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson(objectOfBytes(limit))));
        ConfluenceClient client =
                new ConfluenceClient("limit", cloudWith(TestInstances.base(), Duration.ofSeconds(30)));

        assertThat(client.get("page 4711", PATH, Map.of()).object()).containsKey("pad");

        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson(objectOfBytes(limit + 1))));

        assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("answered with more than 8388608 bytes");
    }

    @Test
    void aFastAnswerIsNotAffectedByTheDeadline() {
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson("{\"key\":\"OPS-7\"}")));
        ConfluenceClient client = new ConfluenceClient("fast", cloudWith(TestInstances.base(), Duration.ofMillis(500)));

        assertThat(client.get("page 4711", PATH, Map.of()).object()).containsEntry("key", "OPS-7");
    }

    /** A client whose sleeper records the waits instead of sleeping. */
    private static ConfluenceClient recording(List<Duration> waits, Duration retryDelay) {
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(90));
        config.setRetryDelay(retryDelay);
        return new ConfluenceClient("rec", config, waits::add);
    }

    private static void stubRateLimitedOnce(String retryAfter) {
        WIREMOCK.stubFor(get(urlEqualTo(URL))
                .inScenario("once")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", retryAfter))
                .willSetStateTo("done"));
        WIREMOCK.stubFor(get(urlEqualTo(URL))
                .inScenario("once")
                .whenScenarioStateIs("done")
                .willReturn(okJson("{\"key\":\"OPS-7\"}")));
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        stubRateLimitedOnce(Integer.toString(retryAfter));
        List<Duration> waits = new ArrayList<>();
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(5));
        ConfluenceClient client = new ConfluenceClient("rec", config, waits::add);

        if (waitedOut) {
            assertThat(client.get("page 4711", PATH, Map.of()).object()).containsEntry("key", "OPS-7");
            assertThat(waits).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                    .isInstanceOfSatisfying(
                            ConfluenceRateLimitedException.class,
                            e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(retryAfter)));
            assertThat(waits).isEmpty();
        }
    }

    @Test
    void retryAfterAsAFutureHttpDateIsWaitedFor() {
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(60));
        stubRateLimitedOnce(date);
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(1)).get("page 4711", PATH, Map.of());

        assertThat(waits).hasSize(1);
        assertThat(waits.get(0)).isBetween(Duration.ofSeconds(55), Duration.ofSeconds(60));
    }

    @Test
    void retryAfterAsAPastHttpDateMeansNoWait() {
        stubRateLimitedOnce("Wed, 21 Oct 2015 07:28:00 GMT");
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(1)).get("page 4711", PATH, Map.of());

        assertThat(waits).containsExactly(Duration.ZERO);
    }

    @Test
    void retryAfterInSecondsWithAFractionIsRoundedUpToMilliseconds() {
        stubRateLimitedOnce("1.5");
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(9)).get("page 4711", PATH, Map.of());

        assertThat(waits).containsExactly(Duration.ofMillis(1500));
    }

    @Test
    void nanAndOtherNumberSyntaxesAreNotRetryAfterSoTheRetryDelayApplies() {
        for (String value : new String[] {"NaN", "Infinity", "-5", "5d", "0x1p3", "1e3", ""}) {
            WIREMOCK.resetAll();
            stubRateLimitedOnce(value);
            List<Duration> waits = new ArrayList<>();

            recording(waits, Duration.ofSeconds(7)).get("page 4711", PATH, Map.of());

            assertThat(waits).as("Retry-After: '%s'", value).containsExactly(Duration.ofSeconds(7));
        }
    }

    @Test
    void anInterruptedWaitStopsTheCallLoudlyAndKeepsTheInterruptFlag() {
        stubRateLimitedOnce("1");
        ConfluenceInstanceConfig config = TestInstances.cloud();
        ConfluenceClient client = new ConfluenceClient("int", config, duration -> {
            throw new InterruptedException("test");
        });

        try {
            assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                    .isInstanceOf(ConfluenceException.class)
                    .hasMessage("Interrupted while waiting to retry Confluence instance 'int': GET page 4711");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static String results(int from, int to) {
        List<String> list = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            list.add("{\"id\":\"" + i + "\",\"type\":\"page\",\"title\":\"t" + i
                    + "\",\"_links\":{\"webui\":\"/spaces/DOC/pages/" + i + "\"}}");
        }
        return String.join(",", list);
    }

    @Test
    void aMultiPageSearchWhoseLaterPageStallsStopsAtTheMaxCallDurationNotAtTheSumOfTheRequestTimeouts() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/rest/api/content/search"))
                .withQueryParam("cursor", absent())
                .willReturn(okJson("{\"results\":[" + results(1, 50)
                                + "],\"_links\":{\"next\":\"/rest/api/content/search?next=true&cursor=c1\"}}")
                        .withFixedDelay(600)));
        WIREMOCK.stubFor(get(urlPathEqualTo("/wiki/rest/api/content/search"))
                .withQueryParam("cursor", equalTo("c1"))
                .willReturn(okJson("{\"results\":[],\"_links\":{}}").withFixedDelay(8_000)));
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setMaxCallDuration(Duration.ofSeconds(2));
        ConfluenceInstanceRegistry registry = new ConfluenceInstanceRegistry(Map.of("cloud", config), null);

        long start = System.nanoTime();
        assertThatThrownBy(() -> ConfluenceAction.SEARCH.execute(
                        registry, ConfluenceActionTest.params("cql", "type = page", "maxResults", 300), true))
                .isInstanceOf(ConfluenceException.class)
                .hasMessage("Confluence instance 'cloud': GET search did not complete within the max-call-duration PT2S"
                        + " of the operation it belongs to");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(6));
    }

    @Test
    void theTwoCallsOfAnUpdateShareOneDeadline() {
        WIREMOCK.stubFor(get(urlPathEqualTo(PATH))
                .willReturn(okJson("{\"id\":\"4711\",\"title\":\"Old\",\"version\":{\"number\":1},"
                                + "\"body\":{\"storage\":{\"value\":\"<p>x</p>\"}}}")
                        .withFixedDelay(1_800)));
        WIREMOCK.stubFor(put(PATH).willReturn(aResponse().withStatus(200).withFixedDelay(1_800)));
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setRequestTimeout(Duration.ofSeconds(3));
        config.setMaxCallDuration(Duration.ofSeconds(3));
        ConfluenceInstanceRegistry registry = new ConfluenceInstanceRegistry(Map.of("cloud", config), null);

        assertThatThrownBy(() -> ConfluenceAction.UPDATE_PAGE.execute(
                        registry, ConfluenceActionTest.params("pageId", "4711", "body", "<p>new</p>"), true))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("PUT page 4711 did not complete within the max-call-duration PT3S");
    }

    @Test
    void aRetryAfterThatDoesNotFitIntoTheRestOfTheOperationFailsAtOnce() {
        WIREMOCK.stubFor(
                get(urlEqualTo(URL)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "60")));
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setMaxRetryWait(Duration.ofSeconds(90));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        List<Duration> waits = new ArrayList<>();
        ConfluenceClient client = new ConfluenceClient("op", config, waits::add).forOperation();

        assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                .isInstanceOf(ConfluenceRateLimitedException.class)
                .hasMessageContaining("does not fit into the rest of the max-call-duration PT5S");
        assertThat(waits).isEmpty();
    }

    @Test
    void anExpiredOperationStartsNoFurtherCall() throws InterruptedException {
        ConfluenceInstanceConfig config = TestInstances.cloud();
        config.setRequestTimeout(Duration.ofMillis(1));
        config.setMaxCallDuration(Duration.ofMillis(1));
        ConfluenceClient client = new ConfluenceClient("op", config).forOperation();
        // Real elapsed time on purpose (DOD-7: justified Thread.sleep): the operation deadline is System.nanoTime
        // based and the client takes no clock, so the 1 ms deadline can only be expired by letting time pass.
        Thread.sleep(20);

        assertThatThrownBy(() -> client.get("page 4711", PATH, Map.of()))
                .hasMessageContaining("was not started: the max-call-duration PT0.001S");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
