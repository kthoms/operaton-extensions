/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Transport behaviour against the stubbed API: headers, error mapping, redirects and the bounded retries
 * of rate limits and transient failures. Rate-limit headers and bodies are those of
 * https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api
 */
class GithubClientTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    static final String PATH = "/repos/acme/platform/issues/7";

    private final RecordingSleeper sleeper = new RecordingSleeper();
    private final MutableClock clock = new MutableClock(NOW);

    @BeforeEach
    void reset() {
        GithubStub.reset();
    }

    private GithubClient client() {
        return client(GithubStub.token());
    }

    private GithubClient client(GithubAccountConfig config) {
        return new GithubClient("primary", config, sleeper, clock);
    }

    private static void ok() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("{\"number\":7}")));
    }

    @Test
    void sendsTheDocumentedHeaders() {
        ok();
        GithubClient.Response response = client().get(PATH, Map.of());

        assertThat(response.object("issue")).containsEntry("number", 7L);
        GithubStub.SERVER.verify(getRequestedFor(urlEqualTo(PATH))
                .withHeader("Authorization", equalTo("Bearer " + GithubStub.TOKEN))
                .withHeader("Accept", equalTo("application/vnd.github+json"))
                .withHeader("X-GitHub-Api-Version", equalTo("2022-11-28"))
                .withHeader("User-Agent", equalTo("operaton-github-connector")));
    }

    @Test
    void anEnterpriseServerBaseUrlKeepsItsPathPrefix() {
        GithubStub.SERVER.stubFor(get(urlPathEqualTo("/api/v3" + PATH))
                .willReturn(aResponse().withStatus(200).withBody("{\"number\":7}")));
        GithubAccountConfig config = GithubStub.token();
        config.setBaseUrl(GithubStub.url() + "/api/v3/");
        assertThat(client(config).get(PATH, Map.of()).object("issue")).containsEntry("number", 7L);
    }

    @Test
    void encodesQueryParameters() {
        GithubStub.SERVER.stubFor(get(urlEqualTo("/x?a=b%26c&d=e%20f"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));
        java.util.LinkedHashMap<String, String> query = new java.util.LinkedHashMap<>();
        query.put("a", "b&c");
        query.put("d", "e f");
        assertThat(client().get("/x", query).status()).isEqualTo(200);
    }

    @Test
    void anErrorCarriesStatusMessageAndRequestIdButNotTheRepository() {
        GithubStub.SERVER.stubFor(get(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("x-github-request-id", "AB12:34CD:56EF")
                        .withBody(
                                "{\"message\":\"Not Found\",\"documentation_url\":\"https://docs.github.com/rest\"}")));

        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GithubApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(404);
            assertThat(e.getRequestId()).isEqualTo("AB12:34CD:56EF");
            assertThat(e.errorKind()).isEqualTo("NOT_FOUND");
            assertThat(e.bpmnErrorCode()).isEqualTo("GITHUB_NOT_FOUND");
            assertThat(e.getMessage())
                    .contains("HTTP 404")
                    .contains("Not Found")
                    .contains("/repos/{owner}/{repo}/issues")
                    .doesNotContain("acme")
                    .doesNotContain("platform")
                    .doesNotContain(GithubStub.TOKEN);
        });
    }

    @Test
    void validationErrorsListCodeAndFieldButNoFreeText() {
        GithubStub.SERVER.stubFor(
                post(urlEqualTo("/repos/acme/platform/pulls"))
                        .willReturn(
                                aResponse()
                                        .withStatus(422)
                                        .withBody(
                                                "{\"message\":\"Validation Failed\",\"errors\":[{\"resource\":\"PullRequest\","
                                                        + "\"code\":\"custom\",\"field\":\"head\",\"message\":\"A pull request already exists for acme:feature.\"}]}")));

        assertThatThrownBy(() -> client().post("/repos/acme/platform/pulls", Map.of("title", "t")))
                .isInstanceOfSatisfying(GithubApiException.class, e -> {
                    assertThat(e.errorKind()).isEqualTo("UNPROCESSABLE");
                    assertThat(e.getMessage())
                            .contains("Validation Failed")
                            .contains("head: custom")
                            .doesNotContain("already exists")
                            .doesNotContain("acme");
                });
    }

    @Test
    void aMessageThatMayEchoANameIsNotQuoted() {
        GithubStub.SERVER.stubFor(get(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withBody("{\"message\":\"Reference 'refs/heads/secret-branch' already exists\"}")));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .hasMessageContaining("HTTP 409")
                .hasMessageNotContaining("secret-branch");
    }

    @Test
    void aNonJsonErrorBodyStillFailsWithTheStatus() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(500).withBody("<html>oops</html>")));
        GithubStub.SERVER.stubFor(
                get(urlEqualTo("/teapot")).willReturn(aResponse().withStatus(418)));
        assertThatThrownBy(() -> client().get("/teapot", Map.of()))
                .isInstanceOfSatisfying(GithubApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(418);
                    assertThat(e.errorKind()).isNull();
                    assertThat(e.bpmnErrorCode()).isNull();
                });
    }

    @Test
    void redirectsAreNotFollowedAndTheTokenStaysHome() {
        GithubStub.SERVER.stubFor(get(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(301).withHeader("Location", GithubStub.url() + "/moved/issues/7")));
        GithubStub.SERVER.stubFor(get(urlEqualTo("/moved/issues/7"))
                .willReturn(aResponse().withStatus(200).withBody("{}")));

        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GithubApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(301);
            assertThat(e.getMessage()).contains("moved");
        });
        GithubStub.SERVER.verify(0, getRequestedFor(urlEqualTo("/moved/issues/7")));
    }

    @Test
    void aStaticTokenRejectedWith401FailsAtOnce() {
        GithubStub.SERVER.stubFor(get(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(401).withBody("{\"message\":\"Bad credentials\"}")));
        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GithubApiException.class, e -> {
            assertThat(e.getHttpStatus()).isEqualTo(401);
            assertThat(e.errorKind()).isNull();
            assertThat(e.getMessage()).contains("Bad credentials").doesNotContain(GithubStub.TOKEN);
        });
        GithubStub.SERVER.verify(1, getRequestedFor(urlEqualTo(PATH)));
    }

    // --- rate limits ------------------------------------------------------------------------------

    private static void sequence(
            String scenario, com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder... responses) {
        String state = Scenario.STARTED;
        for (int i = 0; i < responses.length; i++) {
            String next = "step-" + (i + 1);
            GithubStub.SERVER.stubFor(get(urlEqualTo(PATH))
                    .inScenario(scenario)
                    .whenScenarioStateIs(state)
                    .willReturn(responses[i])
                    .willSetStateTo(i == responses.length - 1 ? state : next));
            state = next;
        }
    }

    @Test
    void aSecondaryRateLimitWithRetryAfterIsWaitedOutOnce() {
        sequence(
                "retry-after",
                aResponse()
                        .withStatus(403)
                        .withHeader("retry-after", "2")
                        .withBody("{\"message\":\"You have exceeded a secondary rate limit\"}"),
                aResponse().withStatus(200).withBody("{\"number\":7}"));

        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(2));
        GithubStub.SERVER.verify(2, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void aPrimaryRateLimitWaitsUntilTheResetTimeWhenItIsShort() {
        long reset = NOW.plusSeconds(10).getEpochSecond();
        sequence(
                "primary",
                aResponse()
                        .withStatus(403)
                        .withHeader("x-ratelimit-remaining", "0")
                        .withHeader("x-ratelimit-reset", Long.toString(reset))
                        .withBody("{\"message\":\"API rate limit exceeded\"}"),
                aResponse().withStatus(200).withBody("{\"number\":7}"));

        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    void aPrimaryRateLimitBeyondMaxRetryWaitFailsLoudlyWithTheResetTime() {
        Instant reset = NOW.plus(Duration.ofHours(1));
        GithubStub.SERVER.stubFor(post(urlEqualTo("/repos/acme/platform/issues"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("x-ratelimit-remaining", "0")
                        .withHeader("x-ratelimit-resource", "core")
                        .withHeader("x-ratelimit-reset", Long.toString(reset.getEpochSecond()))
                        .withBody("{\"message\":\"API rate limit exceeded\"}")));

        assertThatThrownBy(() -> client().post("/repos/acme/platform/issues", Map.of("title", "t")))
                .isInstanceOfSatisfying(GithubRateLimitedException.class, e -> {
                    assertThat(e.getResetAt()).isEqualTo(reset);
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofHours(1));
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.errorKind()).isEqualTo(null);
                    assertThat(e.bpmnErrorCode()).isNull();
                    assertThat(e.getMessage())
                            .contains("rate limited")
                            .contains("2026-12-06T11:00:00Z")
                            .contains("core")
                            .doesNotContain(GithubStub.TOKEN);
                });
        assertThat(sleeper.waits).isEmpty();
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo("/repos/acme/platform/issues")));
    }

    @Test
    void anUnannouncedSecondaryLimitWaitsTheDocumentedMinuteWhichIsTooLongByDefault() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH))
                        .willReturn(
                                aResponse()
                                        .withStatus(403)
                                        .withBody(
                                                "{\"message\":\"You have exceeded a secondary rate limit. Please wait a few minutes\"}")));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .isInstanceOfSatisfying(GithubRateLimitedException.class, e -> {
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(60));
                    assertThat(e.getResetAt()).isEqualTo(NOW.plusSeconds(60));
                });
    }

    @ParameterizedTest(name = "retry-after {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        sequence(
                "boundary",
                aResponse().withStatus(429).withHeader("retry-after", Integer.toString(retryAfter)),
                aResponse().withStatus(200).withBody("{\"number\":7}"));
        GithubAccountConfig config = GithubStub.token();
        config.setMaxRetryWait(Duration.ofSeconds(5));

        if (waitedOut) {
            assertThat(client(config).get(PATH, Map.of()).status()).isEqualTo(200);
            assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client(config).get(PATH, Map.of()))
                    .isInstanceOfSatisfying(
                            GithubRateLimitedException.class,
                            e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(retryAfter)));
            assertThat(sleeper.waits).isEmpty();
            GithubStub.SERVER.verify(1, getRequestedFor(urlEqualTo(PATH)));
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, retry-after 6s: {1} wait(s)")
    @CsvSource({"5, 0", "10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(429).withHeader("retry-after", "6")));
        GithubAccountConfig config = GithubStub.token();
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));

        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GithubRateLimitedException.class);

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(sleeper.waits).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        GithubStub.SERVER.verify(expectedWaits + 1, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void aPersistentRateLimitStopsAfterMaxRetries() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(429).withHeader("retry-after", "1")));
        GithubAccountConfig config = GithubStub.token();
        config.setMaxRetries(2);

        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GithubRateLimitedException.class);
        GithubStub.SERVER.verify(3, getRequestedFor(urlEqualTo(PATH)));
        assertThat(sleeper.waits).hasSize(2);
    }

    @Test
    void retriesCanBeTurnedOff() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(429).withHeader("retry-after", "1")));
        GithubAccountConfig config = GithubStub.token();
        config.setMaxRetries(0);

        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GithubRateLimitedException.class);
        GithubStub.SERVER.verify(1, getRequestedFor(urlEqualTo(PATH)));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aPermissionDeniedIsNotMistakenForARateLimit() {
        GithubStub.SERVER.stubFor(get(urlEqualTo(PATH))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("x-ratelimit-remaining", "4999")
                        .withBody("{\"message\":\"Resource not accessible by integration\"}")));

        assertThatThrownBy(() -> client().get(PATH, Map.of())).isInstanceOfSatisfying(GithubApiException.class, e -> {
            assertThat(e).isNotInstanceOf(GithubRateLimitedException.class);
            assertThat(e.errorKind()).isEqualTo("FORBIDDEN");
            assertThat(e.getMessage()).contains("Resource not accessible by integration");
        });
        GithubStub.SERVER.verify(1, getRequestedFor(urlEqualTo(PATH)));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aRateLimitedPostIsRetriedBecauseGithubRejectedItUnexecuted() {
        GithubStub.SERVER.stubFor(post(urlEqualTo("/repos/acme/platform/issues"))
                .inScenario("post")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("retry-after", "1"))
                .willSetStateTo("second"));
        GithubStub.SERVER.stubFor(post(urlEqualTo("/repos/acme/platform/issues"))
                .inScenario("post")
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(201).withBody("{\"number\":1}")));

        assertThat(client().post("/repos/acme/platform/issues", Map.of("title", "t"))
                        .status())
                .isEqualTo(201);
        GithubStub.SERVER.verify(2, postRequestedFor(urlEqualTo("/repos/acme/platform/issues")));
    }

    // --- transient failures -----------------------------------------------------------------------

    @Test
    void aGetIsRetriedOnTransientServerErrorsWithDoublingWaits() {
        sequence(
                "transient",
                aResponse().withStatus(502),
                aResponse().withStatus(503),
                aResponse().withStatus(200).withBody("{\"number\":7}"));
        assertThat(client().get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(sleeper.waits).containsExactly(Duration.ofMillis(5), Duration.ofMillis(10));
    }

    @Test
    void aPostIsNeverRetriedOnAServerErrorBecauseItMayHaveBeenExecuted() {
        GithubStub.SERVER.stubFor(post(urlEqualTo("/repos/acme/platform/issues"))
                .willReturn(aResponse().withStatus(502)));
        assertThatThrownBy(() -> client().post("/repos/acme/platform/issues", Map.of("title", "t")))
                .isInstanceOfSatisfying(
                        GithubApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(502));
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo("/repos/acme/platform/issues")));
        assertThat(sleeper.waits).isEmpty();
    }

    @Test
    void aPostIsNeverRetriedAfterAnIoFailure() {
        GithubStub.SERVER.stubFor(post(urlEqualTo("/repos/acme/platform/issues"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThatThrownBy(() -> client().post("/repos/acme/platform/issues", Map.of("title", "t")))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("Cannot call GitHub account 'primary'")
                .hasMessageNotContaining(GithubStub.TOKEN);
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo("/repos/acme/platform/issues")));
    }

    @Test
    void aGetIsRetriedAfterAnIoFailureAndThenFailsLoudly() {
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        GithubAccountConfig config = GithubStub.token();
        config.setMaxRetries(1);
        assertThatThrownBy(() -> client(config).get(PATH, Map.of())).isInstanceOf(GithubException.class);
        // the JDK client itself repeats an idempotent request once after a reset connection
        assertThat(GithubStub.SERVER.findAll(getRequestedFor(urlEqualTo(PATH)))).hasSizeGreaterThanOrEqualTo(2);
        assertThat(sleeper.waits).hasSize(1);
    }

    @Test
    void aResponseAboveTheCapFailsLoudly() {
        String big = "x".repeat((int) HttpCaller.MAX_BODY_BYTES + 1);
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody(big)));
        assertThatThrownBy(() -> client().get(PATH, Map.of()))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("larger than the allowed");
    }

    @Test
    void anEmptyBodyWhereDataIsRequiredFailsLoudly() {
        GithubStub.SERVER.stubFor(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(204)));
        GithubClient.Response response = client().get(PATH, Map.of());
        assertThatThrownBy(() -> response.object("github-issue-create: the created issue"))
                .hasMessageContaining("without a body");
        assertThatThrownBy(() -> response.array("labels")).hasMessageContaining("without a body");
    }

    @Test
    void retryAfterAndResetHeadersAreParsedStrictly() {
        var headers = java.net.http.HttpHeaders.of(
                Map.of("retry-after", java.util.List.of("abc"), "x-ratelimit-reset", java.util.List.of("soon")),
                (a, b) -> true);
        assertThat(HttpCaller.retryAfter(headers)).isNull();
        assertThat(HttpCaller.reset(headers)).isNull();
        var negative = java.net.http.HttpHeaders.of(Map.of("retry-after", java.util.List.of("-5")), (a, b) -> true);
        assertThat(HttpCaller.retryAfter(negative)).isNull();
    }

    // --- deadlines ---------------------------------------------------------------------------------

    private GithubClient stalledClient(StallingServer server, int maxRetries) {
        GithubAccountConfig config = GithubStub.token();
        config.setBaseUrl(server.url());
        config.setRequestTimeout(Duration.ofMillis(500));
        config.setMaxRetries(maxRetries);
        return client(config);
    }

    @Test
    void aServerThatSendsHeadersAndStallsTheBodyIsCutOffAtTheRequestTimeout() throws Exception {
        try (StallingServer server = new StallingServer(true)) {
            GithubClient client = stalledClient(server, 0);
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.get(PATH, Map.of()))
                    .isInstanceOf(GithubException.class)
                    .hasMessageContaining("Cannot call GitHub account 'primary'")
                    .hasMessageContaining("HttpTimeoutException")
                    .hasMessageNotContaining(GithubStub.TOKEN);

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(server.requests()).isEqualTo(1);
        }
    }

    @Test
    void aServerThatNeverAnswersIsCutOffAtTheRequestTimeoutAndAGetIsRetried() throws Exception {
        try (StallingServer server = new StallingServer(false)) {
            GithubClient client = stalledClient(server, 1);
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.get(PATH, Map.of()))
                    .isInstanceOf(GithubException.class)
                    .hasMessageContaining("HttpTimeoutException");

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            assertThat(server.requests()).isEqualTo(2);
            assertThat(sleeper.waits).hasSize(1);
        }
    }

    @Test
    void aPostThatTimesOutIsNeverRepeatedBecauseItMayHaveBeenExecuted() throws Exception {
        try (StallingServer server = new StallingServer(false)) {
            GithubClient client = stalledClient(server, 3);

            assertThatThrownBy(() -> client.post("/repos/acme/platform/issues", Map.of("title", "t")))
                    .isInstanceOf(GithubException.class)
                    .hasMessageContaining("HttpTimeoutException");

            assertThat(server.requests()).isEqualTo(1);
            assertThat(sleeper.waits).isEmpty();
        }
    }

    @Test
    void theConfigurationIsASnapshotThatLaterChangesDoNotReach() {
        GithubAccountConfig config = GithubStub.token();
        GithubClient client = client(config);
        ok();

        config.setRequestTimeout(null);
        config.setApiVersion(null);
        config.setDefaultRepo("other");
        config.setToken("changed");

        assertThat(client.get(PATH, Map.of()).status()).isEqualTo(200);
        assertThat(client.defaultRepo()).isEqualTo("platform");
        assertThat(client.requestTimeout()).isEqualTo(Duration.ofSeconds(30));
        GithubStub.SERVER.verify(getRequestedFor(urlEqualTo(PATH))
                .withHeader("Authorization", equalTo("Bearer " + GithubStub.TOKEN))
                .withHeader("X-GitHub-Api-Version", equalTo("2022-11-28")));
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
