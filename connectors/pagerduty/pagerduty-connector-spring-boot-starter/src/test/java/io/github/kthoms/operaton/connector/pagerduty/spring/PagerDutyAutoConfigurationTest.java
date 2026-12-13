/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyConfig;
import io.github.kthoms.operaton.connector.pagerduty.PagerDutyPlugin;
import io.github.kthoms.operaton.connector.pagerduty.PagerDutyRegistry;
import io.github.kthoms.operaton.connector.pagerduty.delegate.PagerDutyDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class PagerDutyAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.pagerduty.";
    private static final String KEY = "abc123def456ghi789jkl012mno345pq";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PagerDutyAutoConfiguration.class));

    @Test
    void bindsEveryPropertyAndRegistersRegistryPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "routing-key=" + KEY,
                        PREFIX + "base-url=https://pagerduty.example.com/",
                        PREFIX + "connect-timeout=3s",
                        PREFIX + "request-timeout=15s",
                        PREFIX + "max-retries=1",
                        PREFIX + "retry-delay=250ms",
                        PREFIX + "max-retry-wait=PT30S",
                        PREFIX + "max-call-duration=100s",
                        PREFIX + "string-variable-limit=4000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(PagerDutyRegistry.class)
                            .hasSingleBean(PagerDutyPlugin.class)
                            .hasSingleBean(PagerDutyDelegate.class);
                    assertThat(context).hasBean("pagerDutyRegistry");
                    assertThat(context).hasBean("pagerDutyPlugin");
                    assertThat(context).hasBean("pagerDutyDelegate");
                    PagerDutyProperties properties = context.getBean(PagerDutyProperties.class);
                    assertThat(properties.isEnabled()).isTrue();
                    assertThat(properties.getRoutingKey()).isEqualTo(KEY);
                    assertThat(properties.getBaseUrl()).isEqualTo("https://pagerduty.example.com/");
                    assertThat(properties.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(properties.getRequestTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(properties.getMaxRetries()).isEqualTo(1);
                    assertThat(properties.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(properties.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(properties.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(100));
                    assertThat(properties.getStringVariableLimit()).isEqualTo(4000);
                    PagerDutyConfig config = properties.toConfig();
                    assertThat(config.getRoutingKey()).isEqualTo(KEY);
                    assertThat(config.getBaseUrl()).isEqualTo("https://pagerduty.example.com");
                    assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(config.getMaxRetries()).isEqualTo(1);
                    assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(100));
                    assertThat(config.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(config.toString()).doesNotContain(KEY);
                    assertThat(context.getBean(PagerDutyPlugin.class).getRegistry())
                            .isSameAs(context.getBean(PagerDutyRegistry.class));
                });
    }

    @Test
    void defaultsEqualThoseOfThePluginConfiguration() {
        runner.withPropertyValues(PREFIX + "routing-key=" + KEY).run(context -> {
            assertThat(context).hasNotFailed();
            PagerDutyConfig mapped = context.getBean(PagerDutyProperties.class).toConfig();
            PagerDutyConfig defaults = new PagerDutyConfig();
            assertThat(mapped.getBaseUrl()).isEqualTo(PagerDutyConfig.DEFAULT_BASE_URL);
            assertThat(mapped.getConnectTimeout()).isEqualTo(defaults.getConnectTimeout());
            assertThat(mapped.getRequestTimeout()).isEqualTo(defaults.getRequestTimeout());
            assertThat(mapped.getMaxRetries()).isEqualTo(defaults.getMaxRetries());
            assertThat(mapped.getRetryDelay()).isEqualTo(defaults.getRetryDelay());
            assertThat(mapped.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(60));
            assertThat(mapped.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
            assertThat(mapped.getStringVariableLimit()).isEqualTo(PagerDutyConfig.DEFAULT_STRING_VARIABLE_LIMIT);
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context)
                    .doesNotHaveBean(PagerDutyRegistry.class)
                    .doesNotHaveBean(PagerDutyPlugin.class)
                    .doesNotHaveBean(PagerDutyDelegate.class);
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserRegistryConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PagerDutyRegistry.class);
            assertThat(context.getBean(PagerDutyRegistry.class)).isSameAs(UserRegistryConfiguration.REGISTRY);
            assertThat(context.getBean(PagerDutyPlugin.class).getRegistry())
                    .isSameAs(UserRegistryConfiguration.REGISTRY);
        });
    }

    @Test
    void refusesToStartWithoutARoutingKey() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("routing-key is required"));
    }

    @Test
    void refusesToStartWithMoreThanTenRetries() {
        runner.withPropertyValues(PREFIX + "routing-key=" + KEY, PREFIX + "max-retries=11")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-retries must be between 0 and 10"));
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(PREFIX + "routing-key=" + KEY, PREFIX + "string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithACallDurationBelowTheRequestTimeout() {
        runner.withPropertyValues(
                        PREFIX + "routing-key=" + KEY, PREFIX + "request-timeout=30s", PREFIX + "max-call-duration=10s")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("max-call-duration"));
    }

    @Configuration(proxyBeanMethods = false)
    static class UserRegistryConfiguration {

        static final PagerDutyRegistry REGISTRY = createRegistry();

        @Bean
        PagerDutyRegistry pagerDutyRegistry() {
            return REGISTRY;
        }

        private static PagerDutyRegistry createRegistry() {
            PagerDutyConfig config = new PagerDutyConfig();
            config.setRoutingKey(KEY);
            return new PagerDutyRegistry(config);
        }
    }
}
