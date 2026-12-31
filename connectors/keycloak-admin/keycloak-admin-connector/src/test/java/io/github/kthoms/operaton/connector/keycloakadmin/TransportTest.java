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
import java.time.ZoneOffset;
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
    /** The answer to {@code GET /users/u-1}: an ordinary user. */
    private static final String USER_OBJECT = "{\"id\":\"u-1\",\"username\":\"ada\",\"enabled\":true}";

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
        // the transport tests grant every role and group; the allow lists are tested on their own below
        config.setAllowedRoles(List.of(KeycloakAdminConnectionConfig.ALLOW_ALL));
        config.setAllowedGroupPaths(List.of(KeycloakAdminConnectionConfig.ALLOW_ALL));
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

        stub.then(200, USER_OBJECT).then(503, "{}");
        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_DELETE.execute(registry(config()), Map.of("userId", "u-1"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("DELETE /users/{id} in realm 'acme' (connection 'stub') failed with HTTP 503");
        assertThat(stub.requests).last().isEqualTo("DELETE /admin/realms/acme/users/u-1");
        assertThat(stub.requests).hasSize(4);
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
        stub.then(200, USER_OBJECT).then(200, "{\"id\":\"g-1\"}").then(204, null);

        KeycloakAdminAction.USER_GROUPS_ADD.execute(
                registry(config()), Map.of("userId", "u-1", "groups", "/depart ments/a,b"), true);

        assertThat(stub.requests)
                .containsExactly(
                        "GET /admin/realms/acme/users/u-1",
                        "GET /admin/realms/acme/group-by-path/depart%20ments/a%2Cb",
                        "PUT /admin/realms/acme/users/u-1/groups/g-1");
    }

    // --- 429 on requests that are not safe to repeat ---------------------------------------------------

    @Test
    void a429WithoutRetryAfterFailsACreateAtOnce() {
        stub.then(429, "{}").then(201, null, "Location", stub.url() + "/admin/realms/acme/users/u-9");

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("Keycloak POST /users in realm 'acme' (connection 'stub') answered HTTP 429 without a"
                        + " usable Retry-After; a request that is not safe to repeat is retried only when the server"
                        + " asks for it with Retry-After, so the job fails and the engine's retry cycle takes over");
        assertThat(stub.requests).containsExactly("POST /admin/realms/acme/users");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void a429WithAnUnparseableRetryAfterFailsACreateAtOnce() {
        stub.then(429, "{}", "Retry-After", "soon");

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("answered HTTP 429 without a usable Retry-After");
        assertThat(stub.requests).hasSize(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void a429WithRetryAfterRetriesACreate() {
        stub.then(429, "{}", "Retry-After", "2")
                .then(201, null, "Location", stub.url() + "/admin/realms/acme/users/u-9");

        assertThat(KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true))
                .containsExactly(Map.entry("userId", "u-9"));
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        assertThat(stub.requests).hasSize(2);
    }

    @Test
    void a429WithoutRetryAfterFailsTheActionsEmailAtOnce() {
        stub.then(200, USER_OBJECT).then(429, "{}").then(204, null);

        assertThatThrownBy(() -> KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL.execute(
                        registry(config()), Map.of("userId", "u-1", "actions", "UPDATE_PASSWORD"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("PUT /users/{id}/execute-actions-email in realm 'acme' (connection 'stub')"
                        + " answered HTTP 429 without a usable Retry-After");
        assertThat(stub.requests)
                .containsExactly(
                        "GET /admin/realms/acme/users/u-1", "PUT /admin/realms/acme/users/u-1/execute-actions-email");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void a429WithoutRetryAfterFailsADeleteAtOnce() {
        stub.then(200, USER_OBJECT).then(429, "{}").then(204, null);

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_DELETE.execute(registry(config()), Map.of("userId", "u-1"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("answered HTTP 429 without a usable Retry-After");
        assertThat(stub.requests).hasSize(2);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void a429WithoutRetryAfterIsStillRetriedWithBackoffForASafeRequest() {
        stub.then(429, "{}").then(200, USER_OBJECT).then(429, "{}").then(204, null);

        assertThat(KeycloakAdminAction.USER_LOGOUT.execute(registry(config()), Map.of("userId", "u-1"), true))
                .containsExactly(Map.entry("userId", "u-1"));
        assertThat(stub.requests)
                .containsExactly(
                        "GET /admin/realms/acme/users/u-1",
                        "GET /admin/realms/acme/users/u-1",
                        "POST /admin/realms/acme/users/u-1/logout",
                        "POST /admin/realms/acme/users/u-1/logout");
        assertThat(sleeps).hasSize(2);
    }

    // --- service-account users -------------------------------------------------------------------------

    @Test
    void aUserLinkedToAClientIsRefusedBeforeTheChange() {
        stub.then(200, "{\"id\":\"u-1\",\"username\":\"robot\",\"serviceAccountClientId\":\"billing\"}");

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_DELETE.execute(registry(config()), Map.of("userId", "u-1"), true))
                .isInstanceOf(KeycloakAdminException.class)
                .isNotInstanceOf(KeycloakAdminApiException.class)
                .hasMessage("keycloak-admin-user-delete: the user is the service-account user of a client in realm"
                        + " 'acme'; operations on existing users refuse service-account users")
                .hasMessageNotContaining("u-1")
                .hasMessageNotContaining("billing");
        assertThat(stub.requests).containsExactly("GET /admin/realms/acme/users/u-1");
    }

    @Test
    void aUserNamedLikeAServiceAccountIsRefusedAlsoWhenFoundByUsername() {
        stub.then(200, "[{\"id\":\"u-2\",\"username\":\"service-account-billing\"}]")
                .then(200, "{\"id\":\"u-2\",\"username\":\"service-account-billing\",\"enabled\":true}");

        assertThatThrownBy(() -> KeycloakAdminAction.USER_DISABLE.execute(
                        registry(config()), Map.of("username", "service-account-billing"), true))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("refuse service-account users");
        assertThat(stub.requests).hasSize(2).noneMatch(request -> request.startsWith("PUT "));
    }

    @Test
    void anOrdinaryUserIsChangedAfterTheCheck() {
        stub.then(200, USER_OBJECT).then(204, null);

        assertThat(KeycloakAdminAction.USER_DELETE.execute(registry(config()), Map.of("userId", "u-1"), true))
                .containsExactly(Map.entry("userId", "u-1"));
        assertThat(stub.requests)
                .containsExactly("GET /admin/realms/acme/users/u-1", "DELETE /admin/realms/acme/users/u-1");
    }

    // --- allowed-roles and allowed-group-paths, checked before any request -------------------------------

    private Map<String, Object> roles(KeycloakAdminConnectionConfig config, KeycloakAdminAction action, Object roles) {
        return action.execute(registry(config), Map.of("userId", "u-1", "client", "intranet", "roles", roles), false);
    }

    @Test
    void aClientRoleEntryMatchesOnlyThatClientsRole() {
        KeycloakAdminConnectionConfig config = config();
        config.setAllowedRoles(List.of("reader", "intranet/editor", "https://app.example.org/saml/viewer"));

        // realm role "editor" is not "intranet/editor"; client role "reader" of intranet is not realm "reader"
        assertThatThrownBy(() -> roles(config, KeycloakAdminAction.USER_REALM_ROLES_ADD, "editor"))
                .hasMessage("keycloak-admin-user-realm-roles-add: a role in parameter 'roles' is not in the"
                        + " connection's allowed-roles");
        assertThatThrownBy(() -> roles(config, KeycloakAdminAction.USER_CLIENT_ROLES_ADD, "reader"))
                .hasMessage("keycloak-admin-user-client-roles-add: a role in parameter 'roles' is not in the"
                        + " connection's allowed-roles (a client role is listed as <clientId>/<roleName>)");
        // another client's role of the same name
        assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_REMOVE.execute(
                        registry(config), Map.of("userId", "u-1", "client", "crm", "roles", "editor"), true))
                .hasMessageContaining("allowed-roles");
        // a role name with '/' cannot be matched unambiguously against "<clientId>/<roleName>"
        assertThatThrownBy(() -> roles(config, KeycloakAdminAction.USER_REALM_ROLES_ADD, "intranet/editor"))
                .hasMessageContaining("contains '/', which the connection's allowed-roles cannot name unambiguously");
        assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                        registry(config),
                        Map.of("userId", "u-1", "client", "https://app.example.org", "roles", "saml/viewer"),
                        true))
                .hasMessageContaining("contains '/'");
        assertThat(stub.requests).isEmpty();
        assertThat(stub.tokenPaths).isEmpty();
    }

    @Test
    void aListedClientRoleIsGranted() {
        KeycloakAdminConnectionConfig config = config();
        config.setAllowedRoles(List.of("https://app.example.org/saml/viewer"));
        stub.then(200, USER_OBJECT)
                .then(200, "[{\"id\":\"c-1\",\"clientId\":\"https://app.example.org/saml\"}]")
                .then(200, "{\"id\":\"r-1\",\"name\":\"viewer\"}")
                .then(204, null);

        assertThat(KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                        registry(config),
                        Map.of("userId", "u-1", "client", "https://app.example.org/saml", "roles", "viewer"),
                        true))
                .containsEntry("roleCount", 1);
        assertThat(stub.requests).last().isEqualTo("POST /admin/realms/acme/users/u-1/role-mappings/clients/c-1");
    }

    @Test
    void anEmptyAllowListRefusesEveryRoleAndGroupAndTheStarAllowsAll() {
        KeycloakAdminConnectionConfig closed = config();
        closed.setAllowedRoles(List.of());
        closed.setAllowedGroupPaths(List.of());

        assertThatThrownBy(() -> roles(closed, KeycloakAdminAction.USER_REALM_ROLES_ADD, "employee"))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("allowed-roles is empty, which refuses every role change")
                .hasMessageContaining("'*'");
        assertThatThrownBy(() -> KeycloakAdminAction.USER_GROUPS_REMOVE.execute(
                        registry(closed), Map.of("userId", "u-1", "groups", "/staff"), true))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("allowed-group-paths is empty, which refuses every group membership change");
        assertThat(stub.requests).isEmpty();

        // '*' allows any role, and groups by id
        stub.then(200, USER_OBJECT).then(204, null);
        assertThat(KeycloakAdminAction.USER_GROUPS_ADD.execute(
                        registry(config()), Map.of("userId", "u-1", "groups", "g-7"), true))
                .containsEntry("groupCount", 1);
        assertThat(stub.requests).last().isEqualTo("PUT /admin/realms/acme/users/u-1/groups/g-7");
    }

    // --- 429 with every shape of Retry-After on requests that are not safe to repeat ---------------------

    private KeycloakAdminRegistry registryAt(KeycloakAdminConnectionConfig config, Clock clock) {
        return new KeycloakAdminRegistry(Map.of("stub", config), null, 2000, sleeps::add, clock);
    }

    @Test
    void aRetryAfterOfZeroSecondsIsAUsableGoAheadForACreate() {
        stub.then(429, "{}", "Retry-After", "0")
                .then(201, null, "Location", stub.url() + "/admin/realms/acme/users/u-9");

        assertThat(KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true))
                .containsExactly(Map.entry("userId", "u-9"));
        assertThat(sleeps).containsExactly(Duration.ZERO);
        assertThat(stub.requests).containsExactly("POST /admin/realms/acme/users", "POST /admin/realms/acme/users");
    }

    @Test
    void aRetryAfterHttpDateIsAUsableGoAheadForADelete() {
        Clock clock = Clock.fixed(Instant.parse("2015-10-21T07:28:00Z"), ZoneOffset.UTC);
        stub.then(200, USER_OBJECT)
                .then(429, "{}", "Retry-After", "Wed, 21 Oct 2015 07:28:03 GMT")
                .then(204, null);

        assertThat(KeycloakAdminAction.USER_DELETE.execute(registryAt(config(), clock), Map.of("userId", "u-1"), true))
                .containsExactly(Map.entry("userId", "u-1"));
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
        assertThat(stub.requests)
                .containsExactly(
                        "GET /admin/realms/acme/users/u-1",
                        "DELETE /admin/realms/acme/users/u-1",
                        "DELETE /admin/realms/acme/users/u-1");
    }

    @Test
    void aRetryAfterDateInThePastWaitsNothingForTheActionsEmail() {
        Clock clock = Clock.fixed(Instant.parse("2015-10-21T07:28:00Z"), ZoneOffset.UTC);
        stub.then(200, USER_OBJECT)
                .then(429, "{}", "Retry-After", "Tue, 20 Oct 2015 07:28:00 GMT")
                .then(204, null);

        assertThat(KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL.execute(
                        registryAt(config(), clock), Map.of("userId", "u-1", "actions", "UPDATE_PASSWORD"), true))
                .containsEntry("userId", "u-1");
        assertThat(sleeps).containsExactly(Duration.ZERO);
        assertThat(stub.requests).hasSize(3);
    }

    @Test
    void aRetryAfterThatIsNotASecondsCountOrADateFailsADeleteAtOnce() {
        for (String garbage : List.of("-1", "1.5", "", "5s", "Wed, 99 Foo 2015 07:28:03 GMT")) {
            StubKeycloak own = new StubKeycloak();
            try {
                own.then(200, USER_OBJECT)
                        .then(429, "{}", "Retry-After", garbage)
                        .then(204, null);
                KeycloakAdminConnectionConfig config = config();
                config.setServerUrl(own.url());

                assertThatThrownBy(() -> KeycloakAdminAction.USER_DELETE.execute(
                                registry(config), Map.of("userId", "u-1"), true))
                        .as("Retry-After '%s'", garbage)
                        .isInstanceOf(KeycloakAdminApiException.class)
                        .hasMessageContaining("answered HTTP 429 without a usable Retry-After");
                assertThat(own.requests).as(garbage).hasSize(2);
            } finally {
                own.close();
            }
        }
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aRetryAfterAboveMaxRetryWaitFailsACreateWithoutWaiting() {
        stub.then(429, "{}", "Retry-After", "6").then(201, null);

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", "ada"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("answered HTTP 429 and asks to wait PT6S, more than max-retry-wait PT5S");
        assertThat(sleeps).isEmpty();
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void aRetryAfterRetriesTheActionsEmailAndTheSecondAnswerIsTheResult() {
        stub.then(200, USER_OBJECT).then(429, "{}", "Retry-After", "1").then(204, null);

        assertThat(KeycloakAdminAction.USER_EXECUTE_ACTIONS_EMAIL.execute(
                        registry(config()), Map.of("userId", "u-1", "actions", "UPDATE_PASSWORD"), true))
                .containsEntry("userId", "u-1");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(1));
        assertThat(stub.requests)
                .containsExactly(
                        "GET /admin/realms/acme/users/u-1",
                        "PUT /admin/realms/acme/users/u-1/execute-actions-email",
                        "PUT /admin/realms/acme/users/u-1/execute-actions-email");
    }

    // --- every operation on an existing user reads it first and refuses a service-account user ------------

    @Test
    void everyOperationOnAnExistingUserStopsAfterTheReadOfAServiceAccountUser() {
        Map<String, Object> parameters = new java.util.HashMap<>();
        parameters.put("userId", "u-1");
        parameters.put("groups", "/staff");
        parameters.put("roles", "viewer");
        parameters.put("client", "intranet");
        parameters.put("actions", "UPDATE_PASSWORD");
        parameters.put("firstName", "Mallory");
        int checked = 0;
        for (KeycloakAdminAction action : KeycloakAdminAction.values()) {
            if (action == KeycloakAdminAction.USER_CREATE || action == KeycloakAdminAction.USER_FIND) {
                continue;
            }
            StubKeycloak own = new StubKeycloak();
            try {
                own.then(200, "{\"id\":\"u-1\",\"username\":\"service-account-billing\"}");
                KeycloakAdminConnectionConfig config = config();
                config.setServerUrl(own.url());

                assertThatThrownBy(() -> action.execute(registry(config), parameters, false))
                        .as(action.id())
                        .isInstanceOf(KeycloakAdminException.class)
                        .isNotInstanceOf(KeycloakAdminApiException.class)
                        .hasMessageEndingWith("operations on existing users refuse service-account users");
                assertThat(own.requests).as(action.id()).containsExactly("GET /admin/realms/acme/users/u-1");
            } finally {
                own.close();
            }
            checked++;
        }
        assertThat(checked).isEqualTo(KeycloakAdminAction.values().length - 2).isEqualTo(11);
    }

    @Test
    void anUnknownUserFailsTheReadBeforeAnyChange() {
        stub.then(404, "{\"error\":\"User not found\"}");

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_LOGOUT.execute(registry(config()), Map.of("userId", "u-1"), true))
                .isInstanceOf(KeycloakAdminApiException.class)
                .hasMessageContaining("GET /users/{id}");
        assertThat(stub.requests).containsExactly("GET /admin/realms/acme/users/u-1");
    }

    // --- allow-list matrix: paths against ids, the star, names with a slash --------------------------------

    @Test
    void aPathListRefusesGroupIdsAndUnlistedPathsBeforeAnyRequest() {
        KeycloakAdminConnectionConfig config = config();
        config.setAllowedGroupPaths(List.of("/staff/engineering"));

        for (KeycloakAdminAction action :
                List.of(KeycloakAdminAction.USER_GROUPS_ADD, KeycloakAdminAction.USER_GROUPS_REMOVE)) {
            assertThatThrownBy(() -> action.execute(registry(config), Map.of("userId", "u-1", "groups", "g-7"), true))
                    .as(action.id())
                    .hasMessageContaining("lists paths, so parameter 'groups' must hold group paths, not ids");
            assertThatThrownBy(() ->
                            action.execute(registry(config), Map.of("userId", "u-1", "groups", "/staff/sales"), true))
                    .as(action.id())
                    .hasMessageContaining("is not in the connection's allowed-group-paths");
            // a listed path next to an unlisted one: nothing is done for the listed one either
            assertThatThrownBy(() -> action.execute(
                            registry(config),
                            Map.of("userId", "u-1", "groups", List.of("/staff/engineering", "/staff/sales")),
                            true))
                    .as(action.id())
                    .hasMessageContaining("is not in the connection's allowed-group-paths");
        }
        assertThat(stub.requests).isEmpty();
        assertThat(stub.tokenPaths).isEmpty();
    }

    @Test
    void aListedPathIsLookedUpAfterTheUserRead() {
        KeycloakAdminConnectionConfig config = config();
        config.setAllowedGroupPaths(List.of("/staff/engineering"));
        stub.then(200, USER_OBJECT).then(200, "{\"id\":\"g-1\"}").then(204, null);

        assertThat(KeycloakAdminAction.USER_GROUPS_ADD.execute(
                        registry(config), Map.of("userId", "u-1", "groups", "/staff/engineering"), true))
                .containsEntry("groupCount", 1);
        assertThat(stub.requests.get(0)).isEqualTo("GET /admin/realms/acme/users/u-1");
        assertThat(stub.requests).last().isEqualTo("PUT /admin/realms/acme/users/u-1/groups/g-1");
    }

    @Test
    void theStarAllowsARoleNameWithASlashAsRealmAndAsClientRole() {
        stub.then(200, USER_OBJECT)
                .then(200, "{\"id\":\"r-1\",\"name\":\"a/b\"}")
                .then(204, null);
        assertThat(KeycloakAdminAction.USER_REALM_ROLES_ADD.execute(
                        registry(config()), Map.of("userId", "u-1", "roles", "a/b"), true))
                .containsEntry("roleCount", 1);

        stub.then(200, USER_OBJECT)
                .then(200, "[{\"id\":\"c-1\",\"clientId\":\"x/y\"}]")
                .then(200, "{\"id\":\"r-2\",\"name\":\"b/c\"}")
                .then(204, null);
        assertThat(KeycloakAdminAction.USER_CLIENT_ROLES_REMOVE.execute(
                        registry(config()), Map.of("userId", "u-1", "client", "x/y", "roles", "b/c"), true))
                .containsEntry("roleCount", 1);
    }

    @Test
    void aClientIdWithASlashIsListedAsClientIdSlashRoleAndOnlyThatEntryMatches() {
        KeycloakAdminConnectionConfig config = config();
        config.setAllowedRoles(List.of("https://app.example.org/saml/viewer"));

        // client "https://app.example.org" with role "saml/viewer" has a slash in the role: refused, ambiguous
        assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                        registry(config),
                        Map.of("userId", "u-1", "client", "https://app.example.org", "roles", "saml/viewer"),
                        true))
                .hasMessageContaining("contains '/'");
        // another role of the listed client
        assertThatThrownBy(() -> KeycloakAdminAction.USER_CLIENT_ROLES_ADD.execute(
                        registry(config),
                        Map.of("userId", "u-1", "client", "https://app.example.org/saml", "roles", "editor"),
                        true))
                .hasMessageContaining("allowed-roles (a client role is listed as <clientId>/<roleName>)");
        // a realm role named like the listed role's last part
        assertThatThrownBy(() -> KeycloakAdminAction.USER_REALM_ROLES_REMOVE.execute(
                        registry(config), Map.of("userId", "u-1", "roles", "viewer"), true))
                .hasMessage("keycloak-admin-user-realm-roles-remove: a role in parameter 'roles' is not in the"
                        + " connection's allowed-roles");
        assertThat(stub.requests).isEmpty();
        assertThat(stub.tokenPaths).isEmpty();
    }

    // --- fix pass: the answer must be the user itself; create refuses the service-account prefix ----------

    @Test
    void aReadThatDoesNotAnswerTheRequestedUserStopsEveryOperationBeforeTheChange() {
        // "profile", "count" and similar ids address other resources of the Admin API
        for (String answer : List.of(
                "{\"realm\":\"acme\",\"attributes\":[]}",
                "{\"id\":\"other\",\"username\":\"ada\"}",
                "{\"id\":\"profile\"}",
                "{\"id\":\"profile\",\"username\":7}",
                "{\"id\":\"profile\",\"username\":null}")) {
            for (KeycloakAdminAction action : KeycloakAdminAction.values()) {
                if (action == KeycloakAdminAction.USER_CREATE || action == KeycloakAdminAction.USER_FIND) {
                    continue;
                }
                StubKeycloak own = new StubKeycloak();
                try {
                    own.then(200, answer);
                    KeycloakAdminConnectionConfig config = config();
                    config.setServerUrl(own.url());
                    Map<String, Object> parameters = new java.util.HashMap<>();
                    parameters.put("userId", "profile");
                    parameters.put("groups", "/staff");
                    parameters.put("roles", "viewer");
                    parameters.put("client", "intranet");
                    parameters.put("actions", "UPDATE_PASSWORD");
                    parameters.put("firstName", "Mallory");

                    assertThatThrownBy(() -> action.execute(registry(config), parameters, false))
                            .as(action.id() + " / " + answer)
                            .isInstanceOf(KeycloakAdminException.class)
                            .isNotInstanceOf(KeycloakAdminApiException.class)
                            .hasMessageContaining("did not answer the user with the requested id");
                    assertThat(own.requests).as(action.id()).containsExactly("GET /admin/realms/acme/users/profile");
                } finally {
                    own.close();
                }
            }
        }
    }

    @Test
    void aReadThatAnswersAnArrayFailsTheCallBeforeTheChange() {
        stub.then(200, "[{\"id\":\"u-1\",\"username\":\"ada\"}]");

        assertThatThrownBy(() ->
                        KeycloakAdminAction.USER_DISABLE.execute(registry(config()), Map.of("userId", "u-1"), true))
                .isInstanceOf(KeycloakAdminException.class);
        assertThat(stub.requests).containsExactly("GET /admin/realms/acme/users/u-1");
    }

    @Test
    void createRefusesTheServiceAccountPrefixInAnyCaseBeforeAnyRequest() {
        for (String name : List.of("service-account-billing", "Service-Account-Billing", "SERVICE-ACCOUNT-x")) {
            assertThatThrownBy(() ->
                            KeycloakAdminAction.USER_CREATE.execute(registry(config()), Map.of("username", name), true))
                    .as(name)
                    .isInstanceOf(KeycloakAdminException.class)
                    .isNotInstanceOf(KeycloakAdminApiException.class)
                    .hasMessageContaining("is reserved for the service-account users of clients");
        }
        assertThat(stub.requests).isEmpty();
        assertThat(stub.tokenPaths).isEmpty();
    }

    @Test
    void createAcceptsANameThatOnlyResemblesThePrefix() {
        stub.then(201, null, "Location", stub.url() + "/admin/realms/acme/users/u-5")
                .then(201, null, "Location", stub.url() + "/admin/realms/acme/users/u-6");

        assertThat(KeycloakAdminAction.USER_CREATE.execute(
                        registry(config()), Map.of("username", "service-account"), true))
                .containsEntry("userId", "u-5");
        assertThat(KeycloakAdminAction.USER_CREATE.execute(
                        registry(config()), Map.of("username", "my-service-account-x"), true))
                .containsEntry("userId", "u-6");
    }

    @Test
    void updateChecksItsValuesBeforeTheFirstRequest() {
        Map<String, Object> verifiedTrue = Map.of("userId", "u-1", "emailVerified", "true");
        // the stub connection does not allow emailVerified=true
        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(registry(config()), verifiedTrue, true))
                .hasMessageContaining("allow-email-verified");
        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(
                        registry(config()), Map.of("userId", "u-1", "emailVerified", "maybe"), true))
                .isInstanceOf(KeycloakAdminException.class);
        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(
                        registry(config()), Map.of("userId", "u-1", "attributes", "not json"), true))
                .isInstanceOf(KeycloakAdminException.class);
        assertThatThrownBy(() -> KeycloakAdminAction.USER_UPDATE.execute(
                        registry(config()), Map.of("userId", "u-1", "requiredActions", "bad action!"), true))
                .isInstanceOf(KeycloakAdminException.class);
        assertThat(stub.requests).isEmpty();
        assertThat(stub.tokenPaths).isEmpty();
    }
}
