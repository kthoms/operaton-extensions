/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What an AppRole connection does with a 403 (SEC: a policy denial must not mint a token per job), against the
 * protocol-level fake: the token is only replaced when Vault says the token itself is invalid.
 */
class VaultRefusalTest {

    private static final String LOGIN = "/v1/auth/approle/login";
    private static final String ENCRYPT = "/v1/transit/encrypt/kyc";
    private static final String LOOKUP = "/v1/auth/token/lookup-self";
    private static final String REVOKE = "/v1/auth/token/revoke-self";
    private static final String CIPHERTEXT = "{\"data\":{\"ciphertext\":\"vault:v1:abc\",\"key_version\":1}}";

    private final FakeVault fake = new FakeVault();
    private final AtomicInteger issued = new AtomicInteger();

    @AfterEach
    void stop() {
        fake.close();
    }

    private VaultRegistry registry() {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(fake.address());
        config.setAuthMethod("approle");
        config.getApprole().setRoleId("role-1");
        config.getApprole().setSecretId("secret-id-1");
        return new VaultRegistry(Map.of("default", config), null);
    }

    private void logins() {
        fake.on(LOGIN, exchange -> {
            byte[] body = ("{\"auth\":{\"client_token\":\"hvs.t" + issued.incrementAndGet()
                            + "\",\"lease_duration\":3600}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }

    private long count(String path) {
        return fake.requests.stream().filter(r -> r.path().equals(path)).count();
    }

    private List<String> tokensOf(String path) {
        return fake.requests.stream()
                .filter(r -> r.path().equals(path))
                .map(r -> r.headers().get("X-Vault-Token"))
                .toList();
    }

    private static void encrypt(VaultRegistry registry) {
        registry.execute(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x"), (op, name, value) -> {});
    }

    @Test
    void aPolicyDenialDoesNotLogInAgainForEveryJob() {
        logins();
        fake.on(ENCRYPT, 403, "{\"errors\":[\"1 error occurred:\\n\\t* permission denied\\n\\n\"]}");
        fake.on(LOOKUP, 200, "{\"data\":{\"policies\":[\"default\"]}}");
        VaultRegistry registry = registry();

        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> encrypt(registry))
                    .isInstanceOfSatisfying(
                            VaultApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(403))
                    .hasMessageContaining("failed with HTTP 403")
                    .hasMessageNotContaining("hvs.t1");
        }

        assertThat(count(LOGIN)).isEqualTo(1);
        assertThat(count(REVOKE)).isZero();
        assertThat(count(LOOKUP)).isEqualTo(6);
        // every request, the refused ones too, used the one token
        assertThat(tokensOf(ENCRYPT)).containsOnly("hvs.t1").hasSize(6);
    }

    @Test
    void anExpiredTokenLogsInOnceAndRevokesTheOldOne() {
        logins();
        AtomicBoolean firstTokenExpired = new AtomicBoolean();
        fake.on(ENCRYPT, exchange -> {
            String token = exchange.getRequestHeaders().getFirst("X-Vault-Token");
            boolean valid = !("hvs.t1".equals(token) && firstTokenExpired.get());
            byte[] body =
                    (valid ? CIPHERTEXT : "{\"errors\":[\"permission denied\"]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(valid ? 200 : 403, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        fake.on(LOOKUP, 403, "{\"errors\":[\"permission denied\"]}");
        fake.on(REVOKE, 204, "");
        VaultRegistry registry = registry();

        encrypt(registry);
        assertThat(count(LOGIN)).isEqualTo(1);

        // the first token is rejected from now on (it expired): one new login, one revocation, the request repeated
        firstTokenExpired.set(true);
        encrypt(registry);
        encrypt(registry);
        encrypt(registry);

        assertThat(count(LOGIN)).isEqualTo(2);
        assertThat(tokensOf(REVOKE)).containsExactly("hvs.t1");
        assertThat(tokensOf(ENCRYPT)).containsExactly("hvs.t1", "hvs.t1", "hvs.t2", "hvs.t2", "hvs.t2");
    }

    @Test
    void aRefusalAfterTheRepeatIsReportedWithoutAThirdLogin() {
        logins();
        fake.on(ENCRYPT, 403, "{\"errors\":[\"permission denied\"]}");
        fake.on(LOOKUP, 403, "{\"errors\":[\"permission denied\"]}");
        fake.on(REVOKE, 403, "{\"errors\":[\"permission denied\"]}");
        VaultRegistry registry = registry();

        assertThatThrownBy(() -> encrypt(registry))
                .isInstanceOfSatisfying(
                        VaultApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403));

        assertThat(count(LOGIN)).isEqualTo(2);
        assertThat(count(ENCRYPT)).isEqualTo(2);
    }

    @Test
    void aRoleWithoutTheDefaultPolicyDoesNotLogInForEveryJob() {
        // such a role cannot call lookup-self (403) even with a valid token: that must not read as "invalid token"
        logins();
        fake.on(ENCRYPT, 403, "{\"errors\":[\"permission denied\"]}");
        fake.on(LOOKUP, 403, "{\"errors\":[\"permission denied\"]}");
        fake.on(REVOKE, 403, "{\"errors\":[\"permission denied\"]}");
        VaultRegistry registry = registry();

        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> encrypt(registry))
                    .isInstanceOfSatisfying(
                            VaultApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(403));
        }

        // the first refusal costs one new login; the refusals after it, within the back-off, cost none
        assertThat(count(LOGIN)).isEqualTo(2);
        assertThat(count(LOOKUP)).isEqualTo(1);
        assertThat(tokensOf(ENCRYPT))
                .containsExactly("hvs.t1", "hvs.t2", "hvs.t2", "hvs.t2", "hvs.t2", "hvs.t2", "hvs.t2");
    }

    @Test
    void concurrentCallsShareOneLogin() throws Exception {
        logins();
        fake.on(ENCRYPT, 200, CIPHERTEXT);
        VaultRegistry registry = registry();
        int threads = 12;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try {
            List<java.util.concurrent.Future<?>> done = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                done.add(pool.submit(() -> {
                    start.await();
                    encrypt(registry);
                    return null;
                }));
            }
            start.countDown();
            for (java.util.concurrent.Future<?> f : done) {
                f.get(30, java.util.concurrent.TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(count(LOGIN)).isEqualTo(1);
        assertThat(count(ENCRYPT)).isEqualTo(threads);
        assertThat(tokensOf(ENCRYPT)).containsOnly("hvs.t1");
        assertThat(count(REVOKE)).isZero();
    }
}
