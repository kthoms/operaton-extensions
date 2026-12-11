/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Startup validation of the account configuration and the registry. */
class ConfigTest {

    private static HubSpotAccountConfig valid() {
        HubSpotAccountConfig config = new HubSpotAccountConfig();
        config.setAccessToken("pat-na1-secret-token");
        return config;
    }

    private static void refuses(Consumer<HubSpotAccountConfig> change, String message) {
        HubSpotAccountConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("crm"))
                .isInstanceOf(HubSpotException.class)
                .hasMessage(message);
    }

    @Test
    void theDefaultsAreValidAndDocumented() {
        HubSpotAccountConfig config = valid();
        config.validate("crm");

        assertThat(config.getBaseUrl()).isEqualTo("https://api.hubapi.com");
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(config.getMaxRetries()).isEqualTo(2);
        assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(500));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        assertThat(config.getJobLockTime()).isEqualTo(Duration.ofMinutes(5));
        assertThat(config.isRetryUnsafeOperations()).isFalse();
        assertThat(config.getMaxSearchRecords()).isEqualTo(10_000);
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
        assertThat(config.worstCaseRequestDuration()).isEqualTo(Duration.ofSeconds(70));
    }

    @Test
    void theTokenIsRequiredAndNeverPrinted() {
        refuses(
                c -> c.setAccessToken("  "),
                "HubSpot account 'crm': access-token (the private app's access token) is required");
        assertThat(valid().toString()).doesNotContain("secret-token").contains("access token hidden");
    }

    @Test
    void theBaseUrlMustBeHttpsExceptForLoopbackAndHasNoQueryOrUserInfo() {
        String message = "HubSpot account 'crm': base-url is not a valid absolute https URL without query or user info"
                + " (http is accepted only for localhost, 127.0.0.1 and [::1])";
        refuses(c -> c.setBaseUrl("http://api.hubapi.com"), message);
        refuses(c -> c.setBaseUrl("https://api.hubapi.com?x=1"), message);
        refuses(c -> c.setBaseUrl("https://user:pw@api.hubapi.com"), message);
        refuses(c -> c.setBaseUrl("api.hubapi.com"), message);
        refuses(c -> c.setBaseUrl(" "), "HubSpot account 'crm': base-url is required");
        HubSpotAccountConfig eu = valid();
        eu.setBaseUrl("https://api-eu1.hubapi.com/");
        eu.validate("eu");
        assertThat(eu.getBaseUrl()).isEqualTo("https://api-eu1.hubapi.com");
        HubSpotAccountConfig local = valid();
        local.setBaseUrl("http://127.0.0.1:8089");
        local.validate("local");
    }

    @Test
    void rangesAreEnforced() {
        refuses(c -> c.setMaxRetries(11), "HubSpot account 'crm': max-retries must be between 0 and 10, was 11");
        refuses(c -> c.setMaxRetries(-1), "HubSpot account 'crm': max-retries must be between 0 and 10, was -1");
        refuses(
                c -> c.setRequestTimeout(Duration.ZERO),
                "HubSpot account 'crm': request-timeout must be a positive duration, was PT0S");
        refuses(c -> c.setRetryDelay(null), "HubSpot account 'crm': retry-delay must be a positive duration, was null");
        refuses(
                c -> c.setStringVariableLimit(4001),
                "HubSpot account 'crm': string-variable-limit must be between 1 and 4000 (2000 on Oracle, 4000 on the other databases), was 4001");
        refuses(
                c -> c.setStringVariableLimit(0),
                "HubSpot account 'crm': string-variable-limit must be between 1 and 4000 (2000 on Oracle, 4000 on the other databases), was 0");
        refuses(
                c -> c.setMaxSearchRecords(10_001),
                "HubSpot account 'crm': max-search-records must be between 1 and 10000 (HubSpot returns at most that many results of one search), was 10001");
        refuses(
                c -> c.setMaxSearchRecords(0),
                "HubSpot account 'crm': max-search-records must be between 1 and 10000 (HubSpot returns at most that many results of one search), was 0");
        HubSpotAccountConfig edge = valid();
        edge.setStringVariableLimit(4000);
        edge.setMaxSearchRecords(1);
        edge.validate("crm");
    }

    @Test
    void theTimeBudgetMustFitTheJobLock() {
        refuses(
                c -> c.setMaxCallDuration(Duration.ofMinutes(6)),
                "HubSpot account 'crm': max-call-duration PT6M is longer than the job lock time PT5M (job-lock-time,"
                        + " default PT5M): a job still running when its lock expires is executed a second time;"
                        + " lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                        + " longer lock time");
        HubSpotAccountConfig longer = valid();
        longer.setJobLockTime(Duration.ofMinutes(10));
        longer.setMaxCallDuration(Duration.ofMinutes(8));
        longer.validate("crm");
        refuses(
                c -> c.setJobLockTime(Duration.ofDays(8)),
                "HubSpot account 'crm': job-lock-time must be at most PT168H, was PT192H");
    }

    @Test
    void theWorstCaseOfOneRequestMustBeBelowMaxCallDuration() {
        refuses(
                c -> c.setRequestTimeout(Duration.ofSeconds(100)),
                "HubSpot account 'crm': one request can take up to PT5M10S, not below max-call-duration PT4M:"
                        + " (1 + max-retries 2) x request-timeout PT1M40S + 2 x max-retry-wait PT5S; lower"
                        + " request-timeout, max-retries or max-retry-wait, or raise max-call-duration while keeping"
                        + " it below the job lock time (Operaton default 300000 ms)");
        refuses(
                c -> c.setRequestTimeout(Duration.ofSeconds(Long.MAX_VALUE / 2)),
                "HubSpot account 'crm': request-timeout, max-retries and max-retry-wait are too large to fit into"
                        + " max-call-duration PT4M");
    }

    @Test
    void theRegistryValidatesEveryAccountAndTheDefault() {
        assertThatThrownBy(() -> new HubSpotRegistry(Map.of(), null))
                .hasMessage("No HubSpot account configured: define at least one under"
                        + " operaton.extensions.connector.hubspot.accounts");
        assertThatThrownBy(() -> new HubSpotRegistry(Map.of("a", new HubSpotAccountConfig()), null))
                .hasMessage("HubSpot account 'a': access-token (the private app's access token) is required");
        assertThatThrownBy(() -> new HubSpotRegistry(Map.of("a", valid()), "b"))
                .hasMessage("The default HubSpot account 'b' is not configured; configured: [a]");

        Map<String, HubSpotAccountConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());
        HubSpotRegistry registry = new HubSpotRegistry(two, "b");
        assertThat(registry.names()).containsExactly("a", "b");
        assertThat(registry.account(null).name()).isEqualTo("b");
        assertThat(registry.account("a").name()).isEqualTo("a");
        assertThatThrownBy(() -> registry.account("c"))
                .hasMessage("Unknown HubSpot account (parameter 'account'); configured: [a, b]");
        assertThatThrownBy(() -> new HubSpotRegistry(two, null).account(" "))
                .hasMessage(
                        "No 'account' given and no default HubSpot account configured; configured accounts: [a, b]");
        assertThat(new HubSpotRegistry(Map.of("only", valid()), null)
                        .account(null)
                        .name())
                .isEqualTo("only");
        registry.close();
        assertThatThrownBy(() -> registry.account("a")).hasMessage("The HubSpot account registry is closed");
    }

    @Test
    void anAccountNameMustNotBeBlankAndTheAccountParameterMustBeText() {
        Map<String, HubSpotAccountConfig> blank = new LinkedHashMap<>();
        blank.put(" ", valid());
        assertThatThrownBy(() -> new HubSpotRegistry(blank, null))
                .hasMessage("A HubSpot account needs a non-blank name");
        HubSpotRegistry registry = new HubSpotRegistry(Map.of("a", valid()), null);
        assertThatThrownBy(() -> registry.execute(Map.of("operation", "get", "account", java.util.List.of("a")), true))
                .hasMessage("hubspot: parameter 'account' must be text, was List12");
    }

    @Test
    void aTokenWithASpaceAControlOrANonAsciiCharacterIsRefusedWithoutEchoingIt() {
        String message = "HubSpot account 'crm': access-token must consist of visible ASCII characters only"
                + " (no spaces, control or non-ASCII characters)";
        for (String token : java.util.List.of("pat na1-secret", "pat\u0007na1-secret", "pat-\u00e9-na1-secret")) {
            HubSpotAccountConfig config = valid();
            config.setAccessToken(token);
            assertThatThrownBy(() -> config.validate("crm"))
                    .as("validate")
                    .isInstanceOf(HubSpotException.class)
                    .hasMessage(message)
                    .satisfies(e ->
                            assertThat(e.getMessage()).doesNotContain(token).doesNotContain("secret"));
            assertThatThrownBy(() -> new HubSpotRegistry(Map.of("crm", config), null))
                    .as("registry")
                    .isInstanceOf(HubSpotException.class)
                    .hasMessage(message);
        }
    }

    /**
     * Class guard for the registry's snapshot: every instance field, also one added later, must be
     * copied, or the registry would run with that field's default instead of the configured value.
     */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        HubSpotAccountConfig original = new HubSpotAccountConfig();
        HubSpotAccountConfig defaults = new HubSpotAccountConfig();
        int fields = 0;
        for (Field field : HubSpotAccountConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field.getType());
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        HubSpotAccountConfig copy = original.copy();

        assertThat(fields).isEqualTo(12);
        for (Field field : HubSpotAccountConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
    }

    private static Object nonDefault(Class<?> type) {
        if (type == String.class) {
            return "https://example.test/changed";
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == int.class) {
            return 7;
        }
        if (type == boolean.class) {
            return true;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }
}
