/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The AppRole login: the cached token, its refresh after four fifths of the lease, broken answers. */
class VaultAuthTest {

    private final FakeVault fake = new FakeVault();
    private final AtomicLong nanos = new AtomicLong();

    @AfterEach
    void stop() {
        fake.close();
    }

    private VaultAuth auth() {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(fake.address());
        config.setAuthMethod("AppRole");
        config.getApprole().setRoleId("role-1");
        config.getApprole().setSecretId("secret-id-1");
        config.validate("default");
        return new VaultAuth("default", config, new VaultHttp("default", config, Clock.systemUTC()), nanos::get);
    }

    private static Instant deadline() {
        return Instant.now().plusSeconds(10);
    }

    private long logins() {
        return fake.requests.stream()
                .filter(r -> r.path().equals("/v1/auth/approle/login"))
                .count();
    }

    @Test
    void logsInOnceAndAgainAfterFourFifthsOfTheLease() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}");
        VaultAuth auth = auth();

        assertThat(auth.token(deadline())).isEqualTo("hvs.one");
        assertThat(auth.token(deadline())).isEqualTo("hvs.one");
        assertThat(logins()).isEqualTo(1);
        assertThat(fake.requests.get(0).body()).isEqualTo("{\"role_id\":\"role-1\",\"secret_id\":\"secret-id-1\"}");
        assertThat(fake.requests.get(0).headers()).doesNotContainKey("X-Vault-Token");

        nanos.set(79_999_999_999L);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(1);
        nanos.set(80_000_000_000L);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(2);
    }

    @Test
    void aLeaseOfZeroNeverExpiresButAnInvalidRefusedTokenIsReplaced() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.forever\",\"lease_duration\":0}}");
        fake.on("/v1/auth/token/lookup-self", 403, "{\"errors\":[\"permission denied\"]}");
        fake.on("/v1/auth/token/revoke-self", 403, "{\"errors\":[\"permission denied\"]}");
        VaultAuth auth = auth();

        String token = auth.token(deadline());
        nanos.set(Long.MAX_VALUE / 4);
        auth.token(deadline());
        assertThat(logins()).isEqualTo(1);

        // a token another thread has already replaced: its successor is used, no login
        assertThat(auth.renewAfterRefusal("hvs.other", deadline())).isEqualTo(token);
        assertThat(logins()).isEqualTo(1);
        assertThat(auth.renewAfterRefusal(token, deadline())).isEqualTo(token);
        assertThat(logins()).isEqualTo(2);
        assertThat(auth.canRenew()).isTrue();
    }

    @Test
    void aRefusalOfTheTokenAGivenRefusalGaveIsNotAnsweredWithALoginWithinThirtySeconds() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.t\",\"lease_duration\":0}}");
        fake.on("/v1/auth/token/lookup-self", 403, "{\"errors\":[\"permission denied\"]}");
        fake.on("/v1/auth/token/revoke-self", 403, "{\"errors\":[\"permission denied\"]}");
        VaultAuth auth = auth();
        String token = auth.token(deadline());

        // the first refusal: lookup says 403, one login; the repeated request is refused again
        assertThat(auth.renewAfterRefusal(token, deadline())).isEqualTo(token);
        assertThat(logins()).isEqualTo(2);
        auth.repeatAnswered(token, true);

        // within 30 s: a policy denial, no lookup, no login
        assertThat(auth.renewAfterRefusal(token, deadline())).isNull();
        nanos.set(29_999_999_999L);
        assertThat(auth.renewAfterRefusal(token, deadline())).isNull();
        assertThat(count("/v1/auth/token/lookup-self")).isEqualTo(1);
        assertThat(logins()).isEqualTo(2);

        // at 30 s a token that was revoked meanwhile is replaced again
        nanos.set(30_000_000_000L);
        assertThat(auth.renewAfterRefusal(token, deadline())).isEqualTo(token);
        assertThat(count("/v1/auth/token/lookup-self")).isEqualTo(2);
        assertThat(logins()).isEqualTo(3);
    }

    @Test
    void aRepeatThatSucceedsClearsTheBackOffAndAnotherTokensAnswerIsIgnored() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.t\",\"lease_duration\":0}}");
        fake.on("/v1/auth/token/lookup-self", 403, "{\"errors\":[\"permission denied\"]}");
        fake.on("/v1/auth/token/revoke-self", 403, "{\"errors\":[\"permission denied\"]}");
        VaultAuth auth = auth();
        String token = auth.token(deadline());
        assertThat(auth.renewAfterRefusal(token, deadline())).isEqualTo(token);
        auth.repeatAnswered(token, true);

        auth.repeatAnswered("hvs.other", false); // not the current token: ignored, the back-off stays
        assertThat(auth.renewAfterRefusal(token, deadline())).isNull();

        auth.repeatAnswered(token, false); // the repeat succeeded: the refusal was a real invalidation
        assertThat(auth.renewAfterRefusal(token, deadline())).isEqualTo(token);
        assertThat(logins()).isEqualTo(3);
    }

    @Test
    void aValidTokenThatIsRefusedIsAPolicyDenialAndIsNotReplaced() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}");
        fake.on("/v1/auth/token/lookup-self", 200, "{\"data\":{\"id\":\"hvs.one\"}}");
        VaultAuth auth = auth();
        String token = auth.token(deadline());

        for (int i = 0; i < 5; i++) {
            assertThat(auth.renewAfterRefusal(token, deadline())).isNull();
        }

        assertThat(logins()).isEqualTo(1);
        assertThat(count("/v1/auth/token/lookup-self")).isEqualTo(5);
        assertThat(count("/v1/auth/token/revoke-self")).isZero();
        assertThat(auth.token(deadline())).isEqualTo("hvs.one");
    }

    @Test
    void anUnreadableLookupIsNotProofThatTheTokenIsInvalid() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}");
        fake.on("/v1/auth/token/lookup-self", 503, "{\"errors\":[\"Vault is sealed\"]}");
        VaultAuth auth = auth();

        assertThat(auth.renewAfterRefusal(auth.token(deadline()), deadline())).isNull();
        assertThat(logins()).isEqualTo(1);
    }

    @Test
    void anInvalidTokenIsReplacedOnceAndTheOldOneRevoked() {
        sequentialLogins();
        fake.on("/v1/auth/token/lookup-self", 403, "{\"errors\":[\"permission denied\"]}");
        fake.on("/v1/auth/token/revoke-self", 204, "");
        VaultAuth auth = auth();
        String first = auth.token(deadline());

        String second = auth.renewAfterRefusal(first, deadline());

        assertThat(first).isEqualTo("hvs.t1");
        assertThat(second).isEqualTo("hvs.t2");
        assertThat(logins()).isEqualTo(2);
        assertThat(revoked()).containsExactly("hvs.t1");
        // the same stale token reported by a second thread: the successor, no third login
        assertThat(auth.renewAfterRefusal(first, deadline())).isEqualTo("hvs.t2");
        assertThat(logins()).isEqualTo(2);
    }

    @Test
    void theScheduledLoginRevokesTheTokenItReplaces() {
        sequentialLogins();
        fake.on("/v1/auth/token/revoke-self", 204, "");
        VaultAuth auth = auth();

        assertThat(auth.token(deadline())).isEqualTo("hvs.t1");
        assertThat(revoked()).isEmpty();
        nanos.set(80_000_000_000L);
        assertThat(auth.token(deadline())).isEqualTo("hvs.t2");

        assertThat(revoked()).containsExactly("hvs.t1");
    }

    @Test
    void aFailedRevocationDoesNotFailTheLogin() {
        sequentialLogins();
        fake.on("/v1/auth/token/revoke-self", 500, "{\"errors\":[\"boom\"]}");
        VaultAuth auth = auth();
        auth.token(deadline());
        nanos.set(80_000_000_000L);

        assertThat(auth.token(deadline())).isEqualTo("hvs.t2");
        assertThat(revoked()).containsExactly("hvs.t1");
    }

    @Test
    void aWaiterIsBoundedByItsOwnDeadlineWhileAnotherCallsLoginStalls() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        fake.on(
                "/v1/auth/approle/login",
                heldUntil(answer, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}"));
        VaultAuth auth = auth();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = pool.submit(() -> auth.token(deadline()));
            awaitRequest("/v1/auth/approle/login");

            long started = System.nanoTime();
            assertThatThrownBy(() -> auth.token(Instant.now().plusMillis(300)))
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessage("Vault connection 'default': waiting for the AppRole login of another call would exceed"
                            + " max-call-duration PT30S; the job fails and the engine's retry cycle takes over")
                    .hasMessageNotContaining("secret-id-1");
            long waitedMillis = (System.nanoTime() - started) / 1_000_000;
            assertThat(waitedMillis).isBetween(250L, 3_000L);
            assertThat(first).isNotDone();

            answer.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("hvs.one");
        } finally {
            answer.countDown();
            pool.shutdownNow();
        }
        assertThat(logins()).isEqualTo(1);
    }

    @Test
    void aStalledTokenCheckBoundsOtherRefusedCallsButNotCallsWithAValidToken() throws Exception {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}");
        CountDownLatch answer = new CountDownLatch(1);
        fake.on("/v1/auth/token/lookup-self", heldUntil(answer, "{\"data\":{\"id\":\"hvs.one\"}}"));
        VaultAuth auth = auth();
        String token = auth.token(deadline());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> checking = pool.submit(() -> auth.renewAfterRefusal(token, deadline()));
            awaitRequest("/v1/auth/token/lookup-self");

            // the monitor is not held during the lookup: a call whose token is fresh gets it at once
            long started = System.nanoTime();
            assertThat(auth.token(Instant.now().plusMillis(300))).isEqualTo("hvs.one");
            assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(250L);

            assertThatThrownBy(() -> auth.renewAfterRefusal(token, Instant.now().plusMillis(300)))
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessage("Vault connection 'default': waiting for the token check and re-login of another call"
                            + " would exceed max-call-duration PT30S; the job fails and the engine's retry cycle"
                            + " takes over");
            // a fully used-up deadline does not wait at all
            assertThatThrownBy(() -> auth.renewAfterRefusal(token, Instant.now().minusSeconds(1)))
                    .isInstanceOf(VaultConnectorException.class);

            answer.countDown();
            assertThat(checking.get(10, TimeUnit.SECONDS)).isNull(); // valid token: a policy denial
        } finally {
            answer.countDown();
            pool.shutdownNow();
        }
        assertThat(logins()).isEqualTo(1);
        assertThat(count("/v1/auth/token/lookup-self")).isEqualTo(1);
    }

    @Test
    void concurrentCallersShareOneSlowLogin() throws Exception {
        fake.on("/v1/auth/approle/login", exchange -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes =
                    "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        VaultAuth auth = auth();
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> tokens = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tokens.add(pool.submit(() -> {
                    start.await();
                    return auth.token(deadline());
                }));
            }
            start.countDown();
            for (Future<String> token : tokens) {
                assertThat(token.get(30, TimeUnit.SECONDS)).isEqualTo("hvs.one");
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(logins()).isEqualTo(1);
        assertThat(count("/v1/auth/token/revoke-self")).isZero();
    }

    /** Answers {@code body} with 200 once {@code answer} is counted down. */
    private static FakeVault.Answer heldUntil(CountDownLatch answer, String body) {
        return exchange -> {
            try {
                if (!answer.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the test never released the held answer");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while holding the answer", e);
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        };
    }

    /** Waits until the fake has received a request for {@code path}. */
    private void awaitRequest(String path) throws InterruptedException {
        long until = System.nanoTime() + 10_000_000_000L;
        while (count(path) == 0) {
            if (System.nanoTime() - until > 0) {
                throw new AssertionError("no request for " + path + " within 10 s");
            }
            Thread.sleep(10);
        }
    }

    /** Every login answers with a new token, {@code hvs.t1}, {@code hvs.t2}, and so on, valid for 100 s. */
    private void sequentialLogins() {
        AtomicInteger issued = new AtomicInteger();
        fake.on("/v1/auth/approle/login", exchange -> {
            String body =
                    "{\"auth\":{\"client_token\":\"hvs.t" + issued.incrementAndGet() + "\",\"lease_duration\":100}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private long count(String path) {
        return fake.requests.stream().filter(r -> r.path().equals(path)).count();
    }

    /** The tokens that were used to revoke themselves. */
    private List<String> revoked() {
        return fake.requests.stream()
                .filter(r -> r.path().equals("/v1/auth/token/revoke-self"))
                .map(r -> r.headers().get("X-Vault-Token"))
                .toList();
    }

    @Test
    void aLoginAnswerWithoutTokenOrLeaseFails() {
        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"lease_duration\":10}}");
        assertThatThrownBy(() -> auth().token(deadline()))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("Vault AppRole login at auth/approle (connection 'default'): the answer has no"
                        + " auth.client_token");

        fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"t\",\"lease_duration\":-1}}");
        assertThatThrownBy(() -> auth().token(deadline()))
                .hasMessage("Vault AppRole login at auth/approle (connection 'default'): the answer has no valid"
                        + " auth.lease_duration");

        fake.on("/v1/auth/approle/login", 400, "{\"errors\":[\"invalid role or secret ID\"]}");
        assertThatThrownBy(() -> auth().token(deadline()))
                .isInstanceOf(VaultApiException.class)
                .hasMessage("Vault AppRole login at auth/approle (connection 'default') failed with HTTP 400: invalid"
                        + " role or secret ID")
                .hasMessageNotContaining("secret-id-1");
    }

    @Test
    void aFailedLoginFreesTheLockForTheNextCall() throws Exception {
        fake.on("/v1/auth/approle/login", 400, "{\"errors\":[\"invalid role or secret ID\"]}");
        VaultAuth auth = auth();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // the lock is reentrant, so the second call must come from another thread to prove it was released
            Future<String> failing = pool.submit(() -> auth.token(deadline()));
            assertThatThrownBy(() -> failing.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(VaultApiException.class);

            fake.on("/v1/auth/approle/login", 200, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}");
            Future<String> next = pool.submit(() -> auth.token(Instant.now().plusSeconds(5)));
            assertThat(next.get(10, TimeUnit.SECONDS)).isEqualTo("hvs.one");
        } finally {
            pool.shutdownNow();
        }
        assertThat(logins()).isEqualTo(2);
    }

    @Test
    void concurrentRefusedCallsShareOneTokenCheckAndOneRelogin() throws Exception {
        sequentialLogins();
        fake.on("/v1/auth/token/revoke-self", 204, "");
        fake.on("/v1/auth/token/lookup-self", exchange -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = "{\"errors\":[\"permission denied\"]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(403, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        VaultAuth auth = auth();
        String stale = auth.token(deadline());
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> renewed = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                renewed.add(pool.submit(() -> {
                    start.await();
                    return auth.renewAfterRefusal(stale, deadline());
                }));
            }
            start.countDown();
            for (Future<String> token : renewed) {
                assertThat(token.get(30, TimeUnit.SECONDS)).isEqualTo("hvs.t2");
            }
        } finally {
            pool.shutdownNow();
        }
        // the waiters decide again inside the lock and find the newer token: one check, one login, one revocation
        assertThat(count("/v1/auth/token/lookup-self")).isEqualTo(1);
        assertThat(logins()).isEqualTo(2);
        assertThat(revoked()).containsExactly("hvs.t1");
    }

    @Test
    void aWaiterThatIsInterruptedFailsAndKeepsTheInterruptFlag() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        fake.on(
                "/v1/auth/approle/login",
                heldUntil(answer, "{\"auth\":{\"client_token\":\"hvs.one\",\"lease_duration\":100}}"));
        VaultAuth auth = auth();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Boolean> flag = new AtomicReference<>();
        try {
            Future<String> first = pool.submit(() -> auth.token(deadline()));
            awaitRequest("/v1/auth/approle/login");
            Thread waiter = new Thread(() -> {
                try {
                    auth.token(deadline());
                } catch (RuntimeException e) {
                    failure.set(e);
                }
                flag.set(Thread.currentThread().isInterrupted());
            });
            waiter.start();
            Thread.sleep(200); // let it block on the lock; an interrupt before the wait begins fails the same way
            waiter.interrupt();
            waiter.join(10_000);

            assertThat(waiter.isAlive()).isFalse();
            assertThat(failure.get())
                    .isInstanceOf(VaultConnectorException.class)
                    .hasMessage("Interrupted while waiting for the AppRole login of Vault connection 'default'");
            assertThat(flag.get()).isTrue();
            answer.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("hvs.one");
        } finally {
            answer.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aFailedLoginIsNotSharedEachWaitingCallTriesItsOwn() throws Exception {
        fake.on("/v1/auth/approle/login", exchange -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = "{\"errors\":[\"invalid role or secret ID\"]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(400, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        VaultAuth auth = auth();
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> calls = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return auth.token(deadline());
                }));
            }
            start.countDown();
            for (Future<String> call : calls) {
                assertThatThrownBy(() -> call.get(30, TimeUnit.SECONDS)).hasCauseInstanceOf(VaultApiException.class);
            }
        } finally {
            pool.shutdownNow();
        }
        // documented behaviour (README): a failed login is not cached, every call that waited logs in itself
        assertThat(logins()).isEqualTo(threads);
    }
}
