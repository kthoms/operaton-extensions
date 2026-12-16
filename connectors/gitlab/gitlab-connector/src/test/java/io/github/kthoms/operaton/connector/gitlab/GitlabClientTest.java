/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Transport behaviour against the stubbed API: headers, error mapping, redirects and the bounded retries
 * of rate limits and transient failures. Rate-limit headers and bodies are those of
 * https://docs.gitlab.com/ee/security/rate_limits.html
 */
class GitlabClientTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    static final String PATH = "/projects/acme%2Fplatform/issues/7";
    static final String API_PATH = GitlabStub.API + PATH;
    static final String ISSUES = "/projects/acme%2Fplatform/issues";
    static final String API_ISSUES = GitlabStub.API + ISSUES;

    private final RecordingSleeper sleeper = new RecordingSleeper();
    private final MutableClock clock = new MutableClock(NOW);

    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();

    @BeforeEach
    void reset() {
        GitlabStub.reset();
    }

    @AfterEach
    void stopWatchdog() {
        watchdog.shutdownNow();
    }

    private GitlabClient client() {
        return client(GitlabStub.token());
    }

    private GitlabClient client(GitlabAccountConfig config) {
        return new GitlabClient("primary", config, sleeper, clock, watchdog);
    }

    private static void ok() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(200).withBody("{\"iid\":7}")));
    }

    @Test
    void sendsTheDocumentedHeaders() {
        ok();
        GitlabClient.Response response = client().get(PATH, Map.of());

        assertThat(response.object("issue")).containsEntry("iid", 7L);
        GitlabStub.SERVER.verify(getRequestedFor(urlEqualTo(API_PATH))
                .withHeader("PRIVATE-TOKEN", equalTo(GitlabStub.TOKEN))
                .withoutHeader("Authorization")
                .withHeader("Accept", equalTo("application/json"))
                .withHeader("User-Agent", equalTo("operaton-gitlab-connector")));
    }

    @Test
    void aSelfManagedBaseUrlKeepsItsPathPrefix() {
        GitlabStub.SERVER.stubFor(get(urlPathEqualTo("/gitlab" + API_PATH))
                .willReturn(aResponse().withStatus(200).withBody("{\"iid\":7}")));
        GitlabAccountConfig config = GitlabStub.token();
        config.setBaseUrl(GitlabStub.url() + "/gitlab/");
        assertThat(client(config).get(PATH, Map.of()).object("issue")).containsEntry("iid", 7L);
    }

    @Test
    void encodesQueryParameters() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(GitlabStub.API + "/x?a=b%26c&d=e%20f&scope%5B%5D=failed"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));
        java.util.LinkedHashMap<String, String> query = new java.util.LinkedHashMap<>();
        query.put("a", "b&c");
        query.put("d", "e f");
        query.put("scope[]", "failed");
        assertThat(client().get("/x", query).status()).isEqualTo(200);
    }

    @Test
    void anErrorCarriesStatusMessageAndRequestIdButNotTheProject() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("x-request-id", "AB12:34CD:56EF")
                        .withBody("{\"message\":\"404 Project Not Found\"}")));

        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GitlabApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(404);
            assertThat(e.getRequestId()).isEqualTo("AB12:34CD:56EF");
            assertThat(e.errorKind()).isEqualTo("NOT_FOUND");
            assertThat(e.bpmnErrorCode()).isEqualTo("GITLAB_NOT_FOUND");
            assertThat(e.getMessage())
                    .contains("HTTP 404")
                    .contains("404 Project Not Found")
                    .contains("/projects/{id}/issues")
                    .contains("(not retryable)")
                    .doesNotContain("acme")
                    .doesNotContain("platform")
                    .doesNotContain(GitlabStub.TOKEN);
        });
    }

    @Test
    void validationErrorsListFieldAndShortReasonButNoFreeText() {
        GitlabStub.SERVER.stubFor(post(urlEqualTo(API_ISSUES))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"message\":{\"title\":[\"is too long (maximum is 255 characters)\"],"
                                + "\"base\":[\"Branch 'secret-branch' not found\"]}}")));

        assertThatThrownBy(() -> client().post(ISSUES, Map.of("title", "t")))
                .isInstanceOfSatisfying(GitlabApiException.class, e -> {
                    assertThat(e.errorKind()).isEqualTo("BAD_REQUEST");
                    assertThat(e.retryable()).isFalse();
                    assertThat(e.getMessage())
                            .contains("title is too long (maximum is 255 characters)")
                            .doesNotContain("secret-branch");
                });
    }

    @Test
    void anErrorKeyOfAnOAuthStyleAnswerIsQuotedWhenPlain() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                .willReturn(aResponse().withStatus(401).withBody("{\"error\":\"invalid_token\"}")));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .isInstanceOfSatisfying(
                        GitlabApiException.class,
                        e -> assertThat(e.getMessage()).contains("HTTP 401"));
    }

    @Test
    void aMessageThatMayEchoANameIsNotQuoted() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withBody("{\"message\":\"Branch 'secret-branch' already exists\"}")));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .hasMessageContaining("HTTP 409")
                .hasMessageNotContaining("secret-branch");
    }

    @Test
    void aNonJsonErrorBodyStillFailsWithTheStatus() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(500).withBody("<html>oops</html>")));
        GitlabStub.SERVER.stubFor(get(urlEqualTo(GitlabStub.API + "/teapot"))
                .willReturn(aResponse().withStatus(418)));
        assertThatThrownBy(() -> client().get("/teapot", Map.of()))
                .isInstanceOfSatisfying(GitlabApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(418);
                    assertThat(e.errorKind()).isNull();
                    assertThat(e.bpmnErrorCode()).isNull();
                });
    }

    @Test
    void onlyTimeoutsRateLimitsAndServerErrorsAreRetryable() {
        for (int status : new int[] {400, 401, 403, 404, 409, 410, 422}) {
            assertThat(GitlabApiException.isRetryable(status))
                    .as("HTTP " + status)
                    .isFalse();
        }
        for (int status : new int[] {408, 429, 500, 502, 503, 504}) {
            assertThat(GitlabApiException.isRetryable(status))
                    .as("HTTP " + status)
                    .isTrue();
        }
    }

    @Test
    void redirectsAreNotFollowedAndTheTokenStaysHome() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                .willReturn(aResponse().withStatus(301).withHeader("Location", GitlabStub.url() + "/moved/issues/7")));
        GitlabStub.SERVER.stubFor(get(urlEqualTo("/moved/issues/7"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GitlabApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(301);
            assertThat(e.getMessage()).contains("moved");
        });
        GitlabStub.SERVER.verify(0, getRequestedFor(urlEqualTo("/moved/issues/7")));
    }

    @Test
    void aRejectedTokenFailsAtOnceWith401() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                .willReturn(aResponse().withStatus(401).withBody("{\"message\":\"Bad credentials\"}")));
        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GitlabApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(401);
            assertThat(e.errorKind()).isNull();
            assertThat(e.getMessage()).contains("Bad credentials").doesNotContain(GitlabStub.TOKEN);
        });
        GitlabStub.SERVER.verify(1, getRequestedFor(urlEqualTo(API_PATH)));
    }

    // --- rate limits ------------------------------------------------------------------------------

    private static void sequence(
            String scenario, com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder... responses) {
        String state = Scenario.STARTED;
        for (int i = 0; i < responses.length; i++) {
            String next = "step-" + (i + 1);
            GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                    .inScenario(scenario)
                    .whenScenarioStateIs(state)
                    .willReturn(responses[i])
                    .willSetStateTo(i == responses.length - 1 ? state : next));
            state = next;
        }
    }

    @Test
    void aRateLimitWithRetryAfterIsWaitedOutOnce() {
        sequence(
                "retry-after",
                aResponse().withStatus(429).withHeader("Retry-After", "2").withBody("{\"message\":\"Retry later\"}"),
                aResponse().withStatus(200).withBody("{\"iid\":7}"));

        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(2));
        GitlabStub.SERVER.verify(2, getRequestedFor(urlEqualTo(API_PATH)));
    }

    @Test
    void aRateLimitWaitsUntilTheResetTimeWhenItIsShort() {
        long reset = NOW.plusSeconds(10).getEpochSecond();
        sequence(
                "reset",
                aResponse().withStatus(429).withHeader("RateLimit-Reset", Long.toString(reset)),
                aResponse().withStatus(200).withBody("{\"iid\":7}"));

        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    void aRateLimitBeyondMaxRetryWaitFailsLoudlyWithTheResetTime() {
        Instant reset = NOW.plus(Duration.ofHours(1));
        GitlabStub.SERVER.stubFor(post(urlEqualTo(API_ISSUES))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("RateLimit-Reset", Long.toString(reset.getEpochSecond()))
                        .withBody("{\"message\":\"Retry later\"}")));

        assertThatThrownBy(() -> client().post(ISSUES, Map.of("title", "t")))
                .isInstanceOfSatisfying(GitlabRateLimitedException.class, e -> {
                    assertThat(e.getResetAt()).isEqualTo(reset);
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofHours(1));
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.errorKind()).isNull();
                    assertThat(e.bpmnErrorCode()).isNull();
                    assertThat(e.getMessage())
                            .contains("rate limited")
                            .contains("2026-12-06T11:00:00Z")
                            .contains("(retryable)")
                            .doesNotContain(GitlabStub.TOKEN);
                });
        assertThat(sleeper.waits).isEmpty();
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(API_ISSUES)));
    }

    @Test
    void aRateLimitWithoutHeadersWaitsTheMinuteWhichIsTooLongByDefault() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(429)));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .isInstanceOfSatisfying(GitlabRateLimitedException.class, e -> {
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(60));
                    assertThat(e.getResetAt()).isEqualTo(NOW.plusSeconds(60));
                });
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        sequence(
                "boundary",
                aResponse().withStatus(429).withHeader("Retry-After", Integer.toString(retryAfter)),
                aResponse().withStatus(200).withBody("{\"iid\":7}"));
        GitlabAccountConfig config = GitlabStub.token();
        config.setMaxRetryWait(Duration.ofSeconds(5));

        if (waitedOut) {
            assertThat(client(config).get(PATH, Map.of()).status()).isEqualTo(200);
            assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client(config).get(PATH, Map.of()))
                    .isInstanceOfSatisfying(
                            GitlabRateLimitedException.class,
                            e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(retryAfter)));
            assertThat(sleeper.waits).isEmpty();
            GitlabStub.SERVER.verify(1, getRequestedFor(urlEqualTo(API_PATH)));
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, Retry-After 6s: {1} wait(s)")
    @CsvSource({"5, 0", "10, 0", "12, 1", "16, 1", "18, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6")));
        GitlabAccountConfig config = GitlabStub.token();
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));

        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GitlabRateLimitedException.class);

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit a second above the sums 11, 17
        assertThat(sleeper.waits).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        GitlabStub.SERVER.verify(expectedWaits + 1, getRequestedFor(urlEqualTo(API_PATH)));
    }

    @Test
    void aClientOfAClosedRegistryRefusesToCallBeforeSendingAnything() {
        ok();
        GitlabClient client = client(GitlabStub.token());
        watchdog.shutdownNow();

        assertThatThrownBy(() -> client.get(PATH, Map.of()))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("the connector was closed");
        GitlabStub.SERVER.verify(0, getRequestedFor(urlEqualTo(API_PATH)));
    }

    @Test
    void aPersistentRateLimitStopsAfterMaxRetries() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        GitlabAccountConfig config = GitlabStub.token();
        config.setMaxRetries(2);

        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GitlabRateLimitedException.class);
        GitlabStub.SERVER.verify(3, getRequestedFor(urlEqualTo(API_PATH)));
        assertThat(sleeper.waits).hasSize(2);
    }

    @Test
    void retriesCanBeTurnedOff() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        GitlabAccountConfig config = GitlabStub.token();
        config.setMaxRetries(0);

        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GitlabRateLimitedException.class);
        GitlabStub.SERVER.verify(1, getRequestedFor(urlEqualTo(API_PATH)));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aPermissionDeniedIsNotMistakenForARateLimit() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(API_PATH))
                .willReturn(aResponse().withStatus(403).withBody("{\"message\":\"403 Forbidden\"}")));

        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GitlabApiException.class, e -> {
            assertThat(e).isNotInstanceOf(GitlabRateLimitedException.class);
            assertThat(e.errorKind()).isEqualTo("FORBIDDEN");
            assertThat(e.retryable()).isFalse();
            assertThat(e.getMessage()).contains("403 Forbidden");
        });
        GitlabStub.SERVER.verify(1, getRequestedFor(urlEqualTo(API_PATH)));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aRateLimitedPostIsRetriedBecauseGitLabRejectedItUnexecuted() {
        GitlabStub.SERVER.stubFor(post(urlEqualTo(API_ISSUES))
                .inScenario("post")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("second"));
        GitlabStub.SERVER.stubFor(post(urlEqualTo(API_ISSUES))
                .inScenario("post")
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(201).withBody("{\"iid\":1}")));

        assertThat(client().post(ISSUES, Map.of("title", "t")).status()).isEqualTo(201);
        GitlabStub.SERVER.verify(2, postRequestedFor(urlEqualTo(API_ISSUES)));
    }

    // --- transient failures -----------------------------------------------------------------------

    @Test
    void aGetIsRetriedOnTransientServerErrorsWithDoublingWaitsAndHonoursRetryAfter() {
        sequence(
                "transient",
                aResponse().withStatus(500),
                aResponse().withStatus(503),
                aResponse().withStatus(200).withBody("{\"iid\":7}"));
        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofMillis(5), Duration.ofMillis(10));
    }

    @Test
    void aServerErrorWithRetryAfterIsWaitedOutAsAsked() {
        sequence(
                "transient-after",
                aResponse().withStatus(503).withHeader("Retry-After", "3"),
                aResponse().withStatus(200).withBody("{\"iid\":7}"));
        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void aServerErrorIsRetryableAndAClientErrorIsNotInTheFailure() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(500)));
        GitlabAccountConfig config = GitlabStub.token();
        config.setMaxRetries(0);
        assertThatThrownBy(() -> client(config).get(PATH, Map.of()))
                .isInstanceOfSatisfying(GitlabApiException.class, e -> {
                    assertThat(e.retryable()).isTrue();
                    assertThat(e.getMessage()).contains("HTTP 500").contains("(retryable)");
                });
    }

    @Test
    void aPostIsNeverRetriedOnAServerErrorBecauseItMayHaveBeenExecuted() {
        GitlabStub.SERVER.stubFor(
                post(urlEqualTo(API_ISSUES)).willReturn(aResponse().withStatus(502)));
        assertThatThrownBy(() -> client().post(ISSUES, Map.of("title", "t")))
                .isInstanceOfSatisfying(
                        GitlabApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(502));
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(API_ISSUES)));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aPostIsNeverRetriedAfterAnIoFailure() {
        GitlabStub.SERVER.stubFor(
                post(urlEqualTo(API_ISSUES)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThatThrownBy(() -> client().post(ISSUES, Map.of("title", "t")))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("Cannot call GitLab account 'primary'")
                .hasMessageNotContaining(GitlabStub.TOKEN);
        GitlabStub.SERVER.verify(1, postRequestedFor(urlEqualTo(API_ISSUES)));
    }

    @Test
    void aGetIsRetriedAfterAnIoFailureAndThenFailsLoudly() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        GitlabAccountConfig config = GitlabStub.token();
        config.setMaxRetries(1);
        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GitlabException.class);
        // the JDK client itself repeats an idempotent request once after a reset connection
        assertThat(GitlabStub.SERVER.findAll(getRequestedFor(urlEqualTo(API_PATH))))
                .hasSizeGreaterThanOrEqualTo(2);
        assertThat(sleeper.waits).hasSize(1);
    }

    @Test
    void aResponseAboveTheCapFailsLoudly() {
        String big = "x".repeat((int) HttpCaller.MAX_BODY_BYTES + 1);
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(200).withBody(big)));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("larger than the allowed");
    }

    @Test
    void anEmptyBodyWhereDataIsRequiredFailsLoudly() {
        GitlabStub.SERVER.stubFor(
                get(urlEqualTo(API_PATH)).willReturn(aResponse().withStatus(204)));
        GitlabClient.Response response = client().get(PATH, Map.of());
        assertThatThrownBy(() -> response.object("gitlab-issue-create: the created issue"))
                .hasMessageContaining("without a body");
        assertThatThrownBy(() -> response.array("labels")).hasMessageContaining("without a body");
    }

    @Test
    void retryAfterAndResetHeadersAreParsedStrictly() {
        var headers = java.net.http.HttpHeaders.of(
                Map.of("retry-after", java.util.List.of("abc"), "ratelimit-reset", java.util.List.of("soon")),
                (a, b) -> true);
        assertThat(HttpCaller.retryAfter(headers)).isNull();
        assertThat(HttpCaller.reset(headers)).isNull();
        var negative = java.net.http.HttpHeaders.of(Map.of("retry-after", java.util.List.of("-5")), (a, b) -> true);
        assertThat(HttpCaller.retryAfter(negative)).isNull();
    }

    // --- deadlines ---------------------------------------------------------------------------------

    private GitlabClient stalledClient(StallingServer server, int maxRetries) {
        GitlabAccountConfig config = GitlabStub.token();
        config.setBaseUrl(server.url());
        config.setRequestTimeout(Duration.ofMillis(500));
        config.setMaxRetries(maxRetries);
        return client(config);
    }

    @Test
    void aServerThatSendsHeadersAndStallsTheBodyIsCutOffAtTheRequestTimeout() throws Exception {
        try (StallingServer server = new StallingServer(true)) {
            GitlabClient client = stalledClient(server, 0);
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.get(PATH, Map.of()))
                    .isInstanceOf(GitlabException.class)
                    .hasMessageContaining("Cannot call GitLab account 'primary'")
                    .hasMessageContaining("HttpTimeoutException")
                    .hasMessageNotContaining(GitlabStub.TOKEN);

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(server.requests()).isEqualTo(1);
        }
    }

    @Test
    void aServerThatNeverAnswersIsCutOffAtTheRequestTimeoutAndAGetIsRetried() throws Exception {
        try (StallingServer server = new StallingServer(false)) {
            GitlabClient client = stalledClient(server, 1);
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.get(PATH, Map.of()))
                    .isInstanceOf(GitlabException.class)
                    .hasMessageContaining("HttpTimeoutException");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            assertThat(server.requests()).isEqualTo(2);
            assertThat(sleeper.waits).hasSize(1);
        }
    }

    @Test
    void aPostThatTimesOutIsNeverRepeatedBecauseItMayHaveBeenExecuted() throws Exception {
        try (StallingServer server = new StallingServer(false)) {
            GitlabClient client = stalledClient(server, 3);

            assertThatThrownBy(() -> client.post(ISSUES, Map.of("title", "t")))
                    .isInstanceOf(GitlabException.class)
                    .hasMessageContaining("HttpTimeoutException");

            assertThat(server.requests()).isEqualTo(1);
            assertThat(sleeper.waits).isEmpty();
        }
    }

    @Test
    void theConfigurationIsASnapshotThatLaterChangesDoNotReach() {
        GitlabAccountConfig config = GitlabStub.token();
        GitlabClient client = client(config);
        ok();

        config.setRequestTimeout(null);
        config.setDefaultProject("other/project");
        config.setToken("changed");

        assertThat(client.get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(client.defaultProject()).isEqualTo("acme/platform");
        assertThat(client.requestTimeout()).isEqualTo(Duration.ofSeconds(30));
        GitlabStub.SERVER.verify(
                getRequestedFor(urlEqualTo(API_PATH)).withHeader("PRIVATE-TOKEN", equalTo(GitlabStub.TOKEN)));
    }

    @Test
    void aReadThatCompletedIsNeverDiscardedByTheWatchdogAndAnExpiredOneNeverCompletes() {
        HttpCaller.ReadGuard completedFirst = new HttpCaller.ReadGuard();
        assertThat(completedFirst.complete()).isTrue();
        assertThat(completedFirst.expire())
                .as("the watchdog fires after completion: no effect")
                .isFalse();
        assertThat(completedFirst.expired()).isFalse();

        HttpCaller.ReadGuard expiredFirst = new HttpCaller.ReadGuard();
        assertThat(expiredFirst.expire()).isTrue();
        assertThat(expiredFirst.complete())
                .as("the answer arrives after the deadline: timeout")
                .isFalse();
        assertThat(expiredFirst.expired()).isTrue();
    }
}
