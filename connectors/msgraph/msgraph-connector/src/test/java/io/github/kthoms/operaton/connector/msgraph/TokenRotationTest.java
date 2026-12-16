/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Refresh token rotation through the {@link RefreshTokenStore}, invalid_grant, short-lived tokens, the token lock. */
class TokenRotationTest {

    private static final String ROTATED = "rotated-refresh-token-not-real";

    @BeforeEach
    void reset() {
        GraphStub.reset();
    }

    private static final class RecordingStore implements RefreshTokenStore {
        final java.util.concurrent.ConcurrentHashMap<String, StoredRefreshToken> tokens =
                new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.List<String> saved = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public Optional<StoredRefreshToken> load(String account) {
            return Optional.ofNullable(tokens.get(account));
        }

        @Override
        public void save(String account, StoredRefreshToken token) {
            saved.add(account + "=" + token.token());
            tokens.put(account, token);
        }

        void put(String account, String token, String configuredToken) {
            tokens.put(account, new StoredRefreshToken(token, StoredRefreshToken.fingerprint(configuredToken)));
        }
    }

    private TokenProvider provider(GraphAccountConfig config, RefreshTokenStore store, Clock clock, Duration lockWait) {
        config.validate("t");
        return new TokenProvider("t", config, new HttpCaller("test", config, d -> {}), clock, store, lockWait);
    }

    private TokenProvider provider(GraphAccountConfig config, RefreshTokenStore store) {
        return provider(config, store, Clock.systemUTC(), Duration.ofSeconds(30));
    }

    private static void stubRotation(String access, String refresh) {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + access
                                + "\",\"refresh_token\":\"" + refresh + "\"}")));
    }

    @Test
    void aRotatedRefreshTokenIsSavedThroughTheStore() {
        stubRotation("delegated-1", ROTATED);
        RecordingStore store = new RecordingStore();
        TokenProvider tokens = provider(GraphStub.delegated(), store);

        tokens.token();

        assertThat(store.saved).containsExactly("t=" + ROTATED);
    }

    @Test
    void aStoredTokenIsUsedInsteadOfTheConfiguredOneAfterARestart() {
        stubRotation("delegated-1", ROTATED);
        RecordingStore store = new RecordingStore();
        store.put("t", "stored-token-not-real", GraphStub.delegated().getRefreshToken());

        provider(GraphStub.delegated(), store).token();

        GraphStub.SERVER.verify(postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(containing("refresh_token=stored-token-not-real")));
    }

    @Test
    void aChangedConfiguredTokenWinsOverAValidStoredOneAndOverwritesTheStore() {
        // the store holds a valid token of the old service user; the operator configured another user's token
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(
                        containing("refresh_token=" + GraphStub.delegated().getRefreshToken()))
                .willReturn(aResponse()
                        .withBody("{\"expires_in\":3599,\"access_token\":\"new-user\",\"refresh_token\":\"" + ROTATED
                                + "\"}")));
        RecordingStore store = new RecordingStore();
        store.put("t", "old-user-valid-token-not-real", "old-configured-token-not-real");

        assertThat(provider(GraphStub.delegated(), store).token()).isEqualTo("new-user");

        GraphStub.SERVER.verify(
                1,
                postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH))
                        .withRequestBody(containing(
                                "refresh_token=" + GraphStub.delegated().getRefreshToken())));
        GraphStub.SERVER.verify(
                0,
                postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH))
                        .withRequestBody(containing("old-user-valid-token-not-real")));
        // the store entry was overwritten (first with the configured token, then with the rotated one)
        assertThat(store.saved).containsExactly("t=" + GraphStub.delegated().getRefreshToken(), "t=" + ROTATED);
        assertThat(store.tokens.get("t").sourceFingerprint())
                .isEqualTo(StoredRefreshToken.fingerprint(GraphStub.delegated().getRefreshToken()))
                .isNotEqualTo(StoredRefreshToken.fingerprint("old-configured-token-not-real"));
        assertThat(store.tokens.get("t").toString()).doesNotContain(ROTATED);

        // a restart with the same configuration continues with the stored (rotated) token
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(containing("refresh_token=" + ROTATED))
                .willReturn(aResponse().withBody("{\"expires_in\":3599,\"access_token\":\"after-restart\"}")));
        assertThat(provider(GraphStub.delegated(), store).token()).isEqualTo("after-restart");
    }

    @Test
    void worstCaseCallAndTheLockTimeWarning() {
        GraphAccountConfig defaults = GraphStub.app();
        defaults.validate("t");
        // defaults: 30 s lock wait + token (2 x 30 s + 10 s) + call (3 x 30 s + 2 x 20 s) = 230 s, below the default
        // max-call-duration of 240 s and the engine's default job lock time of 300 s, so a
        // default account never triggers the warning
        assertThat(defaults.worstCaseCall()).isEqualTo(Duration.ofSeconds(230));
        assertThat(defaults.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.getMaxRetries()).isEqualTo(2);
        assertThat(defaults.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(20));
        GraphAccountConfig slow = GraphStub.app();
        slow.setRequestTimeout(Duration.ofSeconds(60));
        slow.setMaxRetries(3);
        slow.setMaxRetryWait(Duration.ofSeconds(60));
        slow.setMaxCallDuration(Duration.ofMinutes(11));
        slow.validate("t");
        // 60 s lock wait + token (2 x 60 s + 10 s) + call (4 x 60 s + 3 x 60 s)
        assertThat(slow.worstCaseCall()).isEqualTo(Duration.ofSeconds(610));
        GraphAccountConfig quick = GraphStub.app();
        quick.setRequestTimeout(Duration.ofSeconds(10));
        quick.setMaxRetries(1);
        quick.setMaxRetryWait(Duration.ofSeconds(5));
        quick.validate("t");
        // 10 + (20 + 5) + (20 + 5)
        assertThat(quick.worstCaseCall()).isEqualTo(Duration.ofSeconds(60));
        GraphAccountRegistry registry =
                new GraphAccountRegistry(Map.of("defaults", defaults, "slow", slow, "quick", quick), null);
        assertThat(registry.accountsExceeding(300_000)).containsExactly("slow");
        assertThat(registry.accountsExceeding(610_000)).isEmpty();
        assertThat(registry.accountsExceeding(59_999)).containsExactlyInAnyOrder("defaults", "slow", "quick");
    }

    @Test
    void aRotationWithoutAnAccessTokenIsStillSaved() {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse().withBody("{\"expires_in\":3599,\"refresh_token\":\"" + ROTATED + "\"}")));
        RecordingStore store = new RecordingStore();
        assertThatThrownBy(() -> provider(GraphStub.delegated(), store).token())
                .hasMessageContaining("no access_token");
        assertThat(store.saved).containsExactly("t=" + ROTATED);
    }

    @Test
    void aFailingStoreFailsTheCallLoudly() {
        stubRotation("delegated-1", ROTATED);
        RefreshTokenStore broken = new RefreshTokenStore() {
            @Override
            public Optional<StoredRefreshToken> load(String account) {
                return Optional.empty();
            }

            @Override
            public void save(String account, StoredRefreshToken token) {
                throw new IllegalStateException("vault down");
            }
        };
        assertThatThrownBy(() -> provider(GraphStub.delegated(), broken).token())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("vault down");
    }

    @Test
    void anApplicationAccountNeverTouchesTheStore() {
        RecordingStore store = new RecordingStore();
        provider(GraphStub.app(), store).token();
        assertThat(store.saved).isEmpty();
    }

    @Test
    void invalidGrantNamesTheAccountAndTellsToRenewWithoutQuotingAnyToken() {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"error\":\"invalid_grant\",\"error_description\":\"AADSTS700082: The refresh"
                                + " token has expired " + GraphStub.delegated().getRefreshToken() + "\"}")));
        assertThatThrownBy(() ->
                        provider(GraphStub.delegated(), new RecordingStore()).token())
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("refresh token of Microsoft Graph account 't'")
                .hasMessageContaining("invalid_grant")
                .hasMessageContaining("Conditional Access")
                .hasMessageContaining("Obtain a new refresh token")
                .hasMessageNotContaining(GraphStub.delegated().getRefreshToken())
                .hasMessageNotContaining("AADSTS700082");
    }

    @Test
    void aDeadStoredTokenFallsBackToTheConfiguredOneOnce() {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(containing("refresh_token=dead-stored-not-real"))
                .willReturn(aResponse().withStatus(400).withBody("{\"error\":\"invalid_grant\"}")));
        stubRotationFor(GraphStub.delegated().getRefreshToken());
        RecordingStore store = new RecordingStore();
        store.put("t", "dead-stored-not-real", GraphStub.delegated().getRefreshToken());

        assertThat(provider(GraphStub.delegated(), store).token()).isEqualTo("delegated-2");
        assertThat(store.tokens.get("t").token()).isEqualTo(ROTATED);
    }

    private static void stubRotationFor(String configured) {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .withRequestBody(containing("refresh_token=" + configured))
                .willReturn(aResponse()
                        .withBody("{\"expires_in\":3599,\"access_token\":\"delegated-2\",\"refresh_token\":\"" + ROTATED
                                + "\"}")));
    }

    @Test
    void aTokenOfFiveMinutesOrLessIsStillCachedForAFractionOfItsLifetime() {
        GraphStub.stubToken("short", 300);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        TokenProvider tokens = provider(
                GraphStub.app(), new RecordingStore(), Clock.fixed(now, ZoneOffset.UTC), Duration.ofSeconds(5));
        tokens.token();
        tokens.token();
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));

        GraphStub.stubToken("tiny", 60);
        TokenProvider tiny = provider(
                GraphStub.app(), new RecordingStore(), Clock.fixed(now, ZoneOffset.UTC), Duration.ofSeconds(5));
        assertThat(tiny.token()).isEqualTo("tiny");
        assertThat(tiny.token()).isEqualTo("tiny");
        GraphStub.SERVER.verify(2, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
    }

    @Test
    void aResponseWithoutAPositiveExpiresInFailsLoudly() {
        for (String body : new String[] {
            "{\"access_token\":\"x\"}",
            "{\"access_token\":\"x\",\"expires_in\":0}",
            "{\"access_token\":\"x\",\"expires_in\":-5}"
        }) {
            GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                    .willReturn(aResponse().withBody(body)));
            assertThatThrownBy(() ->
                            provider(GraphStub.app(), new RecordingStore()).token())
                    .hasMessageContaining("no positive expires_in");
        }
    }

    @Test
    void aJobWaitsABoundedTimeForTheTokenRequestOfAnotherJobAndThenFailsLoudly() throws Exception {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(
                        aResponse().withFixedDelay(1500).withBody("{\"expires_in\":3599,\"access_token\":\"slow\"}")));
        TokenProvider tokens =
                provider(GraphStub.app(), new RecordingStore(), Clock.systemUTC(), Duration.ofMillis(200));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<String> first = CompletableFuture.supplyAsync(tokens::token, pool);
            Thread.sleep(300);
            assertThatThrownBy(tokens::token)
                    .isInstanceOf(GraphException.class)
                    .hasMessageContaining("Gave up after PT0.2S waiting for another job")
                    .hasMessageContaining("account 't'");
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("slow");
            assertThat(tokens.token()).isEqualTo("slow");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theTokenRequestRetriesAtMostOnceWhileOtherJobsWait() {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "1")));
        GraphAccountConfig config = GraphStub.app();
        config.setMaxRetries(10);
        assertThatThrownBy(() -> provider(config, new RecordingStore()).token()).hasMessageContaining("HTTP 503");
        GraphStub.SERVER.verify(2, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
    }

    @Test
    void thePluginHandsItsStoreToTheAccountsAndRotationReachesIt() {
        stubRotation("delegated-1", ROTATED);
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/v1.0/ping")).willReturn(aResponse().withBody("{}")));
        RecordingStore store = new RecordingStore();
        GraphConnectorPlugin plugin = new GraphConnectorPlugin();
        plugin.setAccounts(Map.of("teams", GraphStub.delegated()));
        plugin.setRefreshTokenStore(store);
        plugin.preInit(null);

        plugin.getRegistry().account("teams").get("/ping", Map.of());

        assertThat(store.saved).containsExactly("teams=" + ROTATED);
    }
}
