/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.keycloakadmin.internal.KeycloakAdminAction;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Transport behaviour against {@link StubKeycloak}: retries and Retry-After (CFG-11), the bound on a stalled
 * answer (CFG-10), the body and nesting limits (SEC-10), token caching, renewal and a refused token, and a
 * create whose answer names no user (ERR-9).
 */
class TransportTest {

    private static final String USER_JSON = "[{\"id\":\"u-1\",\"username\":\"ada\",\"email\":\"ada@example.org\","
            + "\"enabled\":true,\"emailVerified\":false}]";

    private final StubKeycloak stub = new StubKeycloak();
    private final List<Duration> sleeps = new CopyOnWriteArrayList<>();

    private final CountDownLatch released = new CountDownLatch(1);

    @AfterEach
    void stop() {
        released.countDown();
        stub.close();
    }

    private KeycloakAdminConnectionConfig config() {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl(stub.url());
        config.setRealm("acme");
        config.setClientId("operaton");
        config.setClientSecret("stub-secret");
        config.setMaxRetryWait(Duration.ofSeconds(5));
        return config;
    }

    private KeycloakAdminRegistry registry(KeycloakAdminConnectionConfig config) {
        return new KeycloakAdminRegistry(Map.of("stub", config), null, 2000, sleeps::add, Clock.systemUTC());
    }

    private Map<String, Object> find(KeycloakAdminConnectionConfig config) {
        return KeycloakAdminAction.USER_FIND.execute(registry(config), Map.of("username", "ada"), true);
    }

    @Test
    void retryAfterAtMaxRetryWaitIsHonoured() {
        stub.then(429, "{}", "Retry-After", "5").then(200, USER_JSON);

        assertThat(find(config())).containsEntry("userId", "u-1");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(5));
        assertThat(stub.requests).hasSize(2);
    }

    @Test
    void retryAfterOneSecondAboveMaxRetryWaitFailsTheCallWithoutWaiting() {
        stub.then(429, "{}", "Retry-After", "6");

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak GET /users in realm 'acme' (connection 'stub') answered HTTP 429 and asks to"
                        + " wait PT6S, more than max-retry-wait PT5S; the job fails and the engine's retry cycle"
                        + " takes over");
        assertThat(sleeps).isEmpty();
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void aTransientServerErrorIsRetriedForAReadButNotForADelete() {
        stub.then(503, "{}").then(200, USER_JSON);
        assertThat(find(config())).containsEntry("found", true);
        assertThat(sleeps).hasSize(1);

        stub.then(503, "{}");
        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_DELETE.execute(registry(config()), Map.of("userId", "u-1"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("DELETE /users/{id} in realm 'acme' (connection 'stub') failed with HTTP 503");
        assertThat(stub.requests).last().isEqualTo("DELETE /admin/realms/acme/users/u-1");
        assertThat(stub.requests).hasSize(3);
    }

    @Test
    void retriesStopAfterMaxRetries() {
        KeycloakAdminConnectionConfig config = config();
        config.setMaxRetries(1);
        stub.then(502, "{}").then(502, "{}").then(200, USER_JSON);

        assertThatThrownBy(() -> find(config))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("failed with HTTP 502");
        assertThat(stub.requests).hasSize(2);
    }

    @Test
    void aStalledBodyIsBoundedByTheRequestTimeout() {
        KeycloakAdminConnectionConfig config = config();
        config.setRequestTimeout(Duration.ofSeconds(1));
        config.setMaxRetries(0);
        stub.then(exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            OutputStream out = exchange.getResponseBody();
            out.write("[{".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                // stall the body until the test ends
                released.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        long started = System.nanoTime();

        assertThatThrownBy(() -> find(config))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessage("Cannot call Keycloak GET /users in realm 'acme' (connection 'stub'): HttpTimeoutException"
                        + " (check the network, server-url and the timeouts)");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void aBodyOverTheLimitIsRefused() {
        stub.then(exchange -> {
            exchange.sendResponseHeaders(200, 0); // chunked: no Content-Length to refuse early
            byte[] chunk = new byte[64 * 1024];
            Arrays.fill(chunk, (byte) ' ');
            try (OutputStream out = exchange.getResponseBody()) {
                for (long sent = 0; sent <= KeycloakHttp.MAX_BODY_BYTES; sent += chunk.length) {
                    out.write(chunk);
                }
            } catch (java.io.IOException clientGaveUp) {
                // the connector stops reading at the limit and closes the connection
            }
        });

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("more than the allowed " + KeycloakHttp.MAX_BODY_BYTES + " bytes");
    }

    @Test
    void aBodyAtTheLimitIsRead() {
        StringBuilder json = new StringBuilder(USER_JSON);
        json.append(" ".repeat((int) KeycloakHttp.MAX_BODY_BYTES - json.length()));
        stub.then(200, json.toString());

        assertThat(find(config())).containsEntry("userId", "u-1");
    }

    @Test
    void jsonNestedOneLevelTooDeepIsRefusedAndAtTheLimitIsRead() {
        // the answer array is level 1, the user object level 2: 62 more levels reach the limit of 64
        String atLimit = "[{\"id\":\"u-1\",\"username\":\"ada\",\"enabled\":true,\"emailVerified\":true,\"x\":"
                + "[".repeat(62) + "]".repeat(62) + "}]";
        String tooDeep = "[{\"id\":\"u-1\",\"username\":\"ada\",\"enabled\":true,\"emailVerified\":true,\"x\":"
                + "[".repeat(63) + "]".repeat(63) + "}]";
        stub.then(200, atLimit).then(200, tooDeep);

        assertThat(find(config())).containsEntry("userId", "u-1");
        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("is not valid JSON or nests deeper than 64 levels")
                .hasMessageNotContaining("ada");
    }

    @Test
    void theTokenIsCachedAndRenewedAfterA401() {
        KeycloakAdminRegistry registry = registry(config());
        stub.then(200, USER_JSON).then(200, USER_JSON).then(401, "{}").then(200, USER_JSON);

        for (int i = 0; i < 3; i++) {
            KeycloakAdminAction.USER_FIND.execute(registry, Map.of("username", "ada"), true);
        }

        assertThat(stub.tokensIssued()).isEqualTo(2);
        assertThat(stub.authorizations)
                .containsExactly("Bearer token-1", "Bearer token-1", "Bearer token-1", "Bearer token-2");
    }

    @Test
    void aSecond401FailsTheCall() {
        stub.then(401, "{}").then(401, "{}");

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("failed with HTTP 401");
        assertThat(stub.tokensIssued()).isEqualTo(2);
    }

    @Test
    void aShortLivedTokenIsRenewedBeforeItExpires() {
        stub.expiresIn = 1; // renewed after half its lifetime: the second call, 0.6 s later, gets a new token
        KeycloakAdminRegistry registry = registry(config());
        stub.then(200, USER_JSON).then(200, USER_JSON);

        KeycloakAdminAction.USER_FIND.execute(registry, Map.of("username", "ada"), true);
        await().pollDelay(Duration.ofMillis(600)).until(() -> true);
        KeycloakAdminAction.USER_FIND.execute(registry, Map.of("username", "ada"), true);

        assertThat(stub.tokensIssued()).isEqualTo(2);
    }

    @Test
    void aRefusedTokenRequestNamesTheErrorCodeButNeverTheSecret() {
        stub.tokenStatus = 401;

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminException.class)
                .isNotInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageContaining("unauthorized_client")
                .hasMessageNotContaining("stub-secret");
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void aMalformedTokenAnswerFailsLoudlyAndNeverQuotesTheSecretOrTheToken() {
        Map<String, String> answers = new java.util.LinkedHashMap<>();
        answers.put("{\"token_type\":\"Bearer\",\"expires_in\":300}", "without access_token");
        answers.put("{\"access_token\":\" \",\"token_type\":\"Bearer\",\"expires_in\":300}", "without access_token");
        answers.put(
                "{\"access_token\":\"leaked-token\",\"token_type\":\"mac\",\"expires_in\":300}",
                "type other than Bearer");
        answers.put("{\"access_token\":\"leaked-token\",\"token_type\":\"Bearer\"}", "without a positive expires_in");
        answers.put(
                "{\"access_token\":\"leaked-token\",\"token_type\":\"Bearer\",\"expires_in\":0}",
                "without a positive expires_in");
        answers.put(
                "{\"access_token\":\"leaked-token\",\"token_type\":\"Bearer\",\"expires_in\":-5}",
                "without a positive expires_in");
        answers.put(
                "{\"access_token\":\"leaked-token\",\"token_type\":\"Bearer\",\"expires_in\":\"300\"}",
                "without a positive expires_in");
        answers.put("<html>stub-secret</html>", "token request");

        answers.forEach((body, expected) -> {
            stub.tokenBody = body;
            assertThatThrownBy(() -> find(config()))
                    .as(body)
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageContaining(expected)
                    .hasMessageNotContaining("stub-secret")
                    .hasMessageNotContaining("leaked-token");
        });
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void aServerErrorOfTheTokenEndpointIsRetriedAndThenFailsNamingOnlyTheStatus() {
        stub.tokenStatus = 503;

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("HTTP 503")
                .hasMessageNotContaining("stub-secret");
        assertThat(stub.tokenPaths).hasSize(3); // 1 + max-retries (2)
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void concurrentCallsShareOneTokenRequest() throws Exception {
        int threads = 8;
        stub.tokenDelayMillis = 300; // all threads arrive while the first token request is in flight
        for (int i = 0; i < threads; i++) {
            stub.then(200, USER_JSON);
        }
        KeycloakAdminRegistry registry = registry(config());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Map<String, Object>>> results = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return KeycloakAdminAction.USER_FIND.execute(registry, Map.of("username", "ada"), true);
                }));
            }
            start.countDown();
            for (Future<Map<String, Object>> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).containsEntry("userId", "u-1");
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(stub.tokensIssued()).isEqualTo(1);
        assertThat(stub.requests).hasSize(threads);
    }

    @Test
    void aCallWaitingForAnotherCallsTokenRequestIsBoundedByItsOwnDeadline() throws Exception {
        stub.tokenDelayMillis = 2500;
        KeycloakAdminConnectionConfig config = config();
        KeycloakHttp http = new KeycloakHttp("stub", config, sleeps::add, Clock.systemUTC());
        TokenCache cache = new TokenCache("stub", config, http);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> holder = pool.submit(() -> cache.token(Instant.now().plusSeconds(30)));
            await().atMost(Duration.ofSeconds(5)).until(() -> !stub.tokenPaths.isEmpty());
            long started = System.nanoTime();

            assertThatThrownBy(() -> cache.token(Instant.now().plusMillis(400)))
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining(
                            "waiting for the token request of another call would exceed max-call-duration")
                    .hasMessageNotContaining("stub-secret");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

            assertThat(holder.get(30, TimeUnit.SECONDS)).isEqualTo("token-1");
            assertThat(cache.token(Instant.now().plusSeconds(5))).isEqualTo("token-1");
            assertThat(cache.requests()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anErrorTextWithDigitsOrAtSignsIsLeftOutOfTheMessageAndABodyWithoutTextIsTheStatusOnly() {
        stub.then(400, "{\"errorMessage\":\"User ada@example.org not valid\"}");
        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak GET /users in realm 'acme' (connection 'stub') failed with HTTP 400")
                .hasMessageNotContaining("ada@example.org");

        stub.then(exchange -> {
            byte[] html = "<html>error 42</html>".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html");
            exchange.sendResponseHeaders(400, html.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(html);
            }
        });
        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak GET /users in realm 'acme' (connection 'stub') failed with HTTP 400");

        stub.then(400, "[\"errorMessage\"]");
        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak GET /users in realm 'acme' (connection 'stub') failed with HTTP 400");

        stub.then(400, null);
        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak GET /users in realm 'acme' (connection 'stub') failed with HTTP 400");
    }

    @Test
    void aPlainErrorSentenceIsQuoted() {
        stub.then(400, "{\"errorMessage\":\"Username is required\"}");

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak GET /users in realm 'acme' (connection 'stub') failed with HTTP 400:"
                        + " Username is required");
    }

    @Test
    void aCreateWithoutLocationLeavesTheUserIdUnset() {
        stub.then(201, null);

        Map<String, Object> result =
                KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true);

        assertThat(result).isEmpty();
        assertThat(stub.requests).containsExactly("POST /admin/realms/acme/users");
    }

    @Test
    void aCreateIsNotRepeatedAfterATransientError() {
        stub.then(503, "{}");

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("failed with HTTP 503");
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void aRedirectIsNeverFollowed() {
        stub.then(302, "{}", "Location", "https://elsewhere.example.org/");

        assertThatThrownBy(() -> find(config()))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("failed with HTTP 302");
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void theTokenIsRequestedFromTheAuthRealmAndTheApiCalledInTheManagedRealm() {
        KeycloakAdminConnectionConfig config = config();
        config.setRealm("staff");
        config.setAuthRealm("master");
        stub.then(200, USER_JSON);

        assertThat(find(config)).containsEntry("userId", "u-1");

        assertThat(stub.tokenPaths).containsExactly("/realms/master/protocol/openid-connect/token");
        assertThat(stub.requests)
                .singleElement()
                .satisfies(request -> assertThat(request).startsWith("GET /admin/realms/staff/users?username=ada"));
    }

    @Test
    void withoutAnAuthRealmTheTokenComesFromTheManagedRealm() {
        stub.then(200, USER_JSON);

        find(config());

        assertThat(stub.tokenPaths).containsExactly("/realms/acme/protocol/openid-connect/token");
    }

    @Test
    void aDotSegmentIsRefusedBeforeAnyRequestAndAnEncodedOneIsHarmless() {
        for (String dots : List.of(".", "..")) {
            assertThatThrownBy(() ->
                            KeycloakAdminAction.USER_DELETE.execute(registry(config()), Map.of("userId", dots), true))
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessage("keycloak-admin-user-delete: 'userId' must be 1 to 255 characters without control"
                            + " characters, and not '.' or '..'");
            assertThatThrownBy(() -> KeycloakAdminAction.USER_GROUPS_ADD.execute(
                            registry(config()),
                            Map.of("userId", "u-1", "groups", "/departments/" + dots + "/admins"),
                            true))
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("'groups' must be 1 to 255 characters");
            assertThatThrownBy(() -> KeycloakAdminAction.USER_REALM_ROLES_ADD.execute(
                            registry(config()), Map.of("userId", "u-1", "roles", List.of("employee", dots)), true))
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("'roles' must be 1 to 255 characters");
            assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                            registry(config()), Map.of("userId", "u-1", "client", dots, "roles", "viewer"), true))
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("'client' must be 1 to 255 characters");
        }

        assertThat(stub.requests).isEmpty();
        assertThat(stub.tokenPaths).isEmpty();
    }

    @Test
    void aGroupListIsCheckedAsAWholeBeforeTheFirstLookup() {
        assertThatThrownBy(() -> KeycloakAdminAction.USER_GROUPS_ADD.execute(
                        registry(config()),
                        Map.of(
                                "userId",
                                "u-1",
                                "groups",
                                List.of("/departments/engineering", "/departments/../admins")),
                        true))
                .isInstanceOf(KeycloakAdminException.class);

        assertThat(stub.requests).isEmpty();
    }

    @Test
    void aGroupPathIsSentAsEncodedSegments() {
        stub.then(200, "{\"id\":\"g-1\"}").then(204, null);

        KeycloakAdminAction.USER_GROUPS_ADD.execute(
                registry(config()), Map.of("userId", "u-1", "groups", "/depart ments/a,b"), true);

        assertThat(stub.requests)
                .containsExactly(
                        "GET /admin/realms/acme/group-by-path/depart%20ments/a%2Cb",
                        "PUT /admin/realms/acme/users/u-1/groups/g-1");
    }
}
