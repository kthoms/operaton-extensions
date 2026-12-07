/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Startup validation of the org configuration and the registry: invalid configuration stops the engine. */
class ConfigTest {

    private static void assertInvalid(SalesforceOrgConfig config, String expected) {
        assertThatThrownBy(() -> new SalesforceRegistry(Map.of("crm", config), null))
                .isInstanceOf(SalesforceException.class)
                .hasMessageContaining("Salesforce org 'crm'")
                .hasMessageContaining(expected);
    }

    private static SalesforceOrgConfig cc(Consumer<SalesforceOrgConfig> change) {
        SalesforceOrgConfig config = Fixture.clientCredentials("https://acme.my.salesforce.com");
        change.accept(config);
        return config;
    }

    private static SalesforceOrgConfig jwt(Consumer<SalesforceOrgConfig> change) {
        SalesforceOrgConfig config = Fixture.jwtBearer("https://login.salesforce.com");
        change.accept(config);
        return config;
    }

    @Test
    void validConfigurationsOfBothFlowsStart() {
        Map<String, SalesforceOrgConfig> orgs = new LinkedHashMap<>();
        orgs.put("sales", cc(c -> {}));
        orgs.put("service", jwt(c -> {}));
        SalesforceRegistry registry = new SalesforceRegistry(orgs, "service");

        assertThat(registry.names()).containsExactly("sales", "service");
        assertThat(registry.org(null).name()).isEqualTo("service");
        assertThat(registry.org("sales").name()).isEqualTo("sales");
    }

    @Test
    void refusesIncompleteOrContradictoryCredentials() {
        assertInvalid(cc(c -> c.setAuthFlow(null)), "auth-flow is required");
        assertInvalid(cc(c -> c.setAuthFlow("password")), "auth-flow must be");
        assertInvalid(cc(c -> c.setClientId(" ")), "client-id");
        assertInvalid(cc(c -> c.setClientSecret(null)), "needs 'client-secret'");
        assertInvalid(cc(c -> c.setUsername("x@example.com")), "belong to the jwt-bearer flow");
        assertInvalid(cc(c -> c.setLoginUrl("https://login.salesforce.com")), "My Domain URL");
        assertInvalid(jwt(c -> c.setUsername(null)), "needs 'username'");
        assertInvalid(jwt(c -> c.setPrivateKey(null)), "exactly one of private-key-path and private-key");
        assertInvalid(jwt(c -> c.setPrivateKeyPath("/etc/key.pem")), "exactly one of private-key-path and private-key");
        assertInvalid(jwt(c -> c.setClientSecret("s")), "client-secret belongs");
    }

    @Test
    void refusesInsecureOrMalformedUrls() {
        assertInvalid(
                cc(c -> c.setLoginUrl("http://acme.my.salesforce.com")), "login-url is not a valid absolute https URL");
        assertInvalid(cc(c -> c.setLoginUrl("acme.my.salesforce.com")), "login-url");
        assertInvalid(cc(c -> c.setLoginUrl(null)), "login-url is required");
        assertInvalid(cc(c -> c.setInstanceUrl("http://evil.example")), "instance-url");
        assertInvalid(jwt(c -> c.setAudience("ftp://login.salesforce.com")), "audience");
        SalesforceOrgConfig loopback = cc(c -> c.setLoginUrl("http://localhost:8089/"));
        assertThat(new SalesforceRegistry(Map.of("crm", loopback), null).org("crm"))
                .isNotNull();
        assertThat(loopback.getLoginUrl()).isEqualTo("http://localhost:8089");
    }

    @Test
    void refusesOutOfRangeSettings() {
        assertInvalid(cc(c -> c.setApiVersion("45.0")), "at least 46.0");
        assertInvalid(cc(c -> c.setApiVersion("62")), "must look like 62.0");
        assertInvalid(cc(c -> c.setTokenMaxAge(Duration.ZERO)), "token-max-age");
        assertInvalid(cc(c -> c.setRequestTimeout(null)), "request-timeout");
        assertInvalid(cc(c -> c.setMaxRetries(11)), "max-retries");
        assertInvalid(cc(c -> c.setMaxQueryRecords(0)), "max-query-records");
        SalesforceOrgConfig prefixed = cc(c -> c.setApiVersion("v64.0"));
        assertThat(prefixed.getApiVersion()).isEqualTo("64.0");
    }

    @Test
    void theRegistryNeedsOrgsAndAResolvableDefault() {
        assertThatThrownBy(() -> new SalesforceRegistry(Map.of(), null))
                .hasMessageContaining("No Salesforce org configured");
        assertThatThrownBy(() -> new SalesforceRegistry(Map.of("crm", cc(c -> {})), "other"))
                .hasMessageContaining("default Salesforce org 'other' is not configured");
        Map<String, SalesforceOrgConfig> two = new LinkedHashMap<>();
        two.put("a", cc(c -> {}));
        two.put("b", cc(c -> {}));
        SalesforceRegistry registry = new SalesforceRegistry(two, null);
        assertThatThrownBy(() -> registry.org(null)).hasMessageContaining("No 'org' given");
        assertThatThrownBy(() -> registry.org("nope"))
                .hasMessageContaining("Unknown Salesforce org")
                .hasMessageNotContaining("nope");
        registry.close();
        assertThatThrownBy(() -> registry.org("a")).hasMessageContaining("closed");
    }

    @Test
    void toStringHidesTheCredentials() {
        assertThat(cc(c -> {}).toString()).doesNotContain(Fixture.CLIENT_SECRET).doesNotContain(Fixture.CLIENT_ID);
        assertThat(jwt(c -> {}).toString()).doesNotContain("PRIVATE KEY");
    }
    // --- max-call-duration -----------------------------------------------------------------------

    @Test
    void theDefaultsFitIntoTheDefaultMaxCallDurationBelowTheJobLockTime() {
        SalesforceOrgConfig defaults = new SalesforceOrgConfig();

        // 2 x ((1 + 2) x 20 s + 2 x 5 s) + ((2 + 2) x 20 s + 2 x 5 s) = 140 s + 90 s
        assertThat(defaults.worstCaseRequestDuration()).isEqualTo(Duration.ofSeconds(230));
        assertThat(defaults.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        // Operaton's JobExecutor.lockTimeInMillis default: 5 * 60 * 1000
        assertThat(defaults.getMaxCallDuration()).isLessThan(Duration.ofMillis(300_000));
        SalesforceOrgConfig config = new SalesforceOrgConfig();
        config.setAuthFlow("client-credentials");
        config.setLoginUrl("https://acme.my.salesforce.com");
        config.setClientId("key");
        config.setClientSecret("secret");
        assertThat(new SalesforceRegistry(Map.of("crm", config), null).names()).containsExactly("crm");
    }

    @Test
    void aWorstCaseAtOrAboveMaxCallDurationStopsTheStartWithTheNumbers() {
        // the former defaults: 60 s timeout, 3 retries, 30 s waits = 2 x 330 s + 390 s = 1050 s
        SalesforceOrgConfig former = cc(c -> {
            c.setRequestTimeout(Duration.ofSeconds(60));
            c.setMaxRetries(3);
            c.setMaxRetryWait(Duration.ofSeconds(30));
        });
        assertInvalid(former, "one request can take up to PT17M30S, not below max-call-duration PT4M");
        assertInvalid(former, "request-timeout PT1M");
        assertInvalid(former, "job lock time");

        // exactly at the budget is refused too: the call must end before the lock expires
        assertInvalid(
                cc(c -> {
                    c.setRequestTimeout(Duration.ofSeconds(10));
                    c.setMaxRetries(0);
                    c.setMaxCallDuration(Duration.ofSeconds(40));
                }),
                "one request can take up to PT40S");
        SalesforceOrgConfig justBelow = cc(c -> {
            c.setRequestTimeout(Duration.ofSeconds(10));
            c.setMaxRetries(0);
            c.setMaxCallDuration(Duration.ofSeconds(41));
        });
        assertThat(new SalesforceRegistry(Map.of("crm", justBelow), null).names())
                .containsExactly("crm");
    }

    @Test
    void aBudgetTooLargeToAddUpAndAShortTokenLifetimeAreRefused() {
        assertInvalid(cc(c -> c.setMaxRetryWait(Duration.ofSeconds(Long.MAX_VALUE))), "too large to fit");
        assertInvalid(cc(c -> c.setMaxCallDuration(Duration.ZERO)), "max-call-duration must be a positive duration");
        assertInvalid(
                cc(c -> {
                    c.setTokenMaxAge(Duration.ofMinutes(4));
                    c.setMaxCallDuration(Duration.ofMinutes(4));
                }),
                "token-max-age PT4M must be longer than max-call-duration PT4M");
    }

    @Test
    void stringVariableLimitIsBetween1And4000() {
        assertThat(new SalesforceRegistry(Map.of("crm", cc(c -> c.setStringVariableLimit(1))), null).names())
                .containsExactly("crm");
        assertThat(new SalesforceRegistry(Map.of("crm", cc(c -> c.setStringVariableLimit(4000))), null).names())
                .containsExactly("crm");
        assertInvalid(cc(c -> c.setStringVariableLimit(0)), "string-variable-limit must be between 1 and 4000");
        assertInvalid(cc(c -> c.setStringVariableLimit(4001)), "string-variable-limit must be between 1 and 4000");
        assertInvalid(cc(c -> c.setStringVariableLimit(-5)), "was -5");
    }

    @Test
    void maxCallDurationMayNotExceedTheJobLockTime() {
        assertThat(new SalesforceOrgConfig().getJobLockTime()).isEqualTo(Duration.ofMinutes(5));
        // above the default job lock time of 300 s
        assertInvalid(
                cc(c -> c.setMaxCallDuration(Duration.ofSeconds(301))),
                "max-call-duration PT5M1S is longer than the job lock time PT5M");
        assertInvalid(cc(c -> c.setMaxCallDuration(Duration.ofSeconds(301))), "job-lock-time");
        // exactly the job lock time is accepted (the documented bound is "at most")
        SalesforceOrgConfig atLimit = cc(c -> {
            c.setMaxCallDuration(Duration.ofSeconds(300));
            c.setTokenMaxAge(Duration.ofHours(1));
        });
        assertThat(new SalesforceRegistry(Map.of("crm", atLimit), null).names()).containsExactly("crm");
        // a longer job lock time of the engine raises the bound
        SalesforceOrgConfig longer = cc(c -> {
            c.setJobLockTime(Duration.ofMinutes(10));
            c.setMaxCallDuration(Duration.ofMinutes(9));
            c.setTokenMaxAge(Duration.ofHours(1));
        });
        assertThat(new SalesforceRegistry(Map.of("crm", longer), null).names()).containsExactly("crm");
    }

    @Test
    void absurdDurationsAreRefusedBeforeInstantPlusCanOverflow() {
        assertInvalid(cc(c -> c.setMaxCallDuration(Duration.ofSeconds(Long.MAX_VALUE))), "job lock time");
        // beyond what Instant.plus can add to the current time (about 31.7 million years)
        assertInvalid(cc(c -> c.setMaxCallDuration(Duration.ofDays(365L * 1_000_000_000L))), "job lock time");
        assertInvalid(
                cc(c -> {
                    c.setJobLockTime(Duration.ofSeconds(Long.MAX_VALUE));
                    c.setMaxCallDuration(Duration.ofSeconds(Long.MAX_VALUE));
                }),
                "job-lock-time must be at most PT168H");
        assertInvalid(cc(c -> c.setJobLockTime(Duration.ofDays(8))), "job-lock-time must be at most PT168H");
        assertInvalid(cc(c -> c.setJobLockTime(Duration.ZERO)), "job-lock-time must be a positive duration");
        assertInvalid(cc(c -> c.setJobLockTime(null)), "job-lock-time must be a positive duration");
    }

    // --- JWT audience ----------------------------------------------------------------------------

    @Test
    void theAudienceDefaultsToTheAuthorizationServerNotTheMyDomainUrl() {
        assertThat(jwt(c -> c.setLoginUrl("https://acme.my.salesforce.com")).effectiveAudience())
                .isEqualTo("https://login.salesforce.com");
        assertThat(jwt(c -> c.setLoginUrl("https://login.salesforce.com")).effectiveAudience())
                .isEqualTo("https://login.salesforce.com");
        assertThat(jwt(c -> c.setLoginUrl("https://test.salesforce.com")).effectiveAudience())
                .isEqualTo("https://test.salesforce.com");
        assertThat(jwt(c -> c.setLoginUrl("https://acme--uat.sandbox.my.salesforce.com/"))
                        .effectiveAudience())
                .isEqualTo("https://test.salesforce.com");
        assertThat(jwt(c -> c.setLoginUrl("https://ACME--UAT.SANDBOX.MY.SALESFORCE.COM"))
                        .effectiveAudience())
                .isEqualTo("https://test.salesforce.com");
        assertThat(jwt(c -> {
                            c.setLoginUrl("https://acme--uat.sandbox.my.salesforce.com");
                            c.setAudience("https://acme.my.site.com/");
                        })
                        .effectiveAudience())
                .isEqualTo("https://acme.my.site.com");
    }
}
