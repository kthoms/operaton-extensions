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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.github.internal.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * GitHub App authentication: the signed JWT, the installation token request, its caching and renewal.
 * https://docs.github.com/en/rest/apps/apps#create-an-installation-access-token-for-an-app
 */
class AppAuthTest {

    static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    static final String TOKEN_PATH = "/app/installations/987/access_tokens";
    static final String API = "/repos/acme/platform/issues/7";

    private final MutableClock clock = new MutableClock(NOW);

    @BeforeEach
    void reset() {
        GithubStub.reset();
    }

    private GithubClient client() {
        return new GithubClient("app", GithubStub.app(), new RecordingSleeper(), clock);
    }

    private static void stubInstallationToken(String token, String expiresAt) {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"token\":\"" + token + "\",\"expires_at\":\"" + expiresAt + "\"}")));
    }

    private static void stubApi(String token) {
        GithubStub.SERVER.stubFor(get(urlEqualTo(API))
                .withHeader("Authorization", equalTo("Bearer " + token))
                .willReturn(aResponse().withStatus(200).withBody("{\"number\":7}")));
    }

    @Test
    void theInstallationTokenRequestSharesTheMaxCallDurationOfTheCall() {
        // the token request is limited once (Retry-After 6 s), then the API call is limited as well: the call
        // has 12 s, request-timeout is 5 s, so after the 6 s spent on the token the API call may not wait again
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("retry-after", "6"))
                .willSetStateTo("ok"));
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"token\":\"ghs_t\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        GithubStub.SERVER.stubFor(
                get(urlEqualTo(API)).willReturn(aResponse().withStatus(429).withHeader("retry-after", "6")));
        RecordingSleeper sleeper = new RecordingSleeper();
        GithubAccountConfig config = GithubStub.app();
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxCallDuration(Duration.ofSeconds(13));
        GithubClient client = new GithubClient("app", config, sleeper, clock);

        assertThatThrownBy(() -> client.get(API, Map.of())).isInstanceOf(GithubRateLimitedException.class);

        assertThat(sleeper.waits).containsExactly(Duration.ofSeconds(6)); // the token's wait only
        GithubStub.SERVER.verify(1, getRequestedFor(urlEqualTo(API)));
    }

    @Test
    void signsAnRs256JwtThatGithubCanVerifyAndUsesTheInstallationToken() throws Exception {
        stubInstallationToken("ghs_installation-one", "2026-12-06T11:00:00Z");
        stubApi("ghs_installation-one");

        assertThat(client().get(API, Map.of()).status()).isEqualTo(200);

        LoggedRequest tokenRequest = GithubStub.SERVER
                .findAll(postRequestedFor(urlEqualTo(TOKEN_PATH)))
                .get(0);
        String bearer = tokenRequest.getHeader("Authorization");
        assertThat(bearer).startsWith("Bearer ");
        String[] parts = bearer.substring("Bearer ".length()).split("\\.");
        assertThat(parts).hasSize(3);
        Base64.Decoder url = Base64.getUrlDecoder();
        Map<String, Object> header = Json.readObject(new String(url.decode(parts[0]), StandardCharsets.UTF_8));
        Map<String, Object> claims = Json.readObject(new String(url.decode(parts[1]), StandardCharsets.UTF_8));
        assertThat(header).containsEntry("alg", "RS256").containsEntry("typ", "JWT");
        assertThat(claims)
                .containsEntry("iss", "12345")
                .containsEntry("iat", NOW.getEpochSecond() - 60)
                .containsEntry("exp", NOW.getEpochSecond() + 540);
        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(GithubStub.APP_KEY.getPublic());
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verify.verify(url.decode(parts[2]))).as("signature").isTrue();
        assertThat(tokenRequest.getHeader("X-GitHub-Api-Version")).isEqualTo("2022-11-28");
    }

    @Test
    void theInstallationTokenIsCachedUntilShortlyBeforeItExpires() {
        stubInstallationToken("ghs_installation-one", "2026-12-06T11:00:00Z");
        stubApi("ghs_installation-one");
        GithubClient client = client();

        client.get(API, Map.of());
        clock.advance(Duration.ofMinutes(54));
        client.get(API, Map.of());
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(TOKEN_PATH)));

        // five minutes before expiry the token is renewed
        stubInstallationToken("ghs_installation-two", "2026-12-06T12:00:00Z");
        stubApi("ghs_installation-two");
        clock.advance(Duration.ofMinutes(2));
        client.get(API, Map.of());
        GithubStub.SERVER.verify(2, postRequestedFor(urlEqualTo(TOKEN_PATH)));
        GithubStub.SERVER.verify(
                1,
                getRequestedFor(urlEqualTo(API)).withHeader("Authorization", equalTo("Bearer ghs_installation-two")));
    }

    @Test
    void aRejectedInstallationTokenIsRenewedOnceAndTheCallRepeated() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .inScenario("renew")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"token\":\"ghs_revoked\",\"expires_at\":\"2026-12-06T11:00:00Z\"}"))
                .willSetStateTo("renewed"));
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .inScenario("renew")
                .whenScenarioStateIs("renewed")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"token\":\"ghs_fresh\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        GithubStub.SERVER.stubFor(get(urlEqualTo(API))
                .withHeader("Authorization", equalTo("Bearer ghs_revoked"))
                .willReturn(aResponse().withStatus(401).withBody("{\"message\":\"Bad credentials\"}")));
        stubApi("ghs_fresh");

        assertThat(client().get(API, Map.of()).status()).isEqualTo(200);
        GithubStub.SERVER.verify(2, postRequestedFor(urlEqualTo(TOKEN_PATH)));
    }

    @Test
    void aSecondRejectionAfterRenewalFailsInsteadOfLooping() {
        stubInstallationToken("ghs_installation-one", "2026-12-06T11:00:00Z");
        GithubStub.SERVER.stubFor(get(urlEqualTo(API))
                .willReturn(aResponse().withStatus(401).withBody("{\"message\":\"Bad credentials\"}")));
        assertThatThrownBy(() -> client().get(API, Map.of()))
                .isInstanceOfSatisfying(
                        GithubApiException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(401));
        GithubStub.SERVER.verify(2, postRequestedFor(urlEqualTo(TOKEN_PATH)));
        GithubStub.SERVER.verify(2, getRequestedFor(urlEqualTo(API)));
    }

    @Test
    void aFailedTokenRequestSaysSoAndLeaksNeitherKeyNorJwt() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(401)
                        .withBody("{\"message\":\"A JSON web token could not be decoded\"}")));
        assertThatThrownBy(() -> client().get(API, Map.of()))
                .isInstanceOfSatisfying(
                        GithubApiException.class,
                        e -> assertThat(e.getMessage())
                                .contains("installation token")
                                .contains("HTTP 401")
                                .doesNotContain("BEGIN")
                                .doesNotContain("eyJ"));
        GithubStub.SERVER.verify(0, getRequestedFor(urlEqualTo(API)));
    }

    @Test
    void anAnswerWithoutTokenOrExpiryFailsLoudly() {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse().withStatus(201).withBody("{\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        assertThatThrownBy(() -> client().get(API, Map.of())).hasMessageContaining("no 'token'");

        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse().withStatus(201).withBody("{\"token\":\"ghs_x\"}")));
        assertThatThrownBy(() -> client().get(API, Map.of())).hasMessageContaining("no 'expires_at'");

        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse().withStatus(201).withBody("{\"token\":\"ghs_x\",\"expires_at\":\"tomorrow\"}")));
        assertThatThrownBy(() -> client().get(API, Map.of())).hasMessageContaining("not a timestamp");
    }

    @Test
    void aTokenThatExpiresAlmostImmediatelyPointsAtTheClock() {
        stubInstallationToken("ghs_x", "2026-12-06T10:02:00Z");
        assertThatThrownBy(() -> client().get(API, Map.of())).hasMessageContaining("check the clock");
    }

    @Test
    void concurrentCallsRequestOneInstallationToken() throws Exception {
        // the token answer is delayed, so that every thread arrives while the first token request is in flight
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withFixedDelay(300)
                        .withBody("{\"token\":\"ghs_installation-one\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        stubApi("ghs_installation-one");
        GithubClient client = client();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return client.get(API, Map.of()).status();
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(TOKEN_PATH)));
    }

    @Test
    void aCallWaitingForAnotherCallsTokenRequestIsBoundedByItsOwnMaxCallDuration() throws Exception {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withFixedDelay(2500)
                        .withBody("{\"token\":\"ghs_slow\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        GithubAccountConfig config = GithubStub.app();
        HttpCaller http = new HttpCaller("GitHub account 'app'", config, new RecordingSleeper(), clock);
        TokenProvider tokens = new TokenProvider("app", config, GithubStub.url(), http);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder =
                    pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))));
            awaitTokenRequestInFlight();
            long started = System.nanoTime();

            assertThatThrownBy(() -> tokens.token(new CallBudget(Duration.ofMillis(400), Duration.ofMillis(400))))
                    .isInstanceOf(GithubException.class)
                    .hasMessageContaining("waiting for the installation token request of another call would exceed"
                            + " max-call-duration PT0.4S")
                    .hasMessageNotContaining("ghs_slow")
                    .hasMessageNotContaining("BEGIN");
            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            assertThat(waited).isLessThan(Duration.ofSeconds(2));
            assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(300)); // it waited for its deadline

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("ghs_slow");
            // the waiter's failure did not start a second request, and the token is now shared
            assertThat(tokens.token(new CallBudget(Duration.ofSeconds(5), Duration.ofSeconds(5))))
                    .isEqualTo("ghs_slow");
            GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void invalidateDoesNotWaitForATokenRequestInFlight() throws Exception {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withFixedDelay(2500)
                        .withBody("{\"token\":\"ghs_slow\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        GithubAccountConfig config = GithubStub.app();
        HttpCaller http = new HttpCaller("GitHub account 'app'", config, new RecordingSleeper(), clock);
        TokenProvider tokens = new TokenProvider("app", config, GithubStub.url(), http);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder =
                    pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))));
            awaitTokenRequestInFlight();
            long started = System.nanoTime();
            tokens.invalidate("ghs_other");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("ghs_slow");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aFailedTokenRequestReleasesTheLockForTheNextThread() throws Exception {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(400).withBody("{\"message\":\"Bad request\"}"))
                .willSetStateTo("ok"));
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"token\":\"ghs_second\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        GithubAccountConfig config = GithubStub.app();
        HttpCaller http = new HttpCaller("GitHub account 'app'", config, new RecordingSleeper(), clock);
        TokenProvider tokens = new TokenProvider("app", config, GithubStub.url(), http);

        assertThatThrownBy(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))))
                .isInstanceOf(GithubException.class);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertThat(pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(5), Duration.ofSeconds(5))))
                            .get(30, TimeUnit.SECONDS))
                    .isEqualTo("ghs_second");
        } finally {
            pool.shutdownNow();
        }
        GithubStub.SERVER.verify(2, postRequestedFor(urlEqualTo(TOKEN_PATH)));
    }

    @Test
    void anInterruptedWaiterFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        GithubStub.SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withFixedDelay(2500)
                        .withBody("{\"token\":\"ghs_slow\",\"expires_at\":\"2026-12-06T11:00:00Z\"}")));
        GithubAccountConfig config = GithubStub.app();
        HttpCaller http = new HttpCaller("GitHub account 'app'", config, new RecordingSleeper(), clock);
        TokenProvider tokens = new TokenProvider("app", config, GithubStub.url(), http);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> holder =
                    pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))));
            awaitTokenRequestInFlight();
            AtomicReference<Thread> waiterThread = new AtomicReference<>();
            AtomicBoolean flagKept = new AtomicBoolean();
            Future<String> waiter = pool.submit(() -> {
                waiterThread.set(Thread.currentThread());
                try {
                    return tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10)));
                } catch (GithubException e) {
                    flagKept.set(Thread.currentThread().isInterrupted());
                    Thread.interrupted(); // clear it for the pool thread
                    return e.getMessage();
                }
            });
            while (waiterThread.get() == null) {
                Thread.sleep(10);
            }
            Thread.sleep(200); // the waiter is blocked in tryLock
            waiterThread.get().interrupt();

            assertThat(waiter.get(30, TimeUnit.SECONDS))
                    .isEqualTo("Interrupted while waiting for the installation token request of GitHub account"
                            + " 'app'");
            assertThat(flagKept).isTrue();
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("ghs_slow");
            GithubStub.SERVER.verify(1, postRequestedFor(urlEqualTo(TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aStaticTokenSurvivesInvalidateWithoutAnyTokenRequest() {
        GithubAccountConfig config = GithubStub.token();
        HttpCaller http = new HttpCaller("GitHub account 'static'", config, new RecordingSleeper(), clock);
        TokenProvider tokens = new TokenProvider("static", config, GithubStub.url(), http);
        CallBudget budget = new CallBudget(Duration.ofSeconds(5), Duration.ofSeconds(5));
        String configured = tokens.token(budget);
        assertThat(configured).isEqualTo(GithubStub.TOKEN.trim());

        tokens.invalidate(configured);

        assertThat(tokens.token(budget)).isEqualTo(configured);
        assertThat(tokens.renewable()).isFalse();
        assertThat(GithubStub.SERVER.getAllServeEvents()).isEmpty(); // no request of any kind
    }

    /** Waits until the token request of another thread has reached the stub, for at most five seconds. */
    private static void awaitTokenRequestInFlight() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (GithubStub.SERVER
                .findAll(postRequestedFor(urlEqualTo(TOKEN_PATH)))
                .isEmpty()) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("the token request did not reach the stub within five seconds");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void readsTheKeyFromPkcs1AndPkcs8PemAndFromAFile(@TempDir Path dir) throws Exception {
        for (String pem : List.of(GithubStub.pkcs1Pem(), GithubStub.pkcs8Pem())) {
            var key = PemKeys.parse(pem, "test");
            assertThat(key.getEncoded())
                    .isEqualTo(GithubStub.APP_KEY.getPrivate().getEncoded());
        }
        Path file = dir.resolve("app.pem");
        Files.writeString(file, GithubStub.pkcs1Pem());
        assertThat(PemKeys.readFile(file.toString(), "test").getEncoded())
                .isEqualTo(GithubStub.APP_KEY.getPrivate().getEncoded());

        GithubAccountConfig config = GithubStub.app();
        config.setPrivateKey(null);
        config.setPrivateKeyFile(file.toString());
        stubInstallationToken("ghs_installation-one", "2026-12-06T11:00:00Z");
        stubApi("ghs_installation-one");
        assertThat(new GithubClient("file", config, new RecordingSleeper(), clock)
                        .get(API, Map.of())
                        .status())
                .isEqualTo(200);
    }

    @Test
    void rejectsKeysThatAreNotUnencryptedRsaPem() {
        assertThatThrownBy(() -> PemKeys.parse(
                        "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----", "t"))
                .hasMessageContaining("not an unencrypted RSA PEM");
        assertThatThrownBy(() -> PemKeys.parse("-----BEGIN PRIVATE KEY-----\n@@@@\n-----END PRIVATE KEY-----", "t"))
                .hasMessageContaining("not valid base64");
        assertThatThrownBy(() -> PemKeys.parse("-----BEGIN PRIVATE KEY-----\nAAAA", "t"))
                .hasMessageContaining("no END line");
        assertThatThrownBy(() -> PemKeys.parse("-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----", "t"))
                .hasMessageContaining("not a valid RSA key")
                .hasMessageNotContaining("AAAA");
    }
}
