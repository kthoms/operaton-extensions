/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.notMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.github.kthoms.operaton.connector.msgraph.internal.Json;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The token requests against the stubbed Entra ID endpoint. Request and response shapes follow
 * https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow and
 * https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow#refresh-the-access-token
 */
class TokenProviderTest {

    /** A clock the tests move. */
    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-04T10:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();

    @BeforeEach
    void reset() {
        GraphStub.reset();
    }

    private TokenProvider provider(GraphAccountConfig config) {
        config.validate("t");
        return new TokenProvider("t", config, new HttpCaller("test", config, d -> {}), clock);
    }

    private static Map<String, String> form(LoggedRequest request) {
        Map<String, String> form = new LinkedHashMap<>();
        for (String pair : request.getBodyAsString().split("&")) {
            String[] kv = pair.split("=", 2);
            form.put(
                    URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return form;
    }

    @Test
    void aJobWaitingForAnotherJobsTokenRequestIsBoundedByItsOwnMaxCallDuration() throws Exception {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withFixedDelay(2500)
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + GraphStub.TOKEN
                                + "\"}")));
        GraphAccountConfig config = GraphStub.app();
        config.validate("t");
        // lockWait is far longer than the waiting job's budget: the budget must win
        TokenProvider tokens = new TokenProvider(
                "t",
                config,
                new HttpCaller("test", config, d -> {}),
                clock,
                new InMemoryRefreshTokenStore(),
                Duration.ofSeconds(30));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder =
                    pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))));
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (GraphStub.SERVER
                    .findAll(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)))
                    .isEmpty()) {
                assertThat(System.nanoTime() - until)
                        .as("token request in flight")
                        .isNegative();
                Thread.sleep(10);
            }
            long started = System.nanoTime();

            assertThatThrownBy(() -> tokens.token(new CallBudget(Duration.ofMillis(400), Duration.ofMillis(400))))
                    .isInstanceOf(GraphException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another job would exceed max-call-duration PT0.4S")
                    .hasMessageNotContaining(GraphStub.CLIENT_SECRET)
                    .hasMessageNotContaining(GraphStub.TOKEN);
            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .isGreaterThanOrEqualTo(Duration.ofMillis(300))
                    .isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(GraphStub.TOKEN);
            assertThat(tokens.token()).isEqualTo(GraphStub.TOKEN);
            GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    private static void awaitTokenRequestInFlight() throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (GraphStub.SERVER
                .findAll(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)))
                .isEmpty()) {
            assertThat(System.nanoTime() - until).as("token request in flight").isNegative();
            Thread.sleep(10);
        }
    }

    private static void stubSlowToken(int delayMillis) {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withFixedDelay(delayMillis)
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + GraphStub.TOKEN
                                + "\"}")));
    }

    private TokenProvider longLockWaitProvider() {
        GraphAccountConfig config = GraphStub.app();
        config.validate("t");
        return new TokenProvider(
                "t",
                config,
                new HttpCaller("test", config, d -> {}),
                clock,
                new InMemoryRefreshTokenStore(),
                Duration.ofSeconds(30));
    }

    @Test
    void anInterruptedWaiterFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        stubSlowToken(1500);
        TokenProvider tokens = longLockWaitProvider();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> holder =
                    pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))));
            awaitTokenRequestInFlight();
            Thread[] waiterThread = new Thread[1];
            Future<Object[]> waiter = pool.submit(() -> {
                waiterThread[0] = Thread.currentThread();
                try {
                    tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10)));
                    throw new AssertionError("the waiter was not interrupted");
                } catch (GraphException e) {
                    // read and clear the flag, so the pool thread is not left interrupted
                    return new Object[] {e.getMessage(), Thread.interrupted()};
                }
            });
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (waiterThread[0] == null
                    || (waiterThread[0].getState() != Thread.State.TIMED_WAITING
                            && waiterThread[0].getState() != Thread.State.WAITING)) {
                assertThat(System.nanoTime() - until).as("waiter blocked").isNegative();
                Thread.sleep(10);
            }
            waiterThread[0].interrupt();

            Object[] result = waiter.get(30, TimeUnit.SECONDS);
            assertThat(result[0])
                    .isEqualTo("Interrupted while waiting for the access token of Microsoft Graph account 't'");
            assertThat(result[1]).isEqualTo(true);
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo(GraphStub.TOKEN);
            GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theLockIsReleasedAfterAFailedTokenRequest() throws Exception {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(400).withBody("{\"error\":\"invalid_request\"}"))
                .willSetStateTo("recovered"));
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .inScenario("token")
                .whenScenarioStateIs("recovered")
                .willReturn(aResponse()
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + GraphStub.TOKEN
                                + "\"}")));
        TokenProvider tokens = longLockWaitProvider();

        assertThatThrownBy(() -> tokens.token(new CallBudget(Duration.ofSeconds(30), Duration.ofSeconds(10))))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("HTTP 400");

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // another thread: a lock the failed call kept would make it wait out this budget
            assertThat(pool.submit(() -> tokens.token(new CallBudget(Duration.ofSeconds(5), Duration.ofSeconds(5))))
                            .get(30, TimeUnit.SECONDS))
                    .isEqualTo(GraphStub.TOKEN);
        } finally {
            pool.shutdownNow();
        }
        GraphStub.SERVER.verify(2, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
    }

    @Test
    void theCachedTokenRecordDoesNotPrintTheToken() {
        String printed = new TokenProvider.Cached("t0ps3cret-value", Instant.EPOCH).toString();

        assertThat(printed).doesNotContain("t0ps3cret-value").contains("***");
    }

    @Test
    void theClientSecretFlowSendsTheDocumentedFormAndCachesTheToken() {
        TokenProvider tokens = provider(GraphStub.app());

        assertThat(tokens.token()).isEqualTo(GraphStub.TOKEN);
        assertThat(tokens.token()).isEqualTo(GraphStub.TOKEN);

        GraphStub.SERVER.verify(
                1,
                postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH))
                        .withHeader("Content-Type", equalTo("application/x-www-form-urlencoded"))
                        .withRequestBody(containing("grant_type=client_credentials"))
                        .withRequestBody(containing("client_id=" + GraphStub.CLIENT_ID))
                        .withRequestBody(containing("scope=https%3A%2F%2Fgraph.microsoft.com%2F.default"))
                        .withRequestBody(containing("client_secret=" + GraphStub.CLIENT_SECRET))
                        .withRequestBody(notMatching(".*client_assertion.*")));
    }

    @Test
    void aTokenIsRenewedFiveMinutesBeforeItExpires() {
        TokenProvider tokens = provider(GraphStub.app());
        tokens.token();

        clock.now = clock.now.plusSeconds(3599 - 301);
        tokens.token();
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));

        clock.now = clock.now.plusSeconds(2);
        GraphStub.stubToken("second-token", 3599);
        assertThat(tokens.token()).isEqualTo("second-token");
        GraphStub.SERVER.verify(2, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
    }

    @Test
    void invalidateDropsOnlyTheRejectedToken() {
        TokenProvider tokens = provider(GraphStub.app());
        String first = tokens.token();
        tokens.invalidate("some-other-token");
        tokens.token();
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));

        GraphStub.stubToken("renewed", 3599);
        tokens.invalidate(first);
        assertThat(tokens.token()).isEqualTo("renewed");
    }

    @Test
    void theRefreshTokenFlowSendsTheRefreshTokenAndKeepsTheRotatedOne() {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"delegated-1\","
                                + "\"scope\":\"https%3A%2F%2Fgraph.microsoft.com%2Fmail.read\","
                                + "\"refresh_token\":\"rotated-refresh-token\"}")));
        TokenProvider tokens = provider(GraphStub.delegated());

        assertThat(tokens.token()).isEqualTo("delegated-1");
        tokens.invalidate("delegated-1");
        tokens.token();

        var requests = GraphStub.SERVER.findAll(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
        assertThat(form(requests.get(0)))
                .containsEntry("grant_type", "refresh_token")
                .containsEntry("refresh_token", GraphStub.delegated().getRefreshToken())
                .containsEntry("client_secret", GraphStub.CLIENT_SECRET);
        assertThat(form(requests.get(1))).containsEntry("refresh_token", "rotated-refresh-token");
    }

    @Test
    void aTokenEndpointErrorBecomesAnExceptionWithoutSecrets() {
        // error body of
        // https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow#error-response
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: Invalid client"
                                + " secret provided " + GraphStub.CLIENT_SECRET + ".\\r\\nTrace ID: 0000aaaa\","
                                + "\"error_codes\":[7000215]}")));
        TokenProvider tokens = provider(GraphStub.app());

        assertThatThrownBy(tokens::token)
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("account 't'")
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("invalid_client")
                .hasMessageNotContaining("AADSTS7000215")
                .hasMessageNotContaining("Invalid client secret")
                .hasMessageNotContaining(GraphStub.CLIENT_SECRET);
    }

    @Test
    void aResponseWithoutAccessTokenFailsLoudly() {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse().withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599}")));
        assertThatThrownBy(() -> provider(GraphStub.app()).token()).hasMessageContaining("has no access_token");
    }

    @Test
    void theCertificateFlowSendsASignedAssertionAndNoSecret(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("app.p12");
        X509Certificate certificate = createKeystore(keystore, "changeit", "graph-app");
        GraphAccountConfig config = GraphStub.app();
        config.setClientSecret(null);
        config.setCertificateKeystore(keystore.toString());
        config.setCertificateKeystorePassword("changeit");

        assertThat(provider(config).token()).isEqualTo(GraphStub.TOKEN);

        GraphStub.SERVER.verify(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(containing("grant_type=client_credentials"))
                .withRequestBody(notMatching(".*client_secret.*"))
                .withRequestBody(containing(
                        "client_assertion_type=urn%3Aietf%3Aparams%3Aoauth%3Aclient-assertion-type%3Ajwt-bearer"))
                .withRequestBody(matching(".*client_assertion=[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+.*")));
        String jwt = form(GraphStub.SERVER
                        .findAll(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)))
                        .get(0))
                .get("client_assertion");
        String[] parts = jwt.split("\\.");
        Map<String, Object> header =
                Json.readObject(new String(Base64.getUrlDecoder().decode(parts[0])));
        Map<String, Object> claims =
                Json.readObject(new String(Base64.getUrlDecoder().decode(parts[1])));
        byte[] der = certificate.getEncoded();
        assertThat(header)
                .containsEntry("alg", "RS256")
                .containsEntry("typ", "JWT")
                .containsEntry(
                        "x5t#S256",
                        Base64.getUrlEncoder()
                                .withoutPadding()
                                .encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                                        .digest(der)));
        assertThat(claims)
                .containsEntry("aud", GraphStub.url() + GraphStub.TOKEN_PATH)
                .containsEntry("iss", GraphStub.CLIENT_ID)
                .containsEntry("sub", GraphStub.CLIENT_ID)
                .containsEntry("nbf", clock.now.getEpochSecond())
                .containsEntry("exp", clock.now.getEpochSecond() + 600);
        assertThat(claims.get("jti")).isInstanceOf(String.class);

        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(certificate.getPublicKey());
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2])))
                .as("the assertion is signed with the registered key")
                .isTrue();
    }

    @Test
    void anUnreadableKeystoreFailsAtConstruction(@TempDir Path dir) throws IOException {
        Path broken = dir.resolve("broken.p12");
        Files.writeString(broken, "not a keystore");
        GraphAccountConfig config = GraphStub.app();
        config.setClientSecret(null);
        config.setCertificateKeystore(broken.toString());
        config.setCertificateKeystorePassword("changeit");
        assertThatThrownBy(() -> provider(config))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("cannot be loaded");
    }

    /** Creates a PKCS12 keystore with a self-signed RSA key by running the JDK's keytool. */
    static X509Certificate createKeystore(Path keystore, String password, String alias) throws Exception {
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        Process process = new ProcessBuilder(
                        keytool.toString(),
                        "-genkeypair",
                        "-alias",
                        alias,
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "30",
                        "-dname",
                        "CN=operaton-msgraph-test",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        keystore.toString(),
                        "-storepass",
                        password)
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(keystore)) {
            store.load(in, password.toCharArray());
        }
        return (X509Certificate) store.getCertificate(alias);
    }
}
