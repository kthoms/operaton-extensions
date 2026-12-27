/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Startup validation of the configuration (CFG-7, ERR-5): every bound at, below and above. */
class N8nConfigTest {

    private static N8nConfig valid() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl("https://n8n.example.com");
        config.setWebhooks(Map.of("onboarding", "abc-123"));
        return config;
    }

    private static void assertInvalid(Consumer<N8nConfig> change, String message) {
        N8nConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> new N8nRegistry(config))
                .isInstanceOf(N8nException.class)
                .hasMessageContaining(message);
    }

    @Test
    void aMinimalConfigurationIsValidAndANullOneIsRefused() {
        assertThatCode(() -> new N8nRegistry(valid())).doesNotThrowAnyException();
        assertThatThrownBy(() -> new N8nRegistry(null)).hasMessageContaining("No n8n configuration");
    }

    @Test
    void theBaseUrlIsRequiredAndMustBeHttpsOrLoopback() {
        assertInvalid(c -> c.setBaseUrl(null), "base-url is required");
        assertInvalid(c -> c.setBaseUrl("ftp://n8n.example.com"), "base-url is not a valid");
        assertInvalid(c -> c.setBaseUrl("http://n8n.example.com"), "base-url is not a valid");
        assertInvalid(c -> c.setBaseUrl("https://user:pw@n8n.example.com"), "base-url is not a valid");
        assertInvalid(c -> c.setBaseUrl("https://n8n.example.com?x=1"), "base-url is not a valid");
        assertInvalid(c -> c.setBaseUrl("not a url"), "base-url is not a valid");
        for (String loopback : new String[] {"http://localhost:5678", "http://127.0.0.1:5678", "http://[::1]:5678"}) {
            N8nConfig config = valid();
            config.setBaseUrl(loopback);
            assertThatCode(() -> new N8nRegistry(config)).doesNotThrowAnyException();
        }
        N8nConfig insecure = valid();
        insecure.setBaseUrl("http://n8n.internal:5678");
        insecure.setAllowInsecureHttp(true);
        assertThatCode(() -> new N8nRegistry(insecure)).doesNotThrowAnyException();
    }

    @Test
    void aTrailingSlashOfTheBaseUrlIsRemoved() {
        N8nConfig config = valid();
        config.setBaseUrl("https://n8n.example.com/prefix//");
        assertThat(config.getBaseUrl()).isEqualTo("https://n8n.example.com/prefix");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../etc", "a/../b", "a b", "a?x=1", "a#f", "http://evil.example/x", "a//b", ""})
    void aWebhookPathThatIsNotAPlainPathIsRefused(String path) {
        assertInvalid(c -> c.setWebhooks(Map.of("w", path)), "webhooks.w");
    }

    @Test
    void aWebhookNameThatIsNotAPlainNameIsRefused() {
        assertInvalid(c -> c.setWebhooks(Map.of("bad name", "abc")), "the name 'bad name' is invalid");
    }

    @Test
    void aLeadingSlashOfAWebhookPathIsAccepted() {
        assertThatCode(() -> new N8nRegistry(withWebhook("/abc/def"))).doesNotThrowAnyException();
    }

    private static N8nConfig withWebhook(String path) {
        N8nConfig config = valid();
        config.setWebhooks(Map.of("w", path));
        return config;
    }

    @Test
    void theWebhookHeaderNeedsNameAndValueTogether() {
        assertInvalid(c -> c.setWebhookHeaderName("X-Token"), "must be set together");
        assertInvalid(c -> c.setWebhookHeaderValue("v"), "must be set together");
        assertInvalid(
                c -> {
                    c.setWebhookHeaderName("X Token");
                    c.setWebhookHeaderValue("v");
                },
                "webhook-header-name must consist of");
    }

    @Test
    void anApiKeyWithControlCharactersIsRefused() {
        assertInvalid(c -> c.setApiKey("key\nvalue"), "api-key must consist of printable ASCII");
    }

    @Test
    void durationsAndCountsAreBounded() {
        assertInvalid(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        assertInvalid(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout must be a positive duration");
        assertInvalid(c -> c.setRetryDelay(null), "retry-delay must be a positive duration");
        assertInvalid(c -> c.setMaxRetryWait(Duration.ZERO), "max-retry-wait must be a positive duration");
        assertInvalid(
                c -> c.setMaxCallDuration(Duration.ofSeconds(19)),
                "max-call-duration must be at least request-timeout");
        assertInvalid(c -> c.setMaxRetries(-1), "max-retries must be between 0 and 10");
        assertInvalid(c -> c.setMaxRetries(11), "max-retries must be between 0 and 10");
        assertInvalid(c -> c.setStringVariableLimit(0), "string-variable-limit must be between 1 and 4000");
        assertInvalid(c -> c.setStringVariableLimit(4001), "string-variable-limit must be between 1 and 4000");
        for (int limit : new int[] {1, 2000, 4000}) {
            N8nConfig config = valid();
            config.setStringVariableLimit(limit);
            assertThatCode(() -> new N8nRegistry(config)).doesNotThrowAnyException();
        }
        for (int retries : new int[] {0, 10}) {
            N8nConfig config = valid();
            config.setMaxRetries(retries);
            assertThatCode(() -> new N8nRegistry(config)).doesNotThrowAnyException();
        }
        N8nConfig atTheBound = valid();
        atTheBound.setMaxCallDuration(atTheBound.getRequestTimeout());
        assertThatCode(() -> new N8nRegistry(atTheBound)).doesNotThrowAnyException();
    }

    @Test
    void secretsNeverAppearInToStringOrInTheValidationMessages() {
        N8nConfig config = valid();
        config.setApiKey("api-key-secret-value");
        config.setWebhookHeaderName("X-Token");
        config.setWebhookHeaderValue("header-secret-value");
        assertThat(config.toString()).doesNotContain("api-key-secret-value").doesNotContain("header-secret-value");
        config.setMaxRetries(99);
        assertThatThrownBy(() -> new N8nRegistry(config))
                .hasMessageNotContaining("api-key-secret-value")
                .hasMessageNotContaining("header-secret-value");
    }

    @Test
    void theRegistryWorksOnACopySoLaterChangesDoNotApply() {
        N8nConfig config = valid();
        N8nRegistry registry = new N8nRegistry(config);
        config.setStringVariableLimit(5);
        assertThat(registry.stringVariableLimit()).isEqualTo(N8nConfig.DEFAULT_STRING_VARIABLE_LIMIT);
    }
}
