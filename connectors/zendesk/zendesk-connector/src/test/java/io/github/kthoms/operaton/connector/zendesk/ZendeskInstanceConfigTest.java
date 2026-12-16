/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Startup validation: every invalid value stops the start and names the property and the expected form. */
class ZendeskInstanceConfigTest {

    private static ZendeskInstanceConfig valid() {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setSubdomain("acme");
        config.setEmail("bot@acme.example");
        config.setApiToken("secret-token-value");
        return config;
    }

    private static void rejects(Consumer<ZendeskInstanceConfig> change, String message) {
        ZendeskInstanceConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("acme"))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("Zendesk instance 'acme': " + message);
    }

    @Test
    void aSubdomainWithTokenCredentialsIsValidAndGoesToTheZendeskHost() {
        ZendeskInstanceConfig config = valid();

        assertThatCode(() -> config.validate("acme")).doesNotThrowAnyException();
        assertThat(config.baseUrl()).isEqualTo("https://acme.zendesk.com");
    }

    @Test
    void aBaseUrlWithOAuthIsValidAndTrailingSlashesAreDropped() {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setBaseUrl("https://support.acme.example/");
        config.setOauthAccessToken("oauth-secret");

        assertThatCode(() -> config.validate("acme")).doesNotThrowAnyException();
        assertThat(config.baseUrl()).isEqualTo("https://support.acme.example");
    }

    @Test
    void exactlyOneOfSubdomainAndBaseUrlIsRequired() {
        rejects(c -> c.setSubdomain(null), "exactly one of subdomain and base-url is required");
        rejects(c -> c.setBaseUrl("https://support.acme.example"), "exactly one of subdomain and base-url is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.b", "-acme", "acme-", "acme/evil", "acme@evil.example", "a b", "ac_me", "é"})
    void aSubdomainThatCouldChangeTheHostIsRefused(String subdomain) {
        rejects(
                c -> c.setSubdomain(subdomain),
                "subdomain must be the part of the Zendesk host before .zendesk.com (letters, digits and hyphens, 1 to 63"
                        + " characters)");
    }

    @Test
    void aSubdomainOf63CharactersIsAcceptedAndOneOf64IsNot() {
        ZendeskInstanceConfig ok = valid();
        ok.setSubdomain("a".repeat(63));
        assertThatCode(() -> ok.validate("acme")).doesNotThrowAnyException();

        rejects(
                c -> c.setSubdomain("a".repeat(64)),
                "subdomain must be the part of the Zendesk host before .zendesk.com"
                        + " (letters, digits and hyphens, 1 to 63 characters)");
    }

    @Test
    void credentialsAreRequiredAndTheTwoMethodsDoNotMix() {
        rejects(c -> c.setApiToken(null), "credentials are required: email and api-token, or oauth-access-token");
        rejects(c -> c.setEmail(null), "credentials are required: email and api-token, or oauth-access-token");
        rejects(
                c -> {
                    c.setEmail(null);
                    c.setApiToken(null);
                },
                "credentials are required: email and api-token, or oauth-access-token");
        rejects(
                c -> c.setOauthAccessToken("oauth"),
                "oauth-access-token cannot be combined with email or api-token; configure one method");
    }

    @Test
    void plainHttpIsRefusedForARemoteHostUnlessAllowInsecureHttpIsSet() {
        ZendeskInstanceConfig remote = new ZendeskInstanceConfig();
        remote.setBaseUrl("http://zendesk.internal.example");
        remote.setOauthAccessToken("t");
        assertThatThrownBy(() -> remote.validate("acme"))
                .hasMessage("Zendesk instance 'acme': base-url must use https (http is accepted for loopback hosts, or"
                        + " for any host with allow-insecure-http=true): credentials are sent with every call");

        remote.setAllowInsecureHttp(true);
        assertThatCode(() -> remote.validate("acme")).doesNotThrowAnyException();
        assertThat(remote.usesInsecureHttp()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8080", "http://127.0.0.1:9", "http://[::1]:9"})
    void plainHttpIsAcceptedForLoopbackHosts(String url) {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setBaseUrl(url);
        config.setOauthAccessToken("t");

        assertThatCode(() -> config.validate("acme")).doesNotThrowAnyException();
        assertThat(config.usesInsecureHttp()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://support.example",
                "support.example",
                "https://user:pw@support.example",
                "https://support.example?x=1",
                "https://support.example#f",
                "file:///etc"
            })
    void aBaseUrlThatIsNotAnHttpsEndpointWithoutUserInfoIsRefused(String url) {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setBaseUrl(url);
        config.setOauthAccessToken("t");

        assertThatThrownBy(() -> config.validate("acme"))
                .isInstanceOf(ZendeskException.class)
                .hasMessageStartingWith("Zendesk instance 'acme': base-url ");
    }

    @Test
    void durationsAndRetriesAreBounded() {
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration, was PT0S");
        rejects(
                c -> c.setRequestTimeout(Duration.ofSeconds(-1)),
                "request-timeout must be a positive duration, was PT-1S");
        rejects(
                c -> c.setMaxCallDuration(null),
                "max-call-duration must be at least request-timeout (PT30S), was null");
        rejects(
                c -> c.setMaxCallDuration(Duration.ofSeconds(30).minusMillis(1)),
                "max-call-duration must be at least request-timeout (PT30S), was PT29.999S");
        rejects(
                c -> c.setMaxCallDuration(Duration.ofHours(1).plusMillis(1)),
                "max-call-duration must not exceed PT1H, was PT1H0.001S");
        rejects(c -> c.setMaxRetries(-1), "max-retries must be between 0 and 10, was -1");
        rejects(c -> c.setMaxRetries(11), "max-retries must be between 0 and 10, was 11");
        rejects(
                c -> c.setMaxRetryWait(Duration.ofSeconds(-1)),
                "max-retry-wait must be a non-negative duration, was PT-1S");
        rejects(
                c -> c.setRetryDelay(Duration.ofMinutes(5)),
                "retry-delay must not exceed PT4M (the engine's default job" + " lock time is 5 minutes), was PT5M");

        ZendeskInstanceConfig edge = valid();
        edge.setMaxRetries(0);
        edge.setMaxRetryWait(Duration.ZERO);
        edge.setRetryDelay(Duration.ZERO);
        edge.setMaxCallDuration(Duration.ofHours(1));
        assertThatCode(() -> edge.validate("acme")).doesNotThrowAnyException();
        ZendeskInstanceConfig equal = valid();
        equal.setMaxCallDuration(equal.getRequestTimeout());
        assertThatCode(() -> equal.validate("acme")).doesNotThrowAnyException();
        assertThat(valid().getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
        ZendeskInstanceConfig ten = valid();
        ten.setMaxRetries(10);
        assertThatCode(() -> ten.validate("acme")).doesNotThrowAnyException();
    }

    @Test
    void secretsDoNotAppearInToString() {
        ZendeskInstanceConfig config = valid();
        config.setOauthAccessToken("oauth-secret-value");

        assertThat(config.toString())
                .doesNotContain("secret-token-value")
                .doesNotContain("oauth-secret-value")
                .doesNotContain("bot@acme.example")
                .contains("subdomain=acme");
    }

    @Test
    void theRegistryRefusesNoInstancesBlankNamesNullConfigsAndAnUnknownDefault() {
        assertThatThrownBy(() -> new ZendeskInstanceRegistry(Map.of(), null))
                .hasMessage("No Zendesk instance configured: define at least one under"
                        + " operaton.extensions.connector.zendesk.instances");
        assertThatThrownBy(() -> new ZendeskInstanceRegistry(Map.of(" ", valid()), null))
                .hasMessage("A Zendesk instance needs a non-blank name");
        Map<String, ZendeskInstanceConfig> withNull = new LinkedHashMap<>();
        withNull.put("a", null);
        assertThatThrownBy(() -> new ZendeskInstanceRegistry(withNull, null))
                .hasMessage("Zendesk instance 'a' has no configuration");
        assertThatThrownBy(() -> new ZendeskInstanceRegistry(Map.of("a", valid()), "b"))
                .hasMessage("The default Zendesk instance 'b' is not configured; configured: [a]");
    }

    @Test
    void theRegistryPicksTheDefaultTheOnlyInstanceOrFailsWhenAmbiguous() {
        ZendeskInstanceRegistry single = new ZendeskInstanceRegistry(Map.of("a", valid()), null);
        assertThat(single.instance(null).name()).isEqualTo("a");
        assertThat(single.instance(" ").name()).isEqualTo("a");

        Map<String, ZendeskInstanceConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());
        assertThatThrownBy(() -> new ZendeskInstanceRegistry(two, null).instance(null))
                .hasMessage(
                        "No 'instance' given and no default Zendesk instance configured; configured instances: [a, b]");
        assertThat(new ZendeskInstanceRegistry(two, "b").instance(null).name()).isEqualTo("b");
    }

    @Test
    void anInvalidInstanceStopsTheRegistryAndTheMessageNamesTheInstance() {
        ZendeskInstanceConfig bad = valid();
        bad.setMaxRetries(99);

        assertThatThrownBy(() -> new ZendeskInstanceRegistry(Map.of("bad", bad), null))
                .hasMessage("Zendesk instance 'bad': max-retries must be between 0 and 10, was 99");
    }

    @Test
    void allowInsecureHttpOnARemoteHostIsLoggedAsAWarningAtStartup() {
        Logger logger = (Logger) LoggerFactory.getLogger(ZendeskInstanceRegistry.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ZendeskInstanceConfig config = new ZendeskInstanceConfig();
            config.setBaseUrl("http://zendesk.internal.example");
            config.setOauthAccessToken("super-secret");
            config.setAllowInsecureHttp(true);

            new ZendeskInstanceRegistry(Map.of("insecure", config), null);

            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.WARN);
            assertThat(appender.list.get(0).getFormattedMessage())
                    .contains("Zendesk instance 'insecure': allow-insecure-http is on")
                    .doesNotContain("super-secret");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aSecureConfigurationLogsNoWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(ZendeskInstanceRegistry.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new ZendeskInstanceRegistry(Map.of("ok", valid()), null);
            assertThat(appender.list).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
