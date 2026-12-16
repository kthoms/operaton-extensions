/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class GithubAccountConfigTest {

    private static GithubAccountConfig token() {
        GithubAccountConfig config = new GithubAccountConfig();
        config.setToken("t");
        return config;
    }

    private static void rejects(Consumer<GithubAccountConfig> change, String message) {
        GithubAccountConfig config = GithubStub.token();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("acme"))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining(message)
                .hasMessageContaining("acme");
    }

    @Test
    void defaultsPointAtGithubCom() {
        GithubAccountConfig config = token();
        assertThat(config.getBaseUrl()).isEqualTo("https://api.github.com");
        assertThat(config.getApiVersion()).isEqualTo("2022-11-28");
        assertThatCode(() -> config.validate("acme")).doesNotThrowAnyException();
    }

    @Test
    void anEnterpriseServerBaseUrlWithPathIsAccepted() {
        GithubAccountConfig config = token();
        config.setBaseUrl("https://ghe.example.com/api/v3");
        assertThatCode(() -> config.validate("ghe")).doesNotThrowAnyException();
    }

    @Test
    void plainHttpIsRefusedExceptForLoopback() {
        rejects(c -> c.setBaseUrl("http://ghe.example.com/api/v3"), "https");
        GithubAccountConfig local = token();
        local.setBaseUrl("http://127.0.0.1:8080");
        assertThatCode(() -> local.validate("local")).doesNotThrowAnyException();
    }

    @Test
    void refusesBadBaseUrls() {
        rejects(c -> c.setBaseUrl(" "), "base-url");
        rejects(c -> c.setBaseUrl("https://user:pw@api.github.com"), "credentials");
        rejects(c -> c.setBaseUrl("https://api.github.com?x=1"), "query");
        rejects(c -> c.setBaseUrl("not a url"), "base-url");
    }

    @Test
    void needsExactlyOneCredentialKind() {
        rejects(c -> c.setToken(null), "no credential");
        rejects(c -> c.setToken(" "), "no credential");
        rejects(
                c -> {
                    c.setAppId("1");
                    c.setInstallationId("2");
                    c.setPrivateKey("k");
                },
                "not both");
    }

    @Test
    void aGithubAppNeedsItsThreeParts() {
        rejects(
                c -> {
                    c.setToken(null);
                    c.setInstallationId("2");
                    c.setPrivateKey("k");
                },
                "app-id");
        rejects(
                c -> {
                    c.setToken(null);
                    c.setAppId("1");
                    c.setPrivateKey("k");
                },
                "installation-id");
        rejects(
                c -> {
                    c.setToken(null);
                    c.setAppId("1");
                    c.setInstallationId("2");
                },
                "private-key");
        rejects(
                c -> {
                    c.setToken(null);
                    c.setAppId("1");
                    c.setInstallationId("2");
                    c.setPrivateKey("k");
                    c.setPrivateKeyFile("/k.pem");
                },
                "exactly one");
        rejects(
                c -> {
                    c.setToken(null);
                    c.setAppId("1");
                    c.setInstallationId("abc");
                    c.setPrivateKey("k");
                },
                "numeric");
    }

    @Test
    void maxCallDurationIsBoundedByTheRequestTimeoutAndOneHour() {
        rejects(c -> c.setMaxCallDuration(null), "max-call-duration must be at least request-timeout");
        rejects(
                c -> {
                    c.setRequestTimeout(Duration.ofSeconds(20));
                    c.setMaxCallDuration(Duration.ofSeconds(19));
                },
                "max-call-duration must be at least request-timeout");
        rejects(c -> c.setMaxCallDuration(Duration.ofHours(2)), "max-call-duration must not exceed PT1H");
        GithubAccountConfig boundary = token();
        boundary.setRequestTimeout(Duration.ofSeconds(20));
        boundary.setMaxCallDuration(Duration.ofSeconds(20));
        new GithubAccountRegistry(Map.of("acme", boundary), null);
        boundary.setMaxCallDuration(Duration.ofHours(1));
        new GithubAccountRegistry(Map.of("acme", boundary), null);
    }

    @Test
    void theDefaultMaxCallDurationIsFifteenMinutesAndNeverShortensADefaultCall() {
        GithubAccountConfig config = token();
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(15));
        // (3 + 1) x 30s + 3 x 30s = 210s; a GitHub App account makes up to four exchanges: 840s, below the default
        assertThat(config.worstCaseExchange()).isEqualTo(Duration.ofSeconds(210));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(210));
        assertThat(GithubStub.app().worstCaseCall()).isEqualTo(Duration.ofSeconds(840));
        config.setMaxCallDuration(Duration.ofMinutes(2));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofMinutes(2));
        config.setMaxRetries(0);
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void refusesBadLimits() {
        rejects(c -> c.setRequestTimeout(Duration.ZERO), "request-timeout");
        rejects(c -> c.setConnectTimeout(Duration.ofSeconds(-1)), "connect-timeout");
        rejects(c -> c.setRetryDelay(Duration.ZERO), "retry-delay");
        rejects(c -> c.setMaxRetryWait(Duration.ofSeconds(-1)), "max-retry-wait");
        rejects(c -> c.setMaxRetries(-1), "max-retries");
        rejects(c -> c.setMaxRetries(21), "max-retries");
        rejects(c -> c.setApiVersion(""), "api-version");
    }

    @Test
    void messagesNeverContainTheToken() {
        GithubAccountConfig config = GithubStub.token();
        config.setBaseUrl("ftp://x");
        assertThatThrownBy(() -> config.validate("acme")).message().doesNotContain(GithubStub.TOKEN);
    }

    @Test
    void theRegistryRefusesAnInvalidAccountAtStartup() {
        Map<String, GithubAccountConfig> accounts = new LinkedHashMap<>();
        accounts.put("broken", new GithubAccountConfig());
        assertThatThrownBy(() -> new GithubAccountRegistry(accounts, null))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("no credential");
        assertThatThrownBy(() -> new GithubAccountRegistry(Map.of(), null))
                .hasMessageContaining("No GitHub account configured");
    }

    @Test
    void theRegistryRefusesAnUnreadablePrivateKeyAtStartup() {
        GithubAccountConfig app = GithubStub.app();
        app.setPrivateKey("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----");
        assertThatThrownBy(() -> new GithubAccountRegistry(Map.of("app", app), null))
                .isInstanceOf(GithubException.class)
                .hasMessageContaining("not a valid RSA key");
        GithubAccountConfig file = GithubStub.app();
        file.setPrivateKey(null);
        file.setPrivateKeyFile("/does/not/exist.pem");
        assertThatThrownBy(() -> new GithubAccountRegistry(Map.of("file", file), null))
                .hasMessageContaining("cannot read private-key-file");
    }

    @Test
    void resolvesTheDefaultAccount() {
        GithubAccountRegistry one = new GithubAccountRegistry(Map.of("only", GithubStub.token()), null);
        assertThat(one.account(null).account()).isEqualTo("only");
        Map<String, GithubAccountConfig> two = new LinkedHashMap<>();
        two.put("a", GithubStub.token());
        two.put("b", GithubStub.token());
        assertThatThrownBy(() -> new GithubAccountRegistry(two, null).account(null))
                .hasMessageContaining("no default account");
        assertThatThrownBy(() -> new GithubAccountRegistry(two, "c")).hasMessageContaining("default GitHub account");
        assertThat(new GithubAccountRegistry(two, "b").account("").account()).isEqualTo("b");
        assertThatThrownBy(() -> one.account("nope")).hasMessageContaining("Unknown GitHub account");
    }

    @Test
    void aGithubAppCallCanNeedFourExchanges() {
        GithubAccountConfig config = GithubStub.app();
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(20));
        // token request, call, and after a 401 a new token request and the repeated call: 4 x (3 x 10 s + 2 x 20 s)
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(280));
        assertThat(config.worstCaseExchange()).isEqualTo(Duration.ofSeconds(70));
    }

    @Test
    void refusesDurationsLargeEnoughToOverflowTheRetryArithmetic() {
        rejects(c -> c.setRequestTimeout(Duration.ofMinutes(11)), "request-timeout must not exceed");
        rejects(c -> c.setConnectTimeout(Duration.ofMinutes(11)), "connect-timeout must not exceed");
        rejects(c -> c.setRetryDelay(Duration.ofDays(1)), "retry-delay must not exceed");
        rejects(c -> c.setMaxRetryWait(Duration.ofDays(1)), "max-retry-wait must not exceed");
    }

    @Test
    void theRegistryWorksOnASnapshotOfTheConfiguration() {
        GithubAccountConfig config = GithubStub.token();
        GithubAccountRegistry registry = new GithubAccountRegistry(Map.of("a", config), null);
        config.setDefaultOwner("changed");
        config.setRequestTimeout(null);
        assertThat(registry.account("a").defaultOwner()).isEqualTo("acme");
        assertThat(registry.account("a").requestTimeout()).isNotNull();
        assertThat(registry.accountsExceeding(1)).containsExactly("a");
        assertThat(registry.accountsExceeding(Long.MAX_VALUE / 2)).isEmpty();
    }

    @Test
    void worstCaseCallCountsEveryAttemptAndWait() {
        GithubAccountConfig config = token();
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(20));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(70));
    }
}
