/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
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
class JiraTransportTest extends WireMockSupport {

    private static final String PATH = "/issue/OPS-7";
    private static final String URL = "/rest/api/3" + PATH;

    private static JiraInstanceConfig cloudWith(String baseUrl, Duration requestTimeout) {
        JiraInstanceConfig config = TestInstances.cloud();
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
            JiraClient client =
                    new JiraClient("stall", cloudWith("http://localhost:" + server.port(), Duration.ofMillis(800)));

            long start = System.nanoTime();
            assertThatThrownBy(() -> client.get("issue OPS-7", PATH, Map.of()))
                    .isInstanceOf(JiraException.class)
                    .hasMessage("Jira instance 'stall': GET issue OPS-7 did not complete within request-timeout PT0.8S"
                            + " (answer headers and body included)");
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void aServerThatDoesNotAnswerAtAllIsCutOffAtRequestTimeout() {
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson("{}").withFixedDelay(5_000)));
        JiraClient client = new JiraClient("slow", cloudWith(TestInstances.base(), Duration.ofMillis(500)));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get("issue OPS-7", PATH, Map.of()))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("did not complete within request-timeout PT0.5S");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void aFastAnswerIsNotAffectedByTheDeadline() {
        WIREMOCK.stubFor(get(urlEqualTo(URL)).willReturn(okJson("{\"key\":\"OPS-7\"}")));
        JiraClient client = new JiraClient("fast", cloudWith(TestInstances.base(), Duration.ofMillis(500)));

        assertThat(client.get("issue OPS-7", PATH, Map.of()).object()).containsEntry("key", "OPS-7");
    }

    /** A client whose sleeper records the waits instead of sleeping. */
    private static JiraClient recording(List<Duration> waits, Duration retryDelay) {
        JiraInstanceConfig config = TestInstances.cloud();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(90));
        config.setRetryDelay(retryDelay);
        return new JiraClient("rec", config, waits::add);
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
        JiraInstanceConfig config = TestInstances.cloud();
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(5));
        JiraClient client = new JiraClient("rec", config, waits::add);

        if (waitedOut) {
            assertThat(client.get("issue OPS-7", PATH, Map.of()).object()).containsEntry("key", "OPS-7");
            assertThat(waits).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client.get("issue OPS-7", PATH, Map.of()))
                    .isInstanceOfSatisfying(
                            JiraRateLimitedException.class,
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

        recording(waits, Duration.ofSeconds(1)).get("issue OPS-7", PATH, Map.of());

        assertThat(waits).hasSize(1);
        assertThat(waits.get(0)).isBetween(Duration.ofSeconds(55), Duration.ofSeconds(60));
    }

    @Test
    void retryAfterAsAPastHttpDateMeansNoWait() {
        stubRateLimitedOnce("Wed, 21 Oct 2015 07:28:00 GMT");
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(1)).get("issue OPS-7", PATH, Map.of());

        assertThat(waits).containsExactly(Duration.ZERO);
    }

    @Test
    void retryAfterInSecondsWithAFractionIsRoundedUpToMilliseconds() {
        stubRateLimitedOnce("1.5");
        List<Duration> waits = new ArrayList<>();

        recording(waits, Duration.ofSeconds(9)).get("issue OPS-7", PATH, Map.of());

        assertThat(waits).containsExactly(Duration.ofMillis(1500));
    }

    @Test
    void nanAndOtherNumberSyntaxesAreNotRetryAfterSoTheRetryDelayApplies() {
        for (String value : new String[] {"NaN", "Infinity", "-5", "5d", "0x1p3", "1e3", ""}) {
            WIREMOCK.resetAll();
            stubRateLimitedOnce(value);
            List<Duration> waits = new ArrayList<>();

            recording(waits, Duration.ofSeconds(7)).get("issue OPS-7", PATH, Map.of());

            assertThat(waits).as("Retry-After: '%s'", value).containsExactly(Duration.ofSeconds(7));
        }
    }

    @Test
    void anInterruptedWaitStopsTheCallLoudlyAndKeepsTheInterruptFlag() {
        stubRateLimitedOnce("1");
        JiraInstanceConfig config = TestInstances.cloud();
        JiraClient client = new JiraClient("int", config, duration -> {
            throw new InterruptedException("test");
        });

        try {
            assertThatThrownBy(() -> client.get("issue OPS-7", PATH, Map.of()))
                    .isInstanceOf(JiraException.class)
                    .hasMessage("Interrupted while waiting to retry Jira instance 'int': GET issue OPS-7");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static String issues(int from, int to) {
        List<String> list = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            list.add("{\"id\":\"" + i + "\",\"key\":\"OPS-" + i + "\",\"fields\":{\"summary\":\"s\"}}");
        }
        return String.join(",", list);
    }

    @Test
    void aMultiPageSearchWhoseLaterPageStallsStopsAtTheMaxCallDurationNotAtTheSumOfTheRequestTimeouts() {
        WIREMOCK.stubFor(post("/rest/api/3/search/jql")
                .withRequestBody(notContaining("nextPageToken"))
                .willReturn(okJson("{\"issues\":[" + issues(1, 100) + "],\"nextPageToken\":\"t1\",\"isLast\":false}")
                        .withFixedDelay(600)));
        WIREMOCK.stubFor(post("/rest/api/3/search/jql")
                .withRequestBody(containing("nextPageToken"))
                .willReturn(okJson("{\"issues\":[],\"isLast\":true}").withFixedDelay(8_000)));
        JiraInstanceConfig config = TestInstances.cloud();
        config.setRequestTimeout(Duration.ofSeconds(30));
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setMaxCallDuration(Duration.ofSeconds(2));
        JiraInstanceRegistry registry = new JiraInstanceRegistry(Map.of("cloud", config), null);

        long start = System.nanoTime();
        assertThatThrownBy(() -> JiraAction.SEARCH_ISSUES.execute(
                        registry, JiraActionTest.params("jql", "project = OPS", "maxResults", 300), true))
                .isInstanceOf(JiraException.class)
                .hasMessage("Jira instance 'cloud': POST search did not complete within the max-call-duration PT2S"
                        + " of the operation it belongs to");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(6));
    }

    @Test
    void theTwoCallsOfATransitionShareOneDeadline() {
        WIREMOCK.stubFor(get(urlEqualTo("/rest/api/3/issue/OPS-7/transitions"))
                .willReturn(okJson("{\"transitions\":[{\"id\":\"31\",\"name\":\"Done\"}]}")
                        .withFixedDelay(1_800)));
        WIREMOCK.stubFor(post("/rest/api/3/issue/OPS-7/transitions")
                .willReturn(aResponse().withStatus(204).withFixedDelay(1_800)));
        JiraInstanceConfig config = TestInstances.cloud();
        config.setRequestTimeout(Duration.ofSeconds(3));
        config.setMaxCallDuration(Duration.ofSeconds(3));
        JiraInstanceRegistry registry = new JiraInstanceRegistry(Map.of("cloud", config), null);

        assertThatThrownBy(() -> JiraAction.TRANSITION_ISSUE.execute(
                        registry, JiraActionTest.params("issueKey", "OPS-7", "transition", "Done"), true))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("POST issue transition OPS-7 did not complete within the max-call-duration PT3S");
    }

    @Test
    void aRetryAfterThatDoesNotFitIntoTheRestOfTheOperationFailsAtOnce() {
        WIREMOCK.stubFor(
                get(urlEqualTo(URL)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "60")));
        JiraInstanceConfig config = TestInstances.cloud();
        config.setMaxRetryWait(Duration.ofSeconds(90));
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        List<Duration> waits = new ArrayList<>();
        JiraClient client = new JiraClient("op", config, waits::add).forOperation();

        assertThatThrownBy(() -> client.get("issue OPS-7", PATH, Map.of()))
                .isInstanceOf(JiraRateLimitedException.class)
                .hasMessageContaining("does not fit into the rest of the max-call-duration PT5S");
        assertThat(waits).isEmpty();
    }

    @Test
    void anExpiredOperationStartsNoFurtherCall() throws InterruptedException {
        JiraInstanceConfig config = TestInstances.cloud();
        config.setRequestTimeout(Duration.ofMillis(1));
        config.setMaxCallDuration(Duration.ofMillis(1));
        JiraClient client = new JiraClient("op", config).forOperation();
        Thread.sleep(20);

        assertThatThrownBy(() -> client.get("issue OPS-7", PATH, Map.of()))
                .hasMessageContaining("was not started: the max-call-duration PT0.001S");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
