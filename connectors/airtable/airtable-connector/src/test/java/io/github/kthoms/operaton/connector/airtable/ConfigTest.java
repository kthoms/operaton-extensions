/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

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

    private static AirtableAccountConfig valid() {
        AirtableAccountConfig config = new AirtableAccountConfig();
        config.setAccessToken("patFAKE0001.secret-token");
        config.setBaseId("appA1b2C3d4E5f6G7");
        return config;
    }

    private static void refuses(Consumer<AirtableAccountConfig> change, String message) {
        AirtableAccountConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("crm"))
                .isInstanceOf(AirtableException.class)
                .hasMessage(message);
    }

    @Test
    void theDefaultsAreValidAndDocumented() {
        AirtableAccountConfig config = valid();
        config.validate("crm");

        assertThat(config.getBaseUrl()).isEqualTo("https://api.airtable.com");
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(config.getMaxRetries()).isEqualTo(2);
        assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(500));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getRateLimitPenalty()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        assertThat(config.getJobLockTime()).isEqualTo(Duration.ofMinutes(5));
        assertThat(config.isRetryUnsafeOperations()).isFalse();
        assertThat(config.getMaxListRecords()).isEqualTo(1000);
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
        assertThat(config.getMaxResultBytes()).isEqualTo(8L * 1024 * 1024);
        assertThat(config.worstCaseRequestDuration()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void theTokenIsRequiredAndNeverPrinted() {
        refuses(
                c -> c.setAccessToken("  "),
                "Airtable account 'crm': access-token (the personal access token) is required");
        assertThat(valid().toString())
                .doesNotContain("secret-token")
                .contains("access token hidden")
                .contains("appA1b2C3d4E5f6G7");
    }

    @Test
    void theBaseIdIsRequiredAndMustBeABaseId() {
        refuses(
                c -> c.setBaseId(" "),
                "Airtable account 'crm': base-id (the id of the base, appXXXXXXXXXXXXXX) is required");
        String message = "Airtable account 'crm': base-id must be an Airtable base id: 'app' followed by 14 letters"
                + " or digits";
        refuses(c -> c.setBaseId("appA1b2C3d4E5f6G"), message);
        refuses(c -> c.setBaseId("appA1b2C3d4E5f6G7XY"), message);
        refuses(c -> c.setBaseId("tblA1b2C3d4E5f6G7h"), message);
        refuses(c -> c.setBaseId("app../../v0/meta"), message);
    }

    @Test
    void theBaseUrlMustBeHttpsExceptForLoopbackAndHasNoQueryOrUserInfo() {
        String message = "Airtable account 'crm': base-url is not a valid absolute https URL without query or user info"
                + " (http is accepted only for localhost, 127.0.0.1 and [::1])";
        refuses(c -> c.setBaseUrl("http://api.airtable.com"), message);
        refuses(c -> c.setBaseUrl("https://api.airtable.com?x=1"), message);
        refuses(c -> c.setBaseUrl("https://user:pw@api.airtable.com"), message);
        refuses(c -> c.setBaseUrl("api.airtable.com"), message);
        refuses(c -> c.setBaseUrl(" "), "Airtable account 'crm': base-url is required");
        AirtableAccountConfig eu = valid();
        eu.setBaseUrl("https://airtable-proxy.example.com/");
        eu.validate("eu");
        assertThat(eu.getBaseUrl()).isEqualTo("https://airtable-proxy.example.com");
        AirtableAccountConfig local = valid();
        local.setBaseUrl("http://127.0.0.1:8089");
        local.validate("local");
    }

    @Test
    void rangesAreEnforced() {
        refuses(c -> c.setMaxRetries(11), "Airtable account 'crm': max-retries must be between 0 and 10, was 11");
        refuses(c -> c.setMaxRetries(-1), "Airtable account 'crm': max-retries must be between 0 and 10, was -1");
        refuses(
                c -> c.setRequestTimeout(Duration.ZERO),
                "Airtable account 'crm': request-timeout must be a positive duration, was PT0S");
        refuses(
                c -> c.setRetryDelay(null),
                "Airtable account 'crm': retry-delay must be a positive duration, was null");
        refuses(
                c -> c.setStringVariableLimit(4001),
                "Airtable account 'crm': string-variable-limit must be between 1 and 4000 (2000 on Oracle, 4000 on the other databases), was 4001");
        refuses(
                c -> c.setStringVariableLimit(0),
                "Airtable account 'crm': string-variable-limit must be between 1 and 4000 (2000 on Oracle, 4000 on the other databases), was 0");
        refuses(
                c -> c.setMaxListRecords(100_001),
                "Airtable account 'crm': max-list-records must be between 1 and 100000, was 100001");
        refuses(
                c -> c.setMaxListRecords(0),
                "Airtable account 'crm': max-list-records must be between 1 and 100000, was 0");
        refuses(
                c -> c.setRateLimitPenalty(Duration.ofSeconds(-1)),
                "Airtable account 'crm': rate-limit-penalty must be a positive duration, was PT-1S");
        refuses(
                c -> c.setMaxResultBytes(65_535),
                "Airtable account 'crm': max-result-bytes must be between 65536 and 268435456, was 65535");
        refuses(
                c -> c.setMaxResultBytes(268_435_457),
                "Airtable account 'crm': max-result-bytes must be between 65536 and 268435456, was 268435457");
        AirtableAccountConfig edge = valid();
        edge.setStringVariableLimit(4000);
        edge.setMaxListRecords(100_000);
        edge.setMaxResultBytes(268_435_456);
        edge.validate("crm");
        edge.setStringVariableLimit(1);
        edge.setMaxListRecords(1);
        edge.setMaxResultBytes(65_536);
        edge.validate("crm");
    }

    @Test
    void theTimeBudgetMustFitTheJobLock() {
        refuses(
                c -> c.setMaxCallDuration(Duration.ofMinutes(6)),
                "Airtable account 'crm': max-call-duration PT6M is longer than the job lock time PT5M (job-lock-time,"
                        + " default PT5M): a job still running when its lock expires is executed a second time;"
                        + " lower max-call-duration, or raise job-lock-time if the engine's job executor uses a"
                        + " longer lock time");
        AirtableAccountConfig longer = valid();
        longer.setJobLockTime(Duration.ofMinutes(10));
        longer.setMaxCallDuration(Duration.ofMinutes(8));
        longer.validate("crm");
        refuses(
                c -> c.setJobLockTime(Duration.ofDays(8)),
                "Airtable account 'crm': job-lock-time must be at most PT168H, was PT192H");
    }

    @Test
    void theWorstCaseOfOneRequestMustBeBelowMaxCallDuration() {
        refuses(
                c -> c.setRequestTimeout(Duration.ofSeconds(100)),
                "Airtable account 'crm': one request can take up to PT6M, not below max-call-duration PT4M:"
                        + " (1 + max-retries 2) x request-timeout PT1M40S + 2 x max-retry-wait PT30S; lower"
                        + " request-timeout, max-retries or max-retry-wait, or raise max-call-duration while keeping"
                        + " it below the job lock time (Operaton default 300000 ms)");
        refuses(
                c -> c.setRequestTimeout(Duration.ofSeconds(Long.MAX_VALUE / 2)),
                "Airtable account 'crm': request-timeout, max-retries and max-retry-wait are too large to fit into"
                        + " max-call-duration PT4M");
    }

    @Test
    void theRegistryValidatesEveryAccountAndTheDefault() {
        assertThatThrownBy(() -> new AirtableRegistry(Map.of(), null))
                .hasMessage("No Airtable account configured: define at least one under"
                        + " operaton.extensions.connector.airtable.accounts");
        assertThatThrownBy(() -> new AirtableRegistry(Map.of("a", new AirtableAccountConfig()), null))
                .hasMessage("Airtable account 'a': access-token (the personal access token) is required");
        assertThatThrownBy(() -> new AirtableRegistry(Map.of("a", valid()), "b"))
                .hasMessage("The default Airtable account 'b' is not configured; configured: [a]");

        Map<String, AirtableAccountConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());
        AirtableRegistry registry = new AirtableRegistry(two, "b");
        assertThat(registry.names()).containsExactly("a", "b");
        assertThat(registry.account(null).name()).isEqualTo("b");
        assertThat(registry.account("a").name()).isEqualTo("a");
        assertThatThrownBy(() -> registry.account("c"))
                .hasMessage("Unknown Airtable account (parameter 'account'); configured: [a, b]");
        assertThatThrownBy(() -> new AirtableRegistry(two, null).account(" "))
                .hasMessage(
                        "No 'account' given and no default Airtable account configured; configured accounts: [a, b]");
        assertThat(new AirtableRegistry(Map.of("only", valid()), null)
                        .account(null)
                        .name())
                .isEqualTo("only");
        registry.close();
        assertThatThrownBy(() -> registry.account("a")).hasMessage("The Airtable account registry is closed");
    }

    @Test
    void anAccountNameMustNotBeBlankAndTheAccountParameterMustBeText() {
        Map<String, AirtableAccountConfig> blank = new LinkedHashMap<>();
        blank.put(" ", valid());
        assertThatThrownBy(() -> new AirtableRegistry(blank, null))
                .hasMessage("An Airtable account needs a non-blank name");
        AirtableRegistry registry = new AirtableRegistry(Map.of("a", valid()), null);
        assertThatThrownBy(() -> registry.execute(Map.of("operation", "get", "account", java.util.List.of("a")), true))
                .hasMessage("airtable: parameter 'account' must be text, was List12");
    }

    @Test
    void aTokenWithASpaceAControlOrANonAsciiCharacterIsRefusedWithoutEchoingIt() {
        String message = "Airtable account 'crm': access-token must consist of visible ASCII characters only"
                + " (no spaces, control or non-ASCII characters)";
        for (String token : java.util.List.of("pat na1-secret", "pat\u0007na1-secret", "pat-\u00e9-na1-secret")) {
            AirtableAccountConfig config = valid();
            config.setAccessToken(token);
            assertThatThrownBy(() -> config.validate("crm"))
                    .as("validate")
                    .isInstanceOf(AirtableException.class)
                    .hasMessage(message)
                    .satisfies(e ->
                            assertThat(e.getMessage()).doesNotContain(token).doesNotContain("secret"));
            assertThatThrownBy(() -> new AirtableRegistry(Map.of("crm", config), null))
                    .as("registry")
                    .isInstanceOf(AirtableException.class)
                    .hasMessage(message);
        }
    }

    /**
     * Class guard for the registry's snapshot: every instance field, also one added later, must be
     * copied, or the registry would run with that field's default instead of the configured value.
     */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        AirtableAccountConfig original = new AirtableAccountConfig();
        AirtableAccountConfig defaults = new AirtableAccountConfig();
        int fields = 0;
        for (Field field : AirtableAccountConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field.getType());
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        AirtableAccountConfig copy = original.copy();

        assertThat(fields).isEqualTo(15);
        for (Field field : AirtableAccountConfig.class.getDeclaredFields()) {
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
            return Duration.ofMillis(4321);
        }
        if (type == int.class) {
            return 7;
        }
        if (type == boolean.class) {
            return true;
        }
        if (type == long.class) {
            return 123_456L;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }
}
