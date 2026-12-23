/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StripeAccountConfigTest {

    private static StripeAccountConfig valid() {
        StripeAccountConfig config = new StripeAccountConfig();
        config.setApiKey("sk_test_abc123");
        return config;
    }

    private static void rejects(Consumer<StripeAccountConfig> change, String messagePart) {
        StripeAccountConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("shop"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("Stripe account 'shop'")
                .hasMessageContaining(messagePart);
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
        StripeAccountConfig boundary = valid();
        boundary.setRequestTimeout(Duration.ofSeconds(20));
        boundary.setMaxCallDuration(Duration.ofSeconds(20));
        boundary.validate("shop");
        boundary.setMaxCallDuration(Duration.ofHours(1));
        boundary.validate("shop");
        assertThat(valid().getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
    }

    /** S-3: a value in the wrong property (an API key in api-version, say) never reaches the startup log. */
    @Test
    void invalidTextValuesAreNotEchoed() {
        String secret = "sk_live_misplacedSecret123";
        for (Consumer<StripeAccountConfig> change : List.<Consumer<StripeAccountConfig>>of(
                c -> c.setApiVersion(secret),
                c -> c.setStripeAccount(secret),
                c -> c.setBaseUrl("http://example.com/" + secret),
                c -> c.setBaseUrl("ftp://example.com/" + secret))) {
            StripeAccountConfig config = valid();
            change.accept(config);
            assertThatThrownBy(() -> config.validate("shop"))
                    .isInstanceOf(StripeException.class)
                    .hasMessageNotContaining(secret)
                    .hasMessageNotContaining("misplaced");
            assertThat(config.toString()).doesNotContain(secret).contains("<invalid>");
        }
        rejects(c -> c.setApiVersion(secret), "api-version must look like 2025-06-30");
        rejects(c -> c.setStripeAccount(secret), "stripe-account must be a connected account id acct_...");
    }

    @Test
    void payoutsAreOffAndRoutingIsRefusedByDefault() {
        StripeAccountConfig config = valid();
        assertThat(config.isPayoutsEnabled()).isFalse();
        assertThat(config.getMaxPayoutAmount()).isNull();
        assertThat(config.getAllowedRoutingParameters()).isEmpty();
    }

    @Test
    void maxPayoutAmountMustBePositive() {
        rejects(c -> c.setMaxPayoutAmount(0L), "max-payout-amount must be greater than zero");
        rejects(c -> c.setMaxPayoutAmount(-1L), "max-payout-amount must be greater than zero");
        StripeAccountConfig one = valid();
        one.setMaxPayoutAmount(1L);
        assertThatCode(() -> one.validate("shop")).doesNotThrowAnyException();
    }

    @Test
    void allowedRoutingParametersTakesOnlyRoutingFields() {
        rejects(
                c -> c.setAllowedRoutingParameters(List.of("destination", "sk_live_misplacedSecret123")),
                "allowed-routing-parameters lists a name that is not one of [application_fee_amount");
        rejects(c -> c.setAllowedRoutingParameters(null), "allowed-routing-parameters must not be null");
        List<String> all = new ArrayList<>(StripeAccountConfig.ROUTING_PARAMETERS);
        StripeAccountConfig config = valid();
        config.setAllowedRoutingParameters(all);
        assertThatCode(() -> config.validate("shop")).doesNotThrowAnyException();
        all.clear();
        assertThat(config.getAllowedRoutingParameters())
                .as("a copy, not the caller's list")
                .hasSize(6);
    }

    @Test
    void theDefaultsAreValid() {
        StripeAccountConfig config = valid();
        assertThatCode(() -> config.validate("shop")).doesNotThrowAnyException();
        assertThat(config.getBaseUrl()).isEqualTo("https://api.stripe.com");
        assertThat(config.getMaxRetries()).isEqualTo(2);
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getMaxResponseBytes()).isEqualTo(1024 * 1024);
        // one request 30*3 + 5*2 = 100 s, two requests 200 s, capped by the default max-call-duration of 120 s
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void theWorstCaseCallIsTwoRequestsBelowTheCapAndTheCapAbove() {
        StripeAccountConfig config = valid();
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setMaxRetries(1);
        config.setMaxRetryWait(Duration.ofSeconds(5));
        // one request 10*2 + 5*1 = 25 s: two requests 50 s, below the cap
        config.setMaxCallDuration(Duration.ofSeconds(60));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(50));
        // the cap below two requests (and above one) wins
        config.setMaxCallDuration(Duration.ofSeconds(40));
        assertThat(config.worstCaseCall()).isEqualTo(Duration.ofSeconds(40));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sk_test_abc123", "sk_live_AbC123xyz", "rk_test_abc123", "rk_live_abc123"})
    void acceptsSecretAndRestrictedKeys(String key) {
        StripeAccountConfig config = valid();
        config.setApiKey(key);
        assertThatCode(() -> config.validate("shop")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"pk_test_abc123", "sk_abc123", "abc", "sk_test_ab", "sk_test_a b c", "Bearer sk_test_abc123"})
    void refusesAnythingButASecretOrRestrictedKeyWithoutEchoingIt(String key) {
        StripeAccountConfig config = valid();
        config.setApiKey(key);
        assertThatThrownBy(() -> config.validate("shop"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("api-key is not a secret or restricted key")
                .hasMessageNotContaining(key);
    }

    @Test
    void refusesAMissingKey() {
        rejects(c -> c.setApiKey(" "), "api-key is required");
        rejects(c -> c.setApiKey(null), "api-key is required");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost:12111",
                "http://127.0.0.1:1",
                "http://[::1]:80",
                "https://api.stripe.com",
                "https://proxy.example.com/stripe/"
            })
    void acceptsHttpsAndHttpOnLoopback(String url) {
        StripeAccountConfig config = valid();
        config.setBaseUrl(url);
        assertThatCode(() -> config.validate("shop")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://api.stripe.com",
                "http://10.0.0.5:8080",
                "http://localhost.evil.example",
                "ftp://localhost",
                "localhost:12111",
                "https://user:pw@api.stripe.com",
                "https://api.stripe.com?x=1",
                "https://api.stripe.com#f",
                " "
            })
    void refusesCleartextOverTheNetworkAndMalformedUrls(String url) {
        rejects(c -> c.setBaseUrl(url), "base-url");
    }

    @Test
    void theBaseUriLosesItsTrailingSlash() {
        StripeAccountConfig config = valid();
        config.setBaseUrl("https://proxy.example.com/stripe//");
        assertThat(config.baseUri("x: ")).hasToString("https://proxy.example.com/stripe");
    }

    @Test
    void validatesVersionConnectedAccountDurationsRetriesAndSize() {
        rejects(c -> c.setApiVersion("latest"), "api-version");
        rejects(c -> c.setStripeAccount("cus_123"), "stripe-account");
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout");
        rejects(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout");
        rejects(c -> c.setRetryDelay(null), "retry-delay");
        rejects(c -> c.setMaxRetryWait(Duration.ZERO), "max-retry-wait");
        rejects(c -> c.setMaxRetries(-1), "max-retries");
        rejects(c -> c.setMaxRetries(11), "max-retries");
        rejects(c -> c.setMaxResponseBytes(0), "max-response-bytes");
        rejects(c -> c.setMaxResponseBytes(StripeAccountConfig.MAX_RESPONSE_BYTES_LIMIT + 1), "max-response-bytes");
        StripeAccountConfig ok = valid();
        ok.setApiVersion("2025-06-30.basil");
        ok.setStripeAccount("acct_1Abc23");
        ok.setMaxRetries(0);
        assertThatCode(() -> ok.validate("shop")).doesNotThrowAnyException();
    }

    @Test
    void toStringNeverShowsTheKey() {
        assertThat(valid().toString()).doesNotContain("abc123").contains("apiKey=***");
    }

    @Test
    void theRegistryRefusesToStartWithoutAccountsWithABadDefaultOrABadLimit() {
        assertThatThrownBy(() -> new StripeAccountRegistry(Map.of(), null))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("No Stripe account configured");
        assertThatThrownBy(() -> new StripeAccountRegistry(Map.of("shop", valid()), "other"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("default Stripe account 'other' is not configured");
        assertThatThrownBy(() -> new StripeAccountRegistry(Map.of("shop", valid()), null, 4001))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was 4001");
        assertThatThrownBy(() -> new StripeAccountRegistry(Map.of("shop", valid()), null, 0))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was 0");
        assertThat(new StripeAccountRegistry(Map.of("shop", valid()), null, 4000).stringVariableLimit())
                .isEqualTo(4000);
    }

    @Test
    void theRegistryResolvesTheAccountByNameDefaultOrTheOnlyOne() {
        StripeAccountRegistry one = new StripeAccountRegistry(Map.of("shop", valid()), null);
        assertThat(one.account(null).account()).isEqualTo("shop");
        assertThat(one.account(" ").account()).isEqualTo("shop");
        assertThatThrownBy(() -> one.account("nope"))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("Unknown Stripe account")
                .hasMessageContaining("[shop]");

        java.util.LinkedHashMap<String, StripeAccountConfig> two = new java.util.LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());
        assertThatThrownBy(() -> new StripeAccountRegistry(two, null).account(null))
                .isInstanceOf(StripeException.class)
                .hasMessageContaining("no default account configured");
        assertThat(new StripeAccountRegistry(two, "b").account(null).account()).isEqualTo("b");
    }

    /** Every instance field is set to a non-default value and must arrive in the copy. */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        StripeAccountConfig original = new StripeAccountConfig();
        StripeAccountConfig defaults = new StripeAccountConfig();
        int fields = 0;
        for (Field field : StripeAccountConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field.getType());
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        StripeAccountConfig copy = original.copy();

        assertThat(fields).isEqualTo(14);
        assertThat(copy).isNotSameAs(original);
        for (Field field : StripeAccountConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
    }

    private static Object nonDefault(Class<?> type) {
        if (type == String.class) {
            return "changed-value";
        }
        if (type == Duration.class) {
            return Duration.ofSeconds(77);
        }
        if (type == int.class) {
            return 7;
        }
        if (type == long.class) {
            return 12345L;
        }
        if (type == boolean.class) {
            return true;
        }
        if (type == Long.class) {
            return 4242L;
        }
        if (type == List.class) {
            return List.of("destination");
        }
        throw new IllegalStateException("no non-default value for " + type + ": extend nonDefault and copy()");
    }
}
