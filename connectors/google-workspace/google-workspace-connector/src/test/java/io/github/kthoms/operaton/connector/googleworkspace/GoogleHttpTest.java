/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Token handling, retries and error mapping of the HTTP layer, against WireMock. Payloads follow
 * the API references: Sheets
 * https://developers.google.com/sheets/api/reference/rest/v4/spreadsheets.values/get, the Drive
 * error format https://developers.google.com/drive/api/guides/handle-errors and the OAuth token
 * endpoint https://developers.google.com/identity/protocols/oauth2/service-account#httprest
 */
class GoogleHttpTest {

    private static final String VALUES = "/v4/spreadsheets/SHEET1/values/Sheet1!A1:B2";
    private static final String READ_BODY =
            "{\"range\":\"Sheet1!A1:B2\",\"majorDimension\":\"ROWS\",\"values\":[[\"Item\",\"Cost\"],[\"Wheel\",\"$20.50\"]]}";
    private static final String SHEETS_APPEND = "/v4/spreadsheets/SHEET1/values/Sheet1!A1:append";
    private static final String RATE_LIMIT =
            "{\"error\":{\"errors\":[{\"domain\":\"usageLimits\",\"reason\":\"userRateLimitExceeded\",\"message\":\"User Rate Limit Exceeded.\"}],\"code\":403,\"message\":\"User Rate Limit Exceeded.\"}}";

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private final Fixture.RecordingSleeper sleeper = new Fixture.RecordingSleeper();
    private final Fixture.MovableClock clock = new Fixture.MovableClock();

    private GoogleWorkspaceClient client(GoogleAccountConfig config) {
        return Fixture.client(config, sleeper, clock);
    }

    private static Map<String, Object> read() {
        return Fixture.params("operation", "sheets.read", "spreadsheetId", "SHEET1", "range", "Sheet1!A1:B2");
    }

    private static Map<String, Object> append() {
        return Fixture.params(
                "operation", "sheets.append", "spreadsheetId", "SHEET1", "range", "Sheet1!A1", "values", "[[\"a\"]]");
    }

    private static void ok(String path, String body) {
        wm.stubFor(get(urlPathEqualTo(path))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    @Test
    void exchangesASignedAssertionForATokenAndSendsItAsBearer() throws Exception {
        Fixture.stubToken(wm);
        ok(VALUES, READ_BODY);
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setSubject("alice@example.com");

        client(config).execute(read(), true);

        wm.verify(getRequestedFor(urlPathEqualTo(VALUES))
                .withHeader("Authorization", equalTo("Bearer " + Fixture.ACCESS_TOKEN)));
        var tokenRequest =
                wm.findAll(postRequestedFor(urlPathEqualTo("/token"))).get(0);
        assertThat(tokenRequest.getHeader("Content-Type")).isEqualTo("application/x-www-form-urlencoded");
        Map<String, String> form = new java.util.LinkedHashMap<>();
        for (String pair : tokenRequest.getBodyAsString().split("&")) {
            String[] kv = pair.split("=", 2);
            form.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        assertThat(form).containsEntry("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
        String[] jwt = form.get("assertion").split("\\.");
        Map<String, Object> claims =
                Json.readObject(new String(Base64.getUrlDecoder().decode(jwt[1]), StandardCharsets.UTF_8));
        assertThat(claims)
                .containsEntry("iss", Fixture.CLIENT_EMAIL)
                .containsEntry("sub", "alice@example.com")
                .containsEntry("aud", wm.baseUrl() + "/token");
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(Fixture.KEY_PAIR.getPublic());
        verifier.update((jwt[0] + "." + jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(jwt[2]))).isTrue();
    }

    @Test
    void cachesTheTokenUntilShortlyBeforeItExpires() {
        Fixture.stubToken(wm);
        ok(VALUES, READ_BODY);
        GoogleWorkspaceClient client = client(Fixture.account(wm.baseUrl()));

        client.execute(read(), true);
        clock.advance(Duration.ofSeconds(3500)); // expires_in 3599, refreshed 60 s early: still valid
        client.execute(read(), true);
        wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));

        clock.advance(Duration.ofSeconds(60));
        client.execute(read(), true);
        wm.verify(2, postRequestedFor(urlPathEqualTo("/token")));
        wm.verify(3, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @Test
    void anUnauthorizedAnswerDiscardsTheTokenAndRetriesOnceWithAFreshOne() {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("401")
                .whenScenarioStateIs(STARTED)
                .willReturn(
                        aResponse()
                                .withStatus(401)
                                .withBody(
                                        "{\"error\":{\"code\":401,\"message\":\"Invalid Credentials\",\"status\":\"UNAUTHENTICATED\"}}"))
                .willSetStateTo("fresh"));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("401")
                .whenScenarioStateIs("fresh")
                .willReturn(aResponse().withBody(READ_BODY)));

        Map<String, Object> result = client(Fixture.account(wm.baseUrl())).execute(read(), true);

        assertThat(result).containsEntry("rowCount", 2);
        wm.verify(2, postRequestedFor(urlPathEqualTo("/token")));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aSecondUnauthorizedAnswerFailsTheCall() {
        Fixture.stubToken(wm);
        wm.stubFor(
                get(urlPathEqualTo(VALUES))
                        .willReturn(
                                aResponse()
                                        .withStatus(401)
                                        .withBody(
                                                "{\"error\":{\"code\":401,\"message\":\"Invalid Credentials\",\"status\":\"UNAUTHENTICATED\"}}")));

        assertThatThrownBy(() -> client(Fixture.account(wm.baseUrl())).execute(read(), true))
                .isInstanceOfSatisfying(GoogleApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(401);
                    assertThat(e.getGoogleStatus()).isEqualTo("UNAUTHENTICATED");
                })
                .hasMessageNotContaining(Fixture.ACCESS_TOKEN);
        wm.verify(2, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @Test
    void aRejectedAssertionFailsWithGooglesErrorAndNoKeyMaterial() {
        wm.stubFor(post("/token")
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"error\":\"invalid_grant\",\"error_description\":\"Invalid JWT Signature.\"}")));

        assertThatThrownBy(() -> client(Fixture.account(wm.baseUrl())).execute(read(), true))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot obtain an access token from the Google token endpoint for account 'main'")
                .hasMessageNotContaining(Fixture.CLIENT_EMAIL)
                .hasMessageContaining("HTTP 400 invalid_grant")
                .hasMessageNotContaining("Invalid JWT Signature")
                .hasMessageNotContaining("BEGIN PRIVATE KEY");
        wm.verify(1, postRequestedFor(urlPathEqualTo("/token")));
    }

    @Test
    void theTokenEndpointIsRetriedOnServerErrors() {
        wm.stubFor(post("/token")
                .inScenario("token")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("up"));
        wm.stubFor(post("/token")
                .inScenario("token")
                .whenScenarioStateIs("up")
                .willReturn(aResponse()
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}")));
        ok(VALUES, READ_BODY);

        client(Fixture.account(wm.baseUrl())).execute(read(), true);

        wm.verify(2, postRequestedFor(urlPathEqualTo("/token")));
        assertThat(sleeper.waits()).hasSize(1);
    }

    @Test
    void retriesRateLimitsWithBoundedExponentialBackoffAndSucceeds() {
        Fixture.stubToken(wm);
        StubMapping limited = wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("limit")
                .whenScenarioStateIs(STARTED)
                .willReturn(
                        aResponse()
                                .withStatus(429)
                                .withBody(
                                        "{\"error\":{\"code\":429,\"message\":\"Quota exceeded\",\"status\":\"RESOURCE_EXHAUSTED\"}}"))
                .willSetStateTo("two"));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("limit")
                .whenScenarioStateIs("two")
                .willReturn(aResponse().withStatus(429))
                .willSetStateTo("three"));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("limit")
                .whenScenarioStateIs("three")
                .willReturn(aResponse().withBody(READ_BODY)));
        assertThat(limited).isNotNull();
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRetryDelay(Duration.ofMillis(100));

        Map<String, Object> result = client(config).execute(read(), true);

        assertThat(result).containsEntry("ok", true);
        wm.verify(3, getRequestedFor(urlPathEqualTo(VALUES)));
        // 100 ms, then 200 ms, each plus at most 25 % jitter
        assertThat(sleeper.waits()).hasSize(2);
        assertThat(sleeper.waits().get(0)).isBetween(Duration.ofMillis(100), Duration.ofMillis(125));
        assertThat(sleeper.waits().get(1)).isBetween(Duration.ofMillis(200), Duration.ofMillis(250));
    }

    @Test
    void theBackoffNeverExceedsMaxRetryWait() {
        Fixture.stubToken(wm);
        ok(VALUES, READ_BODY);
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRetryDelay(Duration.ofSeconds(4));
        config.setMaxRetryWait(Duration.ofSeconds(5));
        GoogleHttp http = new GoogleHttp(
                "main", config, ServiceAccountKey.parse(config.getServiceAccountKeyJson(), null), sleeper, clock);

        for (int retry = 0; retry < 40; retry++) {
            assertThat(http.backoff(retry)).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(5));
        }
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("boundary")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", Integer.toString(retryAfter)))
                .willSetStateTo("ok"));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("boundary")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody(READ_BODY)));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl()); // max-retry-wait 5s

        if (waitedOut) {
            client(config).execute(read(), true);
            assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client(config).execute(read(), true))
                    .isInstanceOf(GoogleApiException.class)
                    .hasMessageContaining("more than max-retry-wait PT5S");
            assertThat(sleeper.waits()).isEmpty();
            wm.verify(1, getRequestedFor(urlPathEqualTo(VALUES)));
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, Retry-After 6s: {1} wait(s)")
    @CsvSource({"10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6")));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));

        assertThatThrownBy(() -> client(config).execute(read(), true))
                .isInstanceOf(GoogleApiException.class)
                .hasMessageContaining("max-call-duration");

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(sleeper.waits()).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        wm.verify(expectedWaits + 1, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @ParameterizedTest(name = "max-call-duration {0}s, token endpoint 503: {1} wait(s)")
    @CsvSource({"5, 0", "13, 1", "19, 2"})
    void theTokenRequestIsBoundedByMaxCallDurationToo(int maxCallSeconds, int expectedWaits) {
        wm.stubFor(post("/token").willReturn(aResponse().withStatus(503).withHeader("Retry-After", "6")));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));

        assertThatThrownBy(() -> client(config).execute(read(), true))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot obtain an access token");

        assertThat(sleeper.waits()).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        wm.verify(expectedWaits + 1, postRequestedFor(urlPathEqualTo("/token")));
    }

    @Test
    void theTokenRequestSharesTheMaxCallDurationOfTheCall() {
        // the token request answers 503 once (Retry-After 6 s), then succeeds; the API request is limited as well.
        // The call has 12 s and request-timeout is 5 s: after the 6 s spent on the token no further wait fits
        wm.stubFor(post("/token")
                .inScenario("token")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "6"))
                .willSetStateTo("up"));
        wm.stubFor(post("/token")
                .inScenario("token")
                .whenScenarioStateIs("up")
                .willReturn(aResponse()
                        .withBody("{\"access_token\":\"" + Fixture.ACCESS_TOKEN
                                + "\",\"expires_in\":3599,\"token_type\":\"Bearer\"}")));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6")));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(13));

        assertThatThrownBy(() -> client(config).execute(read(), true))
                .isInstanceOf(GoogleApiException.class)
                .hasMessageContaining("max-call-duration");

        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(6)); // the token's wait only
        wm.verify(1, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @Test
    void aRateLimit403IsRetriedLikeA429() {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("rate403")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(403).withBody(RATE_LIMIT))
                .willSetStateTo("ok"));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("rate403")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody(READ_BODY)));

        client(Fixture.account(wm.baseUrl())).execute(read(), true);

        wm.verify(2, getRequestedFor(urlPathEqualTo(VALUES)));
        assertThat(sleeper.waits()).hasSize(1);
    }

    @Test
    void retryAfterIsHonouredExactlyAndAnExcessiveOneFailsAtOnce() {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("after")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "2"))
                .willSetStateTo("ok"));
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .inScenario("after")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody(READ_BODY)));

        client(Fixture.account(wm.baseUrl())).execute(read(), true);
        assertThat(sleeper.waits()).containsExactly(Duration.ofSeconds(2));

        wm.resetAll();
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));
        assertThatThrownBy(() -> client(Fixture.account(wm.baseUrl())).execute(read(), true))
                .isInstanceOf(GoogleApiException.class)
                .hasMessageContaining("asks to wait PT1H, more than max-retry-wait PT5S");
        wm.verify(1, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @Test
    void givesUpAfterMaxRetriesWithTheLastError() {
        Fixture.stubToken(wm);
        wm.stubFor(
                get(urlPathEqualTo(VALUES))
                        .willReturn(
                                aResponse()
                                        .withStatus(503)
                                        .withBody(
                                                "{\"error\":{\"code\":503,\"message\":\"The service is currently unavailable.\",\"status\":\"UNAVAILABLE\"}}")));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setMaxRetries(2);

        assertThatThrownBy(() -> client(config).execute(read(), true))
                .isInstanceOfSatisfying(
                        GoogleApiException.class, e -> assertThat(e.getStatus()).isEqualTo(503))
                .hasMessageContaining("HTTP 503 (UNAVAILABLE)")
                .hasMessageNotContaining("currently unavailable")
                .hasMessageContaining("still failing after 2 retries");
        wm.verify(3, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @Test
    void maxRetriesZeroDisablesRetries() {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES)).willReturn(aResponse().withStatus(429)));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setMaxRetries(0);

        assertThatThrownBy(() -> client(config).execute(read(), true))
                .hasMessageContaining("still failing after 0 retries");
        wm.verify(1, getRequestedFor(urlPathEqualTo(VALUES)));
    }

    @Test
    void aServerErrorIsNotRetriedForAnOperationThatIsNotIdempotent() {
        Fixture.stubToken(wm);
        wm.stubFor(post(urlPathEqualTo(SHEETS_APPEND)).willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> client(Fixture.account(wm.baseUrl())).execute(append(), true))
                .isInstanceOfSatisfying(
                        GoogleApiException.class, e -> assertThat(e.getStatus()).isEqualTo(500))
                .hasMessageNotContaining("still failing");
        wm.verify(1, postRequestedFor(urlPathEqualTo(SHEETS_APPEND)));
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aServerErrorIsRetriedForANonIdempotentOperationWhenConfigured() {
        Fixture.stubToken(wm);
        wm.stubFor(post(urlPathEqualTo(SHEETS_APPEND))
                .inScenario("unsafe")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(500))
                .willSetStateTo("ok"));
        wm.stubFor(post(urlPathEqualTo(SHEETS_APPEND))
                .inScenario("unsafe")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"updates\":{\"updatedRange\":\"Sheet1!A2\",\"updatedRows\":1}}")));
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setRetryUnsafeOperations(true);

        Map<String, Object> result = client(config).execute(append(), true);

        assertThat(result).containsEntry("updatedRange", "Sheet1!A2");
        wm.verify(2, postRequestedFor(urlPathEqualTo(SHEETS_APPEND)));
    }

    @Test
    void aRateLimitIsRetriedEvenForANonIdempotentOperation() {
        Fixture.stubToken(wm);
        wm.stubFor(post(urlPathEqualTo(SHEETS_APPEND))
                .inScenario("limit-append")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429))
                .willSetStateTo("ok"));
        wm.stubFor(post(urlPathEqualTo(SHEETS_APPEND))
                .inScenario("limit-append")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse().withBody("{\"updates\":{\"updatedRows\":1}}")));

        client(Fixture.account(wm.baseUrl())).execute(append(), true);

        wm.verify(2, postRequestedFor(urlPathEqualTo(SHEETS_APPEND)));
    }

    @Test
    void mapsGoogleErrorsWithStatusReasonAndMessage() {
        Fixture.stubToken(wm);
        wm.stubFor(
                get(urlPathEqualTo(VALUES))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"error\":{\"code\":404,\"message\":\"Requested entity was not found.\",\"status\":\"NOT_FOUND\"}}")));

        assertThatThrownBy(() -> client(Fixture.account(wm.baseUrl())).execute(read(), true))
                .isInstanceOfSatisfying(GoogleApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getGoogleStatus()).isEqualTo("NOT_FOUND");
                    assertThat(e.isNotFound()).isTrue();
                    assertThat(e.isPermissionDenied()).isFalse();
                    assertThat(e.isRateLimit()).isFalse();
                })
                .hasMessageContaining("GET /v4/spreadsheets/SHEET1/values/...")
                .hasMessageContaining("HTTP 404 (NOT_FOUND)")
                .hasMessageNotContaining("Requested entity")
                .hasMessageNotContaining("Sheet1");
        assertThat(sleeper.waits()).isEmpty();
    }

    @Test
    void aNonJsonErrorBodyIsNeverEchoed() {
        Fixture.stubToken(wm);
        wm.stubFor(get(urlPathEqualTo(VALUES))
                .willReturn(aResponse().withStatus(400).withBody("x".repeat(1000))));

        assertThatThrownBy(() -> client(Fixture.account(wm.baseUrl())).execute(read(), true))
                .isInstanceOf(GoogleApiException.class)
                .hasMessageContaining("HTTP 400")
                .hasMessageNotContaining("xxxx");
    }

    @Test
    void aTransportFailureFailsLoudlyWithoutLeakingTheToken() {
        Fixture.stubToken(wm);
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setSheetsBaseUrl("http://localhost:1");

        assertThatThrownBy(() -> client(config).execute(read(), true))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot call Google API call GET /v4/spreadsheets/SHEET1/values/...")
                .hasMessageNotContaining(Fixture.ACCESS_TOKEN);
    }

    @Test
    void theRequestsCarryNoSecretsInTheUrl() {
        Fixture.stubToken(wm);
        ok(VALUES, READ_BODY);

        client(Fixture.account(wm.baseUrl())).execute(read(), true);

        wm.verify(getRequestedFor(urlPathEqualTo(VALUES)).withQueryParam("majorDimension", equalTo("ROWS")));
        assertThat(wm.getAllServeEvents())
                .allSatisfy(event -> assertThat(event.getRequest().getUrl())
                        .doesNotContain(Fixture.ACCESS_TOKEN)
                        .doesNotContain("access_token"));
    }
}
