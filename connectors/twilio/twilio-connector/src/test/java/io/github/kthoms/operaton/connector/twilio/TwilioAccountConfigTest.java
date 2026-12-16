/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class TwilioAccountConfigTest {

    private static TwilioAccountConfig valid() {
        TwilioAccountConfig config = new TwilioAccountConfig();
        config.setAccountSid(TwilioStub.ACCOUNT_SID);
        config.setAuthToken(TwilioStub.AUTH_TOKEN);
        return config;
    }

    private static void assertRejected(Consumer<TwilioAccountConfig> change, String message) {
        TwilioAccountConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("acct"))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("Twilio account 'acct'")
                .hasMessageContaining(message)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(TwilioStub.AUTH_TOKEN));
    }

    @Test
    void acceptsAnAuthTokenAccountAndAnApiKeyAccount() {
        assertThatCode(() -> valid().validate("a")).doesNotThrowAnyException();
        TwilioAccountConfig key = new TwilioAccountConfig();
        key.setAccountSid(TwilioStub.ACCOUNT_SID);
        key.setApiKeySid(TwilioStub.API_KEY_SID);
        key.setApiKeySecret("s");
        assertThatCode(() -> key.validate("k")).doesNotThrowAnyException();
    }

    @Test
    void refusesBadAccountSidAndCredentials() {
        assertRejected(c -> c.setAccountSid(null), "account-sid is required");
        assertRejected(c -> c.setAccountSid("AC123"), "account-sid is required");
        assertRejected(c -> c.setAuthToken(null), "no credential");
        assertRejected(c -> c.setApiKeySid(TwilioStub.API_KEY_SID), "not both");
        assertRejected(
                c -> {
                    c.setAuthToken(null);
                    c.setApiKeySid(TwilioStub.API_KEY_SID);
                },
                "needs both");
        assertRejected(
                c -> {
                    c.setAuthToken(null);
                    c.setApiKeySid("SKshort");
                    c.setApiKeySecret("x");
                },
                "api-key-sid must be");
    }

    @Test
    void refusesPlainHttpExceptForLoopback() {
        assertRejected(c -> c.setBaseUrl("http://api.twilio.com/2010-04-01"), "must use https");
        assertRejected(c -> c.setVerifyBaseUrl("http://verify.example.com/v2"), "must use https");
        assertRejected(c -> c.setBaseUrl("ftp://api.twilio.com"), "http(s)");
        assertRejected(c -> c.setBaseUrl("https://user:pw@api.twilio.com/2010-04-01"), "user information");
        TwilioAccountConfig local = valid();
        local.setBaseUrl("http://localhost:8089/2010-04-01/");
        local.validate("local");
        assertThat(local.getBaseUrl()).isEqualTo("http://localhost:8089/2010-04-01");
    }

    @Test
    void refusesBadDefaultsAndLimits() {
        assertRejected(c -> c.setDefaultFrom("15005550006"), "default-from");
        assertRejected(
                c -> {
                    c.setDefaultFrom(TwilioStub.FROM);
                    c.setDefaultMessagingServiceSid(TwilioStub.MESSAGING_SERVICE_SID);
                },
                "not both");
        assertRejected(c -> c.setDefaultMessagingServiceSid("MG1"), "default-messaging-service-sid");
        assertRejected(c -> c.setDefaultVerifyServiceSid("VA1"), "default-verify-service-sid");
        assertRejected(c -> c.setDefaultStatusCallback("not a url"), "default-status-callback");
        assertRejected(c -> c.setMaxRetries(11), "max-retries");
        assertRejected(c -> c.setRequestTimeout(Duration.ZERO), "request-timeout");
        assertRejected(c -> c.setRetryDelay(Duration.ofSeconds(-1)), "retry-delay");
    }

    @Test
    void toStringHasNoSecretAndOnlyAMaskedSender() {
        TwilioAccountConfig config = TwilioStub.main();
        assertThat(config.toString())
                .doesNotContain(TwilioStub.AUTH_TOKEN)
                .doesNotContain(TwilioStub.FROM)
                .contains(TwilioStub.ACCOUNT_SID);
    }

    @Test
    void theRegistryRefusesAnEmptyConfigurationAnUnknownDefaultAndAnAmbiguousChoice() {
        assertThatThrownBy(() -> new TwilioAccountRegistry(Map.of(), null))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("No Twilio account configured");
        assertThatThrownBy(() -> new TwilioAccountRegistry(Map.of("a", valid()), "b"))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("default Twilio account 'b'");
        TwilioAccountRegistry two = new TwilioAccountRegistry(Map.of("a", valid(), "b", valid()), null);
        assertThatThrownBy(() -> two.account(null)).hasMessageContaining("no default account");
        assertThatThrownBy(() -> two.account("c")).hasMessageContaining("Unknown Twilio account");
        assertThat(new TwilioAccountRegistry(Map.of("only", valid()), null)
                        .account(null)
                        .account())
                .isEqualTo("only");
    }

    @Test
    void worstCaseCallCountsEveryAttemptAndEveryWait() {
        TwilioAccountConfig config = valid();
        config.setRequestTimeout(Duration.ofSeconds(30));
        config.setMaxRetries(2);
        config.setMaxRetryWait(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofMinutes(10));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(130));
        // the default max-call-duration of 2 minutes caps it
        config.setMaxCallDuration(Duration.ofMinutes(2));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void maxCallDurationIsBoundedByTheRequestTimeoutAndOneHour() {
        assertRejected(c -> c.setMaxCallDuration(null), "max-call-duration must be at least request-timeout");
        assertRejected(
                c -> {
                    c.setRequestTimeout(Duration.ofSeconds(20));
                    c.setMaxCallDuration(Duration.ofSeconds(19));
                },
                "max-call-duration must be at least request-timeout");
        assertRejected(c -> c.setMaxCallDuration(Duration.ofHours(2)), "max-call-duration must not exceed PT1H");
        TwilioAccountConfig boundary = valid();
        boundary.setRequestTimeout(Duration.ofSeconds(20));
        boundary.setMaxCallDuration(Duration.ofSeconds(20));
        boundary.validate("main");
        boundary.setMaxCallDuration(Duration.ofHours(1));
        boundary.validate("main");
        assertThat(valid().getMaxCallDuration()).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void callbackUrlsAreHttpsOrLoopbackAndStripped() {
        assertRejected(c -> c.setDefaultStatusCallback("http://hooks.example.com/s"), "must use https");
        assertRejected(c -> c.setDefaultStatusCallback("http://user:pw@hooks.example.com/s"), "must use https");
        TwilioAccountConfig ok = valid();
        ok.setDefaultStatusCallback("  https://twilio:pw@hooks.example.com/s ");
        ok.validate("ok");
        assertThat(ok.getDefaultStatusCallback()).isEqualTo("https://twilio:pw@hooks.example.com/s");
        TwilioAccountConfig local = valid();
        local.setDefaultStatusCallback("http://[::1]:8080/s");
        local.setBaseUrl("http://[::1]:8089/2010-04-01");
        assertThatCode(() -> local.validate("local")).doesNotThrowAnyException();
    }

    @Test
    void aBaseUrlIsReturnedStrippedAndASyntaxErrorNeverQuotesTheUrl() {
        TwilioAccountConfig config = valid();
        config.setBaseUrl("  https://api.twilio.com/2010-04-01/ ");
        config.validate("a");
        assertThat(config.getBaseUrl()).isEqualTo("https://api.twilio.com/2010-04-01");
        assertRejected(c -> c.setBaseUrl("https://user:pa ss@api.twilio.com/x"), "syntax error at position");
        TwilioAccountConfig leaky = valid();
        leaky.setBaseUrl("https://user:pa ss@api.twilio.com/x");
        assertThatThrownBy(() -> leaky.validate("a")).satisfies(e -> {
            assertThat(e.getMessage()).doesNotContain("pa ss", "user:");
            assertThat(e.getCause()).isNull();
        });
    }

    @Test
    void durationsAreBounded() {
        assertRejected(c -> c.setRequestTimeout(Duration.ofDays(1)), "must not exceed");
        assertRejected(c -> c.setMaxRetryWait(Duration.ofDays(1)), "must not exceed");
    }
}
