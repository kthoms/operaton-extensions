/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.airtable.AirtableAccountConfig;
import io.github.kthoms.operaton.connector.airtable.AirtablePlugin;
import io.github.kthoms.operaton.connector.airtable.AirtableRegistry;
import io.github.kthoms.operaton.connector.airtable.delegate.AirtableDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AirtableAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.airtable.";
    private static final String BASE = "appA1b2C3d4E5f6G7";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AirtableAutoConfiguration.class));

    @Test
    void bindsEveryAccountPropertyAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-account=events",
                        PREFIX + "accounts.events.access-token=patFAKE.s3cr3t",
                        PREFIX + "accounts.events.base-id=" + BASE,
                        PREFIX + "accounts.events.base-url=https://api.airtable.com/",
                        PREFIX + "accounts.events.connect-timeout=3s",
                        PREFIX + "accounts.events.request-timeout=15s",
                        PREFIX + "accounts.events.max-retries=3",
                        PREFIX + "accounts.events.retry-delay=250ms",
                        PREFIX + "accounts.events.max-retry-wait=35s",
                        PREFIX + "accounts.events.rate-limit-penalty=31s",
                        PREFIX + "accounts.events.max-call-duration=235s",
                        PREFIX + "accounts.events.job-lock-time=PT6M",
                        PREFIX + "accounts.events.retry-unsafe-operations=true",
                        PREFIX + "accounts.events.max-list-records=500",
                        PREFIX + "accounts.events.max-result-bytes=1048576",
                        PREFIX + "accounts.events.string-variable-limit=4000",
                        PREFIX + "accounts.crm.access-token=patFAKE.other",
                        PREFIX + "accounts.crm.base-id=appZ9y8X7w6V5u4T3")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AirtablePlugin.class).hasSingleBean(AirtableDelegate.class);
                    AirtableRegistry registry = context.getBean(AirtableRegistry.class);
                    assertThat(registry.account(null).name()).isEqualTo("events");
                    assertThat(registry.names()).containsExactly("events", "crm");
                    AirtableProperties properties = context.getBean(AirtableProperties.class);
                    assertThat(properties.isEnabled()).isTrue();
                    AirtableAccountConfig events = properties.getAccounts().get("events");
                    assertThat(events.getBaseUrl()).isEqualTo("https://api.airtable.com");
                    assertThat(events.getBaseId()).isEqualTo(BASE);
                    assertThat(events.getAccessToken()).isEqualTo("patFAKE.s3cr3t");
                    assertThat(events.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(events.getRequestTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(events.getMaxRetries()).isEqualTo(3);
                    assertThat(events.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(events.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(35));
                    assertThat(events.getRateLimitPenalty()).isEqualTo(Duration.ofSeconds(31));
                    assertThat(events.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(235));
                    assertThat(events.getJobLockTime()).isEqualTo(Duration.ofMinutes(6));
                    assertThat(events.isRetryUnsafeOperations()).isTrue();
                    assertThat(events.getMaxListRecords()).isEqualTo(500);
                    assertThat(events.getMaxResultBytes()).isEqualTo(1_048_576L);
                    assertThat(events.getStringVariableLimit()).isEqualTo(4000);
                    AirtableAccountConfig crm = properties.getAccounts().get("crm");
                    assertThat(crm.getStringVariableLimit()).isEqualTo(2000);
                    assertThat(crm.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(crm.getRateLimitPenalty()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(crm.getBaseUrl()).isEqualTo("https://api.airtable.com");
                    assertThat(events.toString()).doesNotContain("s3cr3t");
                });
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "accounts.a.access-token=t",
                        PREFIX + "accounts.a.base-id=" + BASE,
                        PREFIX + "accounts.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Airtable account configured"));
    }

    @Test
    void refusesToStartWithAnAccountWithoutToken() {
        runner.withPropertyValues(PREFIX + "accounts.a.base-id=" + BASE)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("access-token (the personal access token) is required"));
    }

    @Test
    void refusesToStartWithAnAccountWithoutBaseId() {
        runner.withPropertyValues(PREFIX + "accounts.a.access-token=t")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("base-id (the id of the base, appXXXXXXXXXXXXXX) is required"));
    }

    @Test
    void refusesToStartWhenOneRequestCanOutlastMaxCallDuration() {
        runner.withPropertyValues(
                        PREFIX + "accounts.a.access-token=t",
                        PREFIX + "accounts.a.base-id=" + BASE,
                        PREFIX + "accounts.a.request-timeout=100s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("one request can take up to PT6M, not below max-call-duration PT4M"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AirtableRegistry.class));
    }
}
