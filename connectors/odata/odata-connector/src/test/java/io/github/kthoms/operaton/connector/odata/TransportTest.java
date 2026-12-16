/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static io.github.kthoms.operaton.connector.odata.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The transport: the four ways to authenticate, the cached and refreshed OAuth token, the CSRF
 * token and the cookies of SAP Gateway, {@code Retry-After} in both forms, the retry rules per
 * method, the deadlines, redirects and the headers that never contain a secret.
 */
class TransportTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
    }

    String base;
    Fixture.RecordingSleeper sleeper;

    @AfterAll
    static void stop() {
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
        base = "http://localhost:" + SERVER.port();
        sleeper = new Fixture.RecordingSleeper();
    }

    private static Map<String, Object> read() {
        return params("operation", "read", "entitySet", "SalesOrders", "key", 1);
    }

    private static Map<String, Object> create() {
        return params("operation", "create", "entitySet", "SalesOrders", "entity", Map.of("a", 1));
    }

    private static final String ORDER = ROOT_PATH + "/SalesOrders(1)";

    // --- authentication -----------------------------------------------------------------------

    @Test
    void basicAuthenticationSendsTheEncodedCredentials() {
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));

        Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC()).execute(read(), true);

        String expected =
                Base64.getEncoder().encodeToString("integration:s3cr3t-password".getBytes(StandardCharsets.UTF_8));
        SERVER.verify(getRequestedFor(urlEqualTo(ORDER)).withHeader("Authorization", equalTo("Basic " + expected)));
    }

    @Test
    void bearerAuthenticationSendsTheFixedToken() {
        ODataServiceConfig config = Fixture.none(base);
        config.setAuthentication(ODataServiceConfig.AUTH_BEARER);
        config.setToken("static-token-1");
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));

        Fixture.client(config).execute(read(), true);

        SERVER.verify(getRequestedFor(urlEqualTo(ORDER)).withHeader("Authorization", equalTo("Bearer static-token-1")));
    }

    @Test
    void noAuthenticationSendsNoAuthorizationHeaderButTheConfiguredHeaders() {
        ODataServiceConfig config = Fixture.none(base);
        config.setHeaders(Map.of("sap-client", "100"));
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));

        Fixture.client(config).execute(read(), true);

        SERVER.verify(getRequestedFor(urlEqualTo(ORDER))
                .withoutHeader("Authorization")
                .withHeader("sap-client", equalTo("100")));
    }

    @Test
    void oauthRequestsTheTokenOnceAndCachesItUntilItExpires() {
        Fixture.stubToken(SERVER);
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));
        Fixture.MovableClock clock = new Fixture.MovableClock();
        ODataClient client = Fixture.client(Fixture.oauth(base), sleeper, clock);

        client.execute(read(), true);
        client.execute(read(), true);
        SERVER.verify(1, postRequestedFor(urlEqualTo("/oauth/token")));

        clock.advance(Duration.ofSeconds(3600 - 59)); // inside the 60 s safety margin: expired
        client.execute(read(), true);
        SERVER.verify(2, postRequestedFor(urlEqualTo("/oauth/token")));
        SERVER.verify(
                3,
                getRequestedFor(urlEqualTo(ORDER))
                        .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN)));
    }

    @Test
    void oauthSendsTheClientCredentialsGrantWithScopeAndTheSecretInTheBody() {
        Fixture.stubToken(SERVER);
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));

        Fixture.client(Fixture.oauth(base)).execute(read(), true);

        SERVER.verify(
                postRequestedFor(urlEqualTo("/oauth/token"))
                        .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                        .withoutHeader("Authorization")
                        .withRequestBody(
                                equalTo(
                                        "grant_type=client_credentials&scope=sales.read+sales.write&client_id=client-1&client_secret=client-s3cr3t")));
    }

    @Test
    void oauthCanAuthenticateTheClientWithBasicAuthenticationAtTheTokenEndpoint() {
        Fixture.stubToken(SERVER);
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));
        ODataServiceConfig config = Fixture.oauth(base);
        config.setTokenClientAuthentication(ODataServiceConfig.CLIENT_AUTH_BASIC);
        config.setScope(null);

        Fixture.client(config).execute(read(), true);

        String expected = Base64.getEncoder().encodeToString("client-1:client-s3cr3t".getBytes(StandardCharsets.UTF_8));
        SERVER.verify(postRequestedFor(urlEqualTo("/oauth/token"))
                .withHeader("Authorization", equalTo("Basic " + expected))
                .withRequestBody(equalTo("grant_type=client_credentials")));
    }

    @Test
    void oauthRequestsANewTokenOnceAfterAnHttp401() {
        SERVER.stubFor(post("/oauth/token")
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("second")
                .willReturn(json(200, "{\"access_token\":\"old\",\"expires_in\":3600}")));
        SERVER.stubFor(post("/oauth/token")
                .inScenario("token")
                .whenScenarioStateIs("second")
                .willReturn(json(200, "{\"access_token\":\"new\",\"expires_in\":3600}")));
        SERVER.stubFor(get(urlEqualTo(ORDER))
                .withHeader("Authorization", equalTo("Bearer old"))
                .willReturn(json(401, "{}")));
        SERVER.stubFor(get(urlEqualTo(ORDER))
                .withHeader("Authorization", equalTo("Bearer new"))
                .willReturn(json(200, "{\"Id\":1}")));

        Map<String, Object> result = Fixture.client(Fixture.oauth(base)).execute(read(), true);

        assertThat(result.get("status")).isEqualTo(200);
        SERVER.verify(2, postRequestedFor(urlEqualTo("/oauth/token")));
    }

    @Test
    void aSecond401IsAnApiExceptionAndNotRepeated() {
        Fixture.stubToken(SERVER);
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(401, "{}")));

        assertThatThrownBy(() -> Fixture.client(Fixture.oauth(base)).execute(read(), true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(401));
        SERVER.verify(2, getRequestedFor(urlEqualTo(ORDER)));
        SERVER.verify(2, postRequestedFor(urlEqualTo("/oauth/token")));
    }

    @Test
    void aFailedTokenRequestNamesTheOauthErrorCodeAndNeverTheSecretOrTheDescription() {
        SERVER.stubFor(post("/oauth/token")
                .willReturn(json(
                        401, "{\"error\":\"invalid_client\",\"error_description\":\"bad secret client-s3cr3t\"}")));

        assertThatThrownBy(() -> Fixture.client(Fixture.oauth(base)).execute(read(), true))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("Cannot obtain an access token")
                .hasMessageContaining("HTTP 401 (invalid_client)")
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("client-s3cr3t")
                        .doesNotContain("bad secret"));
        SERVER.verify(0, getRequestedFor(urlPathEqualTo(ORDER)));
    }

    @Test
    void aTokenAnswerWithoutAnAccessTokenOrWithAnUnusableLifetimeIsRefused() {
        SERVER.stubFor(post("/oauth/token").willReturn(json(200, "{\"expires_in\":3600}")));
        assertThatThrownBy(() -> Fixture.client(Fixture.oauth(base)).execute(read(), true))
                .hasMessageContaining("without an access_token");

        SERVER.stubFor(post("/oauth/token").willReturn(json(200, "{\"access_token\":\"x\",\"expires_in\":\"soon\"}")));
        assertThatThrownBy(() -> Fixture.client(Fixture.oauth(base)).execute(read(), true))
                .hasMessageContaining("expires_in that is not a number of seconds");

        SERVER.stubFor(post("/oauth/token").willReturn(json(200, "<html/>")));
        assertThatThrownBy(() -> Fixture.client(Fixture.oauth(base)).execute(read(), true))
                .hasMessageContaining("not a JSON object");
    }

    @Test
    void anExpiresInGivenAsTextIsAccepted() {
        SERVER.stubFor(post("/oauth/token").willReturn(json(200, "{\"access_token\":\"t\",\"expires_in\":\"3599\"}")));
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));

        assertThat(Fixture.client(Fixture.oauth(base)).execute(read(), true).get("status"))
                .isEqualTo(200);
    }

    // --- CSRF token and cookies (SAP Gateway) -------------------------------------------------

    @Test
    void aChangeFetchesTheCsrfTokenOnceAndSendsItWithTheSessionCookie() {
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .withHeader("X-CSRF-Token", equalTo("Fetch"))
                .willReturn(json(200, "{\"value\":[]}")
                        .withHeader("x-csrf-token", "tok-1")
                        .withHeader("Set-Cookie", "SAP_SESSIONID=s1; Path=/")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders")).willReturn(json(201, "{\"Id\":1}")));
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{\"Id\":1}")));
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);
        ODataClient client = Fixture.client(config);

        client.execute(read(), true);
        client.execute(create(), true);
        client.execute(create(), true);

        SERVER.verify(1, getRequestedFor(urlEqualTo(ROOT_PATH)).withHeader("X-CSRF-Token", equalTo("Fetch")));
        SERVER.verify(
                2,
                postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                        .withHeader("X-CSRF-Token", equalTo("tok-1"))
                        .withHeader("Cookie", containing("SAP_SESSIONID=s1")));
        SERVER.verify(getRequestedFor(urlEqualTo(ORDER)).withoutHeader("X-CSRF-Token"));
    }

    @Test
    void aStaleCsrfTokenIsFetchedAgainOnceAfterAnHttp403Required() {
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .inScenario("csrf")
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("second")
                .willReturn(json(200, "{}").withHeader("x-csrf-token", "old")));
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH))
                .inScenario("csrf")
                .whenScenarioStateIs("second")
                .willReturn(json(200, "{}").withHeader("x-csrf-token", "new")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .withHeader("X-CSRF-Token", equalTo("old"))
                .willReturn(json(403, "{}").withHeader("x-csrf-token", "Required")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .withHeader("X-CSRF-Token", equalTo("new"))
                .willReturn(json(201, "{\"Id\":1}")));
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);

        assertThat(Fixture.client(config).execute(create(), true).get("status")).isEqualTo(201);
        SERVER.verify(2, getRequestedFor(urlEqualTo(ROOT_PATH)));
        SERVER.verify(2, postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    @Test
    void aServiceWithoutACsrfTokenFailsLoudlyWhenProtectionIsOn() {
        SERVER.stubFor(get(urlEqualTo(ROOT_PATH)).willReturn(json(200, "{}")));
        ODataServiceConfig config = Fixture.basic(base);
        config.setCsrfProtection(true);

        assertThatThrownBy(() -> Fixture.client(config).execute(create(), true))
                .hasMessageContaining("without an x-csrf-token header")
                .hasMessageContaining("csrf-protection");
        SERVER.verify(0, postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    @Test
    void aForbiddenWithoutCsrfProtectionOrWithoutTheRequiredHeaderIsNotRetried() {
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders")).willReturn(json(403, "{}")));

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base)).execute(create(), true))
                .isInstanceOfSatisfying(
                        ODataApiException.class, e -> assertThat(e.errorKind()).isEqualTo("FORBIDDEN"));
        SERVER.verify(1, postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    // --- retries ------------------------------------------------------------------------------

    private void stubSequence(String path, int failures, int failureStatus, String retryAfter) {
        for (int i = 0; i < failures; i++) {
            var response = json(failureStatus, "{}");
            if (retryAfter != null) {
                response = response.withHeader("Retry-After", retryAfter);
            }
            SERVER.stubFor(get(urlEqualTo(path))
                    .inScenario("seq")
                    .whenScenarioStateIs(i == 0 ? Scenario.STARTED : "f" + i)
                    .willSetStateTo("f" + (i + 1))
                    .willReturn(response));
        }
        SERVER.stubFor(get(urlEqualTo(path))
                .inScenario("seq")
                .whenScenarioStateIs("f" + failures)
                .willReturn(json(200, "{\"Id\":1}")));
    }

    @Test
    void anHttp429IsRetriedAfterTheRetryAfterSecondsForEveryMethod() {
        stubSequence(ORDER, 2, 429, "2");

        Map<String, Object> result =
                Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC()).execute(read(), true);

        assertThat(result.get("status")).isEqualTo(200);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(2));

        SERVER.resetAll();
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .inScenario("post")
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("done")
                .willReturn(json(429, "{}").withHeader("Retry-After", "1")));
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders"))
                .inScenario("post")
                .whenScenarioStateIs("done")
                .willReturn(json(201, "{\"Id\":1}")));
        assertThat(Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC())
                        .execute(create(), true)
                        .get("status"))
                .isEqualTo(201);
    }

    @Test
    void retryAfterAsAnHttpDateIsHonoured() {
        Fixture.MovableClock clock = new Fixture.MovableClock();
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.ofInstant(clock.instant().plusSeconds(3), ZoneOffset.UTC));
        stubSequence(ORDER, 1, 429, date);

        Fixture.client(Fixture.basic(base), sleeper, clock).execute(read(), true);

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void withoutRetryAfterTheWaitDoublesFromTheRetryDelayUpToTheMaximum() {
        stubSequence(ORDER, 3, 503, null);
        ODataServiceConfig config = Fixture.basic(base);
        config.setRetryDelay(Duration.ofMillis(100));
        config.setMaxRetryWait(Duration.ofMillis(300));

        Fixture.client(config, sleeper, Clock.systemUTC()).execute(read(), true);

        assertThat(sleeper.waits())
                .containsExactly(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(300));
    }

    @Test
    void anUnparseableRetryAfterFallsBackToTheBackoff() {
        stubSequence(ORDER, 1, 429, "soon");
        Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC()).execute(read(), true);
        assertThat(sleeper.waits()).containsExactly(Duration.ofMillis(10));
    }

    @Test
    void aRetryAfterLongerThanMaxRetryWaitFailsAtOnce() {
        stubSequence(ORDER, 1, 429, "3600");

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC())
                        .execute(read(), true))
                .isInstanceOfSatisfying(ODataApiException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(429);
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofHours(1));
                    assertThat(e.getMessage()).contains("more than max-retry-wait");
                });
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void retriesAreBoundedByMaxRetries() {
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(429, "{}")));

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC())
                        .execute(read(), true))
                .hasMessageContaining("still failing after 3 retries");
        SERVER.verify(4, getRequestedFor(urlEqualTo(ORDER)));
    }

    @Test
    void aGetIsRetriedAfter502503504ButAPostIsNot() {
        stubSequence(ORDER, 1, 502, null);
        Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC()).execute(read(), true);
        SERVER.verify(2, getRequestedFor(urlEqualTo(ORDER)));

        SERVER.resetAll();
        SERVER.stubFor(post(urlEqualTo(ROOT_PATH + "/SalesOrders")).willReturn(json(504, "{}")));
        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC())
                        .execute(create(), true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(504));
        SERVER.verify(1, postRequestedFor(urlEqualTo(ROOT_PATH + "/SalesOrders")));
    }

    @Test
    void anHttp500IsNeverRetried() {
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(500, "{\"error\":{\"code\":\"Boom\"}}")));

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base), sleeper, Clock.systemUTC())
                        .execute(read(), true))
                .hasMessageContaining("HTTP 500 (error code Boom)");
        SERVER.verify(1, getRequestedFor(urlEqualTo(ORDER)));
    }

    // --- deadlines, redirects, size -----------------------------------------------------------

    @Test
    void aStalledAnswerEndsAtTheRequestTimeout() {
        ODataServiceConfig config = Fixture.basic(base);
        config.setRequestTimeout(Duration.ofMillis(300));
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, "{}").withFixedDelay(3000)));

        assertThatThrownBy(() -> Fixture.client(config).execute(read(), true))
                .hasMessageContaining("did not complete within request-timeout");
    }

    @Test
    void aWaitThatDoesNotFitIntoTheMaxCallDurationFailsInsteadOfWaiting() {
        stubSequence(ORDER, 1, 429, "5");
        ODataServiceConfig config = Fixture.basic(base);
        config.setRequestTimeout(Duration.ofSeconds(1));
        config.setMaxCallDuration(Duration.ofSeconds(2));

        assertThatThrownBy(
                        () -> Fixture.client(config, sleeper, Clock.systemUTC()).execute(read(), true))
                .hasMessageContaining("does not fit into the max-call-duration");
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aRedirectIsNotFollowedAndCarriesNoCredentialsAnywhere() {
        SERVER.stubFor(get(urlEqualTo(ORDER))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "http://evil.example/")));

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base)).execute(read(), true))
                .isInstanceOfSatisfying(
                        ODataApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(302));
        SERVER.verify(1, getRequestedFor(urlEqualTo(ORDER)));
    }

    @Test
    void anAnswerOverTheSizeLimitIsRefusedNotTruncated() {
        String big = "{\"Id\":\"" + "x".repeat(17 * 1024 * 1024) + "\"}";
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(200, big)));

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base)).execute(read(), true))
                .hasMessageContaining("answered with more than");
    }

    @Test
    void aConnectionFailureNamesTheCauseTypeNotTheUrl() {
        ODataServiceConfig config = Fixture.basic("http://localhost:1");
        config.setConnectTimeout(Duration.ofSeconds(2));

        assertThatThrownBy(() -> Fixture.client(config).execute(read(), true))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("Cannot call OData service 'erp': read SalesOrders")
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain("localhost:1").doesNotContain("integration"));
    }

    @Test
    void theRequestNeverLeavesTheOriginOfTheServiceRoot() {
        // the URL is built from the service root, so only a bug could leave the origin; the HTTP layer refuses it
        // anyway
        ODataServiceConfig config = Fixture.basic(base);
        ODataHttp http = new ODataHttp("erp", config, sleeper, Clock.systemUTC());

        assertThat(http.isSameOrigin(java.net.URI.create(base + "/x"))).isTrue();
        assertThat(http.isSameOrigin(java.net.URI.create("http://localhost:" + (SERVER.port() + 1) + "/x")))
                .isFalse();
        assertThat(http.isSameOrigin(java.net.URI.create("https://localhost:" + SERVER.port() + "/x")))
                .isFalse();
        assertThat(http.isSameOrigin(java.net.URI.create("http://user@localhost:" + SERVER.port() + "/x")))
                .isFalse();
        assertThat(http.isSameOrigin(java.net.URI.create("/relative"))).isFalse();
        assertThatThrownBy(() -> http.call(
                        "GET",
                        java.net.URI.create("http://evil.example/x"),
                        "read",
                        null,
                        Map.of(),
                        true,
                        System.nanoTime() + 1_000_000_000L))
                .hasMessageContaining("refusing a URL outside the origin");
    }

    @Test
    void theAuthorizationHeaderIsNeverPartOfAnExceptionMessage() {
        SERVER.stubFor(get(urlEqualTo(ORDER)).willReturn(json(400, "{\"error\":{\"code\":\"Bad\"}}")));

        assertThatThrownBy(() -> Fixture.client(Fixture.basic(base)).execute(read(), true))
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("s3cr3t-password")
                        .doesNotContain("integration")
                        .doesNotContain(Base64.getEncoder()
                                .encodeToString("integration:s3cr3t-password".getBytes(StandardCharsets.UTF_8))));
        SERVER.verify(getRequestedFor(urlEqualTo(ORDER)).withHeader("Authorization", matching("Basic .+")));
        SERVER.verify(0, getRequestedFor(urlEqualTo(ORDER)).withHeader("Authorization", absent()));
    }
}
