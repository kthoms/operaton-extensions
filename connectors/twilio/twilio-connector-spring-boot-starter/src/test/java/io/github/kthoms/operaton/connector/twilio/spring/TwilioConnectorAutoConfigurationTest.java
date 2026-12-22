/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.TwilioConnectorPlugin;
import io.github.kthoms.operaton.connector.twilio.delegate.FetchMessageDelegate;
import io.github.kthoms.operaton.connector.twilio.delegate.SendMessageDelegate;
import io.github.kthoms.operaton.connector.twilio.delegate.VerifyCheckDelegate;
import io.github.kthoms.operaton.connector.twilio.delegate.VerifyStartDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class TwilioConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.twilio.";
    private static final String ACCOUNT_SID = "AC" + "0".repeat(32);
    private static final String KEY_SID = "SK" + "1".repeat(32);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TwilioConnectorAutoConfiguration.class));

    @Test
    void bindsAccountsAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(
                        P + "default-account=sms",
                        P + "accounts.sms.account-sid=" + ACCOUNT_SID,
                        P + "accounts.sms.api-key-sid=" + KEY_SID,
                        P + "accounts.sms.api-key-secret=secret",
                        P + "accounts.sms.default-from=+15005550006",
                        P + "accounts.sms.default-verify-service-sid=VA" + "2".repeat(32),
                        P + "accounts.sms.retry-delay=PT2S",
                        P + "accounts.sms.max-retries=5",
                        P + "accounts.other.account-sid=" + ACCOUNT_SID,
                        P + "accounts.other.auth-token=token")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(TwilioConnectorPlugin.class)
                            .hasSingleBean(SendMessageDelegate.class)
                            .hasSingleBean(FetchMessageDelegate.class)
                            .hasSingleBean(VerifyStartDelegate.class)
                            .hasSingleBean(VerifyCheckDelegate.class);
                    TwilioAccountRegistry registry = context.getBean(TwilioAccountRegistry.class);
                    assertThat(registry.account(null).account()).isEqualTo("sms");
                    assertThat(registry.account("sms").config().getRetryDelay()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(registry.account("sms").config().getMaxRetries()).isEqualTo(5);
                    assertThat(registry.account("sms").config().getDefaultFrom())
                            .isEqualTo("+15005550006");
                    assertThat(registry.account("other").config().getAuthToken())
                            .isEqualTo("token");
                });
    }

    @Test
    void refusesToStartWithoutAccounts() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Twilio account configured"));
    }

    @Test
    void refusesToStartWithAnInvalidAccount() {
        runner.withPropertyValues(P + "accounts.sms.account-sid=" + ACCOUNT_SID)
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("no credential"));
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndCanBeRaisedTo4000() {
        runner.withPropertyValues(P + "accounts.sms.account-sid=" + ACCOUNT_SID, P + "accounts.sms.auth-token=token")
                .run(context -> assertThat(
                                context.getBean(TwilioAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(
                        P + "accounts.sms.account-sid=" + ACCOUNT_SID,
                        P + "accounts.sms.auth-token=token",
                        P + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(TwilioAccountRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(
                        P + "accounts.sms.account-sid=" + ACCOUNT_SID,
                        P + "accounts.sms.auth-token=token",
                        P + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(TwilioConnectorPlugin.class));
    }
}
