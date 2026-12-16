/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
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

/** Deadlines and waiting: one deadline over the whole exchange, and the Retry-After forms. */
class ZendeskTransportTest extends WireMockSupport {

    private static final String PATH = "/tickets/7.json";
    private static final String URL = "/api/v2" + PATH;

    private static ZendeskInstanceConfig tokenWith(String baseUrl, Duration requestTimeout) {
        ZendeskInstanceConfig config = TestInstances.token();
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
                    // deliberate delay inside a test double: the server stalls the body until the test closes it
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
            ZendeskClient client =
                    new ZendeskClient("stall", tokenWith("http://localhost:" + server.port(), Duration.ofMillis(800)));

            long start = System.nanoTime();
            assertThatThrownBy(() -> client.get("ticket 7", PATH, Map.of()))
                    .isInstanceOf(ZendeskException.class)
                    .hasMessage("Zendesk instance 'stall': GET ticket 7 did not complete within request-timeout PT0.8S"
                            + " (answer headers and body included)");
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void aServerThatDoesNotAnswerAtAllIsCutOffAtRequestTimeout() {
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson("{}").withFixedDelay(5_000)));
        ZendeskClient client = new ZendeskClient("slow", tokenWith(TestInstances.base(), Duration.ofMillis(500)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get("ticket 7", PATH, Map.of()))
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("did not complete within request-timeout PT0.5S");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aFastAnswerIsNotAffectedByTheDeadline() {
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson("{\"id\":7}")));
        ZendeskClient client = new ZendeskClient("fast", tokenWith(TestInstances.base(), Duration.ofMillis(500)));

        assertThat(client.get("ticket 7", PATH, Map.of()).object()).containsEntry("id", 7L);
    }

    /** A client whose sleeper records the waits instead of sleeping. */
    private static ZendeskClient recording(List<Duration> waits, Duration retryDelay) {
        ZendeskInstanceConfig config = TestInstances.token();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(90));
        config.setRetryDelay(retryDelay);
        return new ZendeskClient("rec", config, waits::add);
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
                .willReturn(okJson("{\"id\":7}")));
    }

    @Test
    void retryAfterAsAFutureHttpDateIsWaitedFor() {
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(60));
        stubRateLimitedOnce(date);
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(1)).get("ticket 7", PATH, Map.of());

        assertThat(waits).hasSize(1);
        assertThat(waits.get(0)).isBetween(Duration.ofSeconds(55), Duration.ofSeconds(60));
    }

    @Test
    void retryAfterAsAPastHttpDateMeansNoWait() {
        stubRateLimitedOnce("Wed, 21 Oct 2015 07:28:00 GMT");
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(1)).get("ticket 7", PATH, Map.of());

        assertThat(waits).containsExactly(Duration.ZERO);
    }

    @Test
    void retryAfterInSecondsWithAFractionIsRoundedUpToMilliseconds() {
        stubRateLimitedOnce("1.5");
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(9)).get("ticket 7", PATH, Map.of());

        assertThat(waits).containsExactly(Duration.ofMillis(1500));
    }

    @Test
    void nanAndOtherNumberSyntaxesAreNotRetryAfterSoTheRetryDelayApplies() {
        for (String value : new String[] {"NaN", "Infinity", "-5", "5d", "0x1p3", "1e3", ""}) {
            WIREMOCK.resetAll();
            stubRateLimitedOnce(value);
            List<Duration> waits = new ArrayList<>();

            recording(waits, Duration.ofSeconds(7)).get("ticket 7", PATH, Map.of());

            assertThat(waits).as("Retry-After: '%s'", value).containsExactly(Duration.ofSeconds(7));
        }
    }

    @Test
    void anInterruptedWaitStopsTheCallLoudlyAndKeepsTheInterruptFlag() {
        stubRateLimitedOnce("1");
        ZendeskInstanceConfig config = TestInstances.token();
        ZendeskClient client = new ZendeskClient("int", config, duration -> {
            throw new InterruptedException("test");
        });

        try {
            assertThatThrownBy(() -> client.get("ticket 7", PATH, Map.of()))
                    .isInstanceOf(ZendeskException.class)
                    .hasMessage("Interrupted while waiting to retry Zendesk instance 'int': GET ticket 7");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static String tickets(int from, int to) {
        List<String> list = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            list.add("{\"id\":" + i + ",\"subject\":\"s\",\"result_type\":\"ticket\"}");
        }
        return String.join(",", list);
    }

    @Test
    void aMultiPageSearchWhoseLaterPageStallsStopsAtTheMaxCallDurationNotAtTheSumOfTheRequestTimeouts() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/search.json"))
                .withQueryParam("page", equalTo("1"))
                .willReturn(
                        okJson("{\"results\":[" + tickets(1, 100) + "],\"count\":500,\"next_page\":\"http://x/p2\"}")
                                .withFixedDelay(600)));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/search.json"))
                .withQueryParam("page", equalTo("2"))
                .willReturn(okJson("{\"results\":[],\"count\":500,\"next_page\":null}")
                        .withFixedDelay(8_000)));
        ZendeskInstanceConfig config = TestInstances.token();
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setMaxCallDuration(Duration.ofSeconds(2));
        ZendeskInstanceRegistry registry = new ZendeskInstanceRegistry(Map.of("token", config), null);

        long start = System.nanoTime();
        assertThatThrownBy(() -> ZendeskAction.SEARCH_TICKETS.execute(
                        registry, ZendeskActionTest.params("query", "status:open", "maxResults", 300), true))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("Zendesk instance 'token': GET search did not complete within the max-call-duration PT2S"
                        + " of the operation it belongs to");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(6));
    }

    @Test
    void aRetryAfterOfExactlyMaxRetryWaitIsWaitedForAndOneSecondMoreFailsAtOnce() {
        stubRateLimitedOnce("5");
        List<Duration> waits = new ArrayList<>();
        ZendeskInstanceConfig config = TestInstances.token();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(5));

        assertThat(new ZendeskClient("edge", config, waits::add)
                        .get("ticket 7", PATH, Map.of())
                        .object())
                .containsEntry("id", 7L);
        assertThat(waits).containsExactly(Duration.ofSeconds(5));
        WIREMOCK.verify(2, getRequestedFor(urlEqualTo(URL)));

        WIREMOCK.resetAll();
        WIREMOCK.stubFor(
                get(urlEqualTo(URL)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6")));
        List<Duration> refusedWaits = new ArrayList<>();
        ZendeskClient refusing = new ZendeskClient("edge", config, refusedWaits::add);

        assertThatThrownBy(() -> refusing.get("ticket 7", PATH, Map.of()))
                .isInstanceOf(ZendeskRateLimitedException.class)
                .hasMessageContaining("asks to wait PT6S, more than max-retry-wait PT5S");
        assertThat(refusedWaits).isEmpty();
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo(URL)));
    }

    @Test
    void aRetryAfterThatDoesNotFitIntoTheRestOfTheOperationFailsAtOnce() {
        WIREMOCK.stubFor(
                get(urlEqualTo(URL)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "60")));
        ZendeskInstanceConfig config = TestInstances.token();
        config.setMaxRetryWait(Duration.ofSeconds(90));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        List<Duration> waits = new ArrayList<>();
        ZendeskClient client = new ZendeskClient("op", config, waits::add).forOperation();

        assertThatThrownBy(() -> client.get("ticket 7", PATH, Map.of()))
                .isInstanceOf(ZendeskRateLimitedException.class)
                .hasMessageContaining("does not fit into the rest of the max-call-duration PT5S");
        assertThat(waits).isEmpty();
    }

    @Test
    void anExpiredOperationStartsNoFurtherCall() throws InterruptedException {
        ZendeskInstanceConfig config = TestInstances.token();
        config.setRequestTimeout(Duration.ofMillis(1));
        config.setMaxCallDuration(Duration.ofMillis(1));
        ZendeskClient client = new ZendeskClient("op", config).forOperation();
        // lets the 1 ms operation deadline of the client pass; the test waits for no result
        Thread.sleep(20);

        assertThatThrownBy(() -> client.get("ticket 7", PATH, Map.of()))
                .hasMessageContaining("was not started: the max-call-duration PT0.001S");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
