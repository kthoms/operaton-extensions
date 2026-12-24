/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.n8n.CallbackConfig;
import io.github.kthoms.operaton.connector.n8n.N8nConfig;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** One binding assertion for every property of {@link N8nProperties} (TEST-11), and the defaults. */
class N8nPropertiesBindingTest {

    private static final String PREFIX = N8nProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(N8nAutoConfiguration.class))
            .withPropertyValues(PREFIX + "base-url=https://n8n.example.com");

    @Test
    void everyPropertyBindsOntoTheConfiguration() {
        runner.withPropertyValues(
                        PREFIX + "allow-insecure-http=true",
                        PREFIX + "webhooks.onboarding=abc-123",
                        PREFIX + "webhooks.audit=team/audit",
                        PREFIX + "webhook-header-name=X-Token",
                        PREFIX + "webhook-header-value=header-secret",
                        PREFIX + "api-key=api-secret",
                        PREFIX + "connect-timeout=3s",
                        PREFIX + "request-timeout=7s",
                        PREFIX + "max-retries=4",
                        PREFIX + "retry-delay=250ms",
                        PREFIX + "max-retry-wait=9s",
                        PREFIX + "max-call-duration=100s",
                        PREFIX + "string-variable-limit=3000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    N8nProperties properties = context.getBean(N8nProperties.class);
                    N8nConfig config = properties.toConfig();
                    assertThat(config.getBaseUrl()).isEqualTo("https://n8n.example.com");
                    assertThat(config.isAllowInsecureHttp()).isTrue();
                    assertThat(config.getWebhooks())
                            .containsExactlyInAnyOrderEntriesOf(Map.of("onboarding", "abc-123", "audit", "team/audit"));
                    assertThat(config.getWebhookHeaderName()).isEqualTo("X-Token");
                    assertThat(config.getWebhookHeaderValue()).isEqualTo("header-secret");
                    assertThat(config.getApiKey()).isEqualTo("api-secret");
                    assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(config.getMaxRetries()).isEqualTo(4);
                    assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(9));
                    assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(100));
                    assertThat(config.getStringVariableLimit()).isEqualTo(3000);
                });
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        runner.run(context -> {
            N8nConfig config = context.getBean(N8nProperties.class).toConfig();
            assertThat(config.isAllowInsecureHttp()).isFalse();
            assertThat(config.getWebhooks()).isEmpty();
            assertThat(config.getApiKey()).isNull();
            assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
            assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
            assertThat(config.getMaxRetries()).isEqualTo(2);
            assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(500));
            assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(60));
            assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
            assertThat(config.getStringVariableLimit()).isEqualTo(2000);
            N8nProperties.Callback callback =
                    context.getBean(N8nProperties.class).getCallback();
            assertThat(callback.isEnabled()).isFalse();
            assertThat(callback.getPath()).isEqualTo("/operaton-n8n/callback");
            assertThat(callback.getTimestampTolerance()).isEqualTo(Duration.ofMinutes(5));
            assertThat(callback.getRememberedSignatures()).isEqualTo(10_000);
            assertThat(callback.getStringVariableLimit()).isEqualTo(2000);
        });
    }

    @Test
    void everyCallbackPropertyBinds() {
        runner.withPropertyValues(
                        PREFIX + "callback.enabled=true",
                        PREFIX + "callback.path=/hooks/n8n",
                        PREFIX + "callback.secret=0123456789abcdef0123456789abcdef",
                        PREFIX + "callback.timestamp-tolerance=2m",
                        PREFIX + "callback.remembered-signatures=50",
                        PREFIX + "callback.string-variable-limit=1000",
                        PREFIX + "callback.allowed-messages=n8n-result,n8n-failed",
                        PREFIX + "callback.allowed-process-definitions=onboarding-result")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    N8nProperties.Callback callback =
                            context.getBean(N8nProperties.class).getCallback();
                    assertThat(callback.isEnabled()).isTrue();
                    assertThat(callback.getPath()).isEqualTo("/hooks/n8n");
                    CallbackConfig config = callback.toConfig();
                    assertThat(config.getSecret()).isEqualTo("0123456789abcdef0123456789abcdef");
                    assertThat(config.getTimestampTolerance()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(config.getRememberedSignatures()).isEqualTo(50);
                    assertThat(config.getStringVariableLimit()).isEqualTo(1000);
                    assertThat(config.getAllowedMessages()).isEqualTo(Set.of("n8n-result", "n8n-failed"));
                    assertThat(config.getAllowedProcessDefinitions()).isEqualTo(Set.of("onboarding-result"));
                });
    }

    @Test
    void aMalformedDurationOrNumberFailsNamingTheProperty() {
        runner.withPropertyValues(PREFIX + "request-timeout=soon")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "request-timeout"));
        runner.withPropertyValues(PREFIX + "max-retries=many")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "max-retries"));
        runner.withPropertyValues(PREFIX + "max-retries=11")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-retries must be between 0 and 10"));
    }
}
