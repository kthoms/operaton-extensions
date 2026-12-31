/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

/**
 * Kubernetes auth against a protocol-level stub of the Vault API (no Kubernetes cluster is available to a real Vault
 * in the build). The request and answer shapes are those of the Vault documentation:
 * https://developer.hashicorp.com/vault/api-docs/auth/kubernetes#login and
 * https://developer.hashicorp.com/vault/api-docs/secret/kv/kv-v2#read-secret-version.
 */
class VaultKubernetesAuthTest {

    @RegisterExtension
    static WireMockExtension vault = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @TempDir
    Path tokens;

    Path jwt;
    final AtomicLong now = new AtomicLong(0);
    VaultSecretProvider provider;

    private static String login(String token, long lease) {
        return """
                {"request_id":"r1","lease_id":"","renewable":false,"lease_duration":0,"data":null,
                 "auth":{"client_token":"%s","accessor":"a1","policies":["default","crm-read"],
                         "metadata":{"role":"operaton","service_account_name":"operaton"},
                         "lease_duration":%d,"renewable":true}}
                """.formatted(token, lease);
    }

    private static String secret(String json) {
        return """
                {"request_id":"r2","lease_id":"","renewable":false,"lease_duration":0,
                 "data":{"data":%s,"metadata":{"created_time":"2026-01-01T00:00:00Z","deletion_time":"",
                 "destroyed":false,"version":3}},"auth":null}
                """.formatted(json);
    }

    @BeforeEach
    void setUp() throws IOException {
        jwt = Files.writeString(tokens.resolve("token"), "eyJhbGciOiJSUzI1NiJ9.service-account-1\n");
        provider = new VaultSecretProvider(
                new VaultConfig(
                        URI.create(vault.baseUrl() + "/"),
                        "secret",
                        VaultConfig.AuthMethod.KUBERNETES,
                        null,
                        null,
                        "operaton",
                        "kubernetes",
                        jwt,
                        Duration.ofSeconds(5)),
                now::get);
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .withRequestBody(
                        equalToJson("{\"role\":\"operaton\",\"jwt\":\"eyJhbGciOiJSUzI1NiJ9.service-account-1\"}"))
                .willReturn(okJson(login("hvs.k8s-token-1", 3600))));
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .withHeader("X-Vault-Token", equalTo("hvs.k8s-token-1"))
                .willReturn(okJson(secret("{\"api-token\":\"vault-k8s-value\"}"))));
    }

    @Test
    void logsInWithTheServiceAccountTokenAndReadsTheSecret() {
        assertThat(provider.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("vault-k8s-value");
        assertThat(provider.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("vault-k8s-value");

        vault.verify(1, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
        vault.verify(2, getRequestedFor(urlEqualTo("/v1/secret/data/crm")));
    }

    @Test
    void logsInAgainAfterFourFifthsOfTheLeaseWithTheCurrentServiceAccountToken() throws IOException {
        provider.lookup(SecretName.parse("crm/api-token"));

        now.set(Duration.ofSeconds(2879).toNanos()); // 80 % of 3600 s minus one second: still the first token
        provider.lookup(SecretName.parse("crm/api-token"));
        vault.verify(1, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));

        Files.writeString(jwt, "eyJhbGciOiJSUzI1NiJ9.service-account-2"); // the kubelet rotated the token
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .withRequestBody(
                        equalToJson("{\"role\":\"operaton\",\"jwt\":\"eyJhbGciOiJSUzI1NiJ9.service-account-2\"}"))
                .willReturn(okJson(login("hvs.k8s-token-2", 3600))));
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .withHeader("X-Vault-Token", equalTo("hvs.k8s-token-2"))
                .willReturn(okJson(secret("{\"api-token\":\"read-with-token-2\"}"))));

        now.set(Duration.ofSeconds(2880).toNanos());
        assertThat(provider.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("read-with-token-2");
        vault.verify(2, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
    }

    @Test
    void a403LogsInOnceMoreAndRepeatsTheRead() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .inScenario("revoked")
                .whenScenarioStateIs(Scenario.STARTED)
                .withHeader("X-Vault-Token", equalTo("hvs.k8s-token-1"))
                .willReturn(aResponse().withStatus(403).withBody("{\"errors\":[\"permission denied\"]}"))
                .willSetStateTo("relogged"));
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .inScenario("revoked")
                .whenScenarioStateIs("relogged")
                .willReturn(okJson(login("hvs.k8s-token-fresh", 3600))));
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .withHeader("X-Vault-Token", equalTo("hvs.k8s-token-fresh"))
                .willReturn(okJson(secret("{\"api-token\":\"after-relogin\"}"))));

        assertThat(provider.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("after-relogin");
        vault.verify(2, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
    }

    @Test
    void aPersistent403FailsAfterOneNewLogin() {
        vault.stubFor(get(urlEqualTo("/v1/secret/data/crm"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withBody("{\"errors\":[\"1 error occurred: permission denied\"]}")));

        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .isInstanceOf(SecretsProviderException.class)
                .hasMessage("Secret 'crm/api-token': Vault denied reading 'secret/crm' (HTTP 403; check the token or"
                        + " role and its policy): 1 error occurred: permission denied");
        vault.verify(2, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
        vault.verify(2, getRequestedFor(urlEqualTo("/v1/secret/data/crm")));
    }

    @Test
    void aFailedLoginNamesTheRoleAndVaultsErrorButNotTheJwt() {
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .willReturn(
                        aResponse().withStatus(400).withBody("{\"errors\":[\"invalid role name \\\"operaton\\\"\"]}")));

        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .hasMessage("Vault Kubernetes login failed: HTTP 400 for logging in with role 'operaton' at"
                        + " auth/kubernetes: invalid role name \"operaton\"")
                .hasMessageNotContaining("service-account");
    }

    @Test
    void aLoginAnswerWithoutAClientTokenFails() {
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login")).willReturn(okJson("{\"auth\":null}")));
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .hasMessageContaining("has no auth.client_token");

        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .willReturn(okJson("{\"auth\":{\"client_token\":\"t\",\"lease_duration\":-1}}")));
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .hasMessageContaining("has no valid auth.lease_duration");
    }

    @Test
    void aMissingOrEmptyServiceAccountTokenFails() throws IOException {
        Files.writeString(jwt, " \n");
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .hasMessageEndingWith("is empty");
        Files.delete(jwt);
        assertThatThrownBy(() -> provider.lookup(SecretName.parse("crm/api-token")))
                .hasMessageEndingWith("cannot be read");
        vault.verify(0, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
    }

    @Test
    void aCustomAuthMountIsUsed() {
        VaultSecretProvider custom = new VaultSecretProvider(
                new VaultConfig(
                        URI.create(vault.baseUrl() + "/"),
                        "team/kv",
                        VaultConfig.AuthMethod.KUBERNETES,
                        null,
                        null,
                        "operaton",
                        "k8s/prod",
                        jwt,
                        Duration.ofSeconds(5)),
                now::get);
        vault.stubFor(post(urlEqualTo("/v1/auth/k8s/prod/login")).willReturn(okJson(login("hvs.prod", 0))));
        vault.stubFor(get(urlEqualTo("/v1/team/kv/data/crm"))
                .withHeader("X-Vault-Token", equalTo("hvs.prod"))
                .willReturn(okJson(secret("{\"api-token\":\"team-value\"}"))));

        assertThat(custom.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("team-value");
        now.set(Long.MAX_VALUE / 4); // a lease of 0 does not expire
        assertThat(custom.lookup(SecretName.parse("crm/api-token")).value()).isEqualTo("team-value");
        vault.verify(1, postRequestedFor(urlEqualTo("/v1/auth/k8s/prod/login")));
    }

    private VaultConfig kubernetes() {
        return new VaultConfig(
                URI.create(vault.baseUrl() + "/"),
                "secret",
                VaultConfig.AuthMethod.KUBERNETES,
                null,
                null,
                "operaton",
                "kubernetes",
                jwt,
                Duration.ofSeconds(10));
    }

    private void stubSlowLogin(int delayMillis) {
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .willReturn(okJson(login("hvs.k8s-slow", 3600)).withFixedDelay(delayMillis)));
    }

    private static void awaitLoginInFlight() throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (vault.findAll(postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")))
                .isEmpty()) {
            assertThat(System.nanoTime() - until).as("login in flight").isNegative();
            Thread.sleep(10);
        }
    }

    @Test
    void concurrentLookupsShareOneLogin() throws Exception {
        stubSlowLogin(300); // every thread arrives while the first login is in flight
        VaultConfig config = kubernetes();
        VaultAuthenticator authenticator =
                new VaultAuthenticator(config, new VaultHttp(config.address(), config.requestTimeout()), now::get);
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return authenticator.token();
                }));
            }
            start.countDown();
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo("hvs.k8s-slow");
            }
        } finally {
            pool.shutdownNow();
        }
        vault.verify(1, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
    }

    @Test
    void aLookupWaitingForTheLoginOfAnotherThreadIsBoundedAndInvalidateNeverWaits() throws Exception {
        stubSlowLogin(2500);
        VaultConfig config = kubernetes();
        // production waits vaultRequestTimeout; a shorter wait keeps the test fast and shows that it is a bound
        VaultAuthenticator authenticator = new VaultAuthenticator(
                config, new VaultHttp(config.address(), config.requestTimeout()), now::get, Duration.ofMillis(400));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder = pool.submit(authenticator::token);
            awaitLoginInFlight();

            long invalidateStarted = System.nanoTime();
            authenticator.invalidate("hvs.stale");
            assertThat(Duration.ofNanos(System.nanoTime() - invalidateStarted)).isLessThan(Duration.ofSeconds(1));

            long started = System.nanoTime();
            assertThatThrownBy(authenticator::token)
                    .isInstanceOf(SecretsProviderException.class)
                    .hasMessageContaining("waiting for the login of another thread took longer than PT0.4S")
                    .hasMessageNotContaining("hvs.k8s-slow")
                    .hasMessageNotContaining("service-account-1");
            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            // a bound, not an immediate failure: the wait lasts (about) the 400 ms deadline
            assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(300)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("hvs.k8s-slow");
            assertThat(authenticator.token()).isEqualTo("hvs.k8s-slow");
            vault.verify(1, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theLoginLockIsReleasedAfterAFailedLogin() throws Exception {
        vault.stubFor(post(urlEqualTo("/v1/auth/kubernetes/login"))
                .willReturn(aResponse().withStatus(500).withBody("{\"errors\":[\"boom\"]}")));
        VaultConfig config = kubernetes();
        VaultAuthenticator authenticator =
                new VaultAuthenticator(config, new VaultHttp(config.address(), config.requestTimeout()), now::get);
        assertThatThrownBy(authenticator::token)
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageContaining("Vault Kubernetes login failed: HTTP 500")
                .hasMessageNotContaining("service-account");

        stubSlowLogin(0); // the endpoint recovers
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            // another thread must not block on a lock the failed login left behind, nor see a poisoned cache
            assertThat(other.submit(authenticator::token).get(5, TimeUnit.SECONDS))
                    .isEqualTo("hvs.k8s-slow");
        } finally {
            other.shutdownNow();
        }
        vault.verify(2, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
    }

    @Test
    void anInterruptedWaiterFailsLoudlyAndKeepsTheInterruptFlag() throws Exception {
        stubSlowLogin(2500);
        VaultConfig config = kubernetes();
        VaultAuthenticator authenticator = new VaultAuthenticator(
                config, new VaultHttp(config.address(), config.requestTimeout()), now::get, Duration.ofSeconds(30));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder = pool.submit(authenticator::token);
            awaitLoginInFlight();

            AtomicReference<String> message = new AtomicReference<>();
            AtomicReference<Boolean> flag = new AtomicReference<>();
            Thread waiter = new Thread(() -> {
                try {
                    authenticator.token();
                    message.set("no exception");
                } catch (SecretsProviderException e) {
                    message.set(e.getMessage());
                } finally {
                    flag.set(Thread.interrupted()); // reads and clears the flag
                }
            });
            waiter.start();
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (waiter.getState() != Thread.State.TIMED_WAITING) {
                assertThat(System.nanoTime() - until)
                        .as("waiter blocked on the lock")
                        .isNegative();
                Thread.sleep(10);
            }
            waiter.interrupt();
            waiter.join(5000);

            assertThat(waiter.isAlive()).isFalse();
            assertThat(message.get())
                    .isEqualTo("Vault Kubernetes login: interrupted while waiting for the login of another thread");
            assertThat(flag.get()).as("interrupt flag restored").isTrue();
            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("hvs.k8s-slow");
            vault.verify(1, postRequestedFor(urlEqualTo("/v1/auth/kubernetes/login")));
        } finally {
            pool.shutdownNow();
        }
    }
}
