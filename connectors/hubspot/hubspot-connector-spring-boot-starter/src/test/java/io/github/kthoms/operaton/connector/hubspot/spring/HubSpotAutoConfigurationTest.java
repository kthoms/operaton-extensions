/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.hubspot.HubSpotAccountConfig;
import io.github.kthoms.operaton.connector.hubspot.HubSpotPlugin;
import io.github.kthoms.operaton.connector.hubspot.HubSpotRegistry;
import io.github.kthoms.operaton.connector.hubspot.delegate.HubSpotDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class HubSpotAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.hubspot.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(HubSpotAutoConfiguration.class));

    @Test
    void bindsAccountsAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-account=sales",
                        PREFIX + "accounts.sales.access-token=pat-na1-s3cr3t",
                        PREFIX + "accounts.sales.base-url=https://api.hubapi.com/",
                        PREFIX + "accounts.sales.max-retries=3",
                        PREFIX + "accounts.sales.max-retry-wait=7s",
                        PREFIX + "accounts.sales.max-call-duration=235s",
                        PREFIX + "accounts.sales.retry-unsafe-operations=true",
                        PREFIX + "accounts.sales.string-variable-limit=4000",
                        PREFIX + "accounts.sales.max-search-records=500",
                        PREFIX + "accounts.sales.job-lock-time=PT6M",
                        PREFIX + "accounts.eu.access-token=pat-eu1-other",
                        PREFIX + "accounts.eu.base-url=https://api-eu1.hubapi.com")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(HubSpotPlugin.class).hasSingleBean(HubSpotDelegate.class);
                    HubSpotRegistry registry = context.getBean(HubSpotRegistry.class);
                    assertThat(registry.account(null).name()).isEqualTo("sales");
                    assertThat(registry.names()).containsExactly("sales", "eu");
                    HubSpotProperties properties = context.getBean(HubSpotProperties.class);
                    HubSpotAccountConfig sales = properties.getAccounts().get("sales");
                    assertThat(sales.getBaseUrl()).isEqualTo("https://api.hubapi.com");
                    assertThat(sales.getMaxRetries()).isEqualTo(3);
                    assertThat(sales.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(sales.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(235));
                    assertThat(sales.isRetryUnsafeOperations()).isTrue();
                    assertThat(sales.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(sales.getMaxSearchRecords()).isEqualTo(500);
                    assertThat(sales.getJobLockTime()).isEqualTo(Duration.ofMinutes(6));
                    assertThat(properties.getAccounts().get("eu").getStringVariableLimit())
                            .isEqualTo(2000);
                    assertThat(properties.getAccounts().get("eu").getBaseUrl()).isEqualTo("https://api-eu1.hubapi.com");
                    assertThat(sales.toString()).doesNotContain("s3cr3t");
                });
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "accounts.a.access-token=t", PREFIX + "accounts.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No HubSpot account configured"));
    }

    @Test
    void refusesToStartWithAnAccountWithoutToken() {
        runner.withPropertyValues(PREFIX + "accounts.a.base-url=https://api.hubapi.com")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("access-token (the private app's access token) is required"));
    }

    @Test
    void refusesToStartWhenOneRequestCanOutlastMaxCallDuration() {
        runner.withPropertyValues(PREFIX + "accounts.a.access-token=t", PREFIX + "accounts.a.request-timeout=100s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "one request can take up to PT5M10S, not below max-call-duration PT4M"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(HubSpotRegistry.class));
    }
}
