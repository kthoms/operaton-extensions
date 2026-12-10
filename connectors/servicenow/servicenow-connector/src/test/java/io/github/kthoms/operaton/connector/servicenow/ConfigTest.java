/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class ConfigTest {

    private static final String URL = "https://acme.service-now.com";

    private static ServiceNowInstanceConfig basic() {
        ServiceNowInstanceConfig config = new ServiceNowInstanceConfig();
        config.setAuth("basic");
        config.setInstanceUrl(URL);
        config.setUsername("svc");
        config.setPassword("pw");
        return config;
    }

    private static ServiceNowInstanceConfig oauth() {
        ServiceNowInstanceConfig config = new ServiceNowInstanceConfig();
        config.setAuth("oauth-client-credentials");
        config.setInstanceUrl(URL);
        config.setClientId("id");
        config.setClientSecret("secret");
        return config;
    }

    private static void refuses(ServiceNowInstanceConfig config, String message) {
        assertThatThrownBy(() -> config.validate("itsm"))
                .isInstanceOf(ServiceNowException.class)
                .hasMessageStartingWith("ServiceNow instance 'itsm': ")
                .hasMessageContaining(message);
    }

    private static void refuses(Consumer<ServiceNowInstanceConfig> change, String message) {
        ServiceNowInstanceConfig config = oauth();
        change.accept(config);
        refuses(config, message);
    }

    @Test
    void validConfigurationsPassWithTheDocumentedDefaults() {
        basic().validate("a");
        oauth().validate("a");
        ServiceNowInstanceConfig password = oauth();
        password.setAuth("oauth-password");
        password.setUsername("svc");
        password.setPassword("pw");
        password.validate("a");

        ServiceNowInstanceConfig config = oauth();
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
        assertThat(config.getPageSize()).isEqualTo(100);
        assertThat(config.getMaxQueryRecords()).isEqualTo(10_000);
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        assertThat(config.getAllowedTables()).isEmpty();
        assertThat(config.isRetryUnsafeOperations()).isFalse();
    }

    @Test
    void theAuthModeIsRequiredAndKnown() {
        ServiceNowInstanceConfig none = new ServiceNowInstanceConfig();
        none.setInstanceUrl(URL);
        refuses(none, "auth is required");
        refuses(config -> config.setAuth("saml"), "auth must be basic, oauth-password or oauth-client-credentials");
    }

    @Test
    void credentialsMustMatchTheMode() {
        ServiceNowInstanceConfig noPassword = basic();
        noPassword.setPassword(null);
        refuses(noPassword, "password is required for auth basic");
        ServiceNowInstanceConfig basicWithClient = basic();
        basicWithClient.setClientId("id");
        refuses(basicWithClient, "client-id is not used by auth basic");
        ServiceNowInstanceConfig colon = basic();
        colon.setUsername("a:b");
        refuses(colon, "must not contain ':'");
        refuses(config -> config.setClientSecret(null), "client-secret is required for auth oauth-client-credentials");
        refuses(config -> config.setUsername("svc"), "username is not used by auth oauth-client-credentials");
        ServiceNowInstanceConfig password = oauth();
        password.setAuth("oauth-password");
        refuses(password, "username is required for auth oauth-password");
    }

    @Test
    void theInstanceUrlMustBeHttpsOrLoopbackAndFreeOfUserInfoAndQuery() {
        refuses(config -> config.setInstanceUrl(null), "instance-url is required");
        refuses(config -> config.setInstanceUrl("http://acme.service-now.com"), "not a valid absolute https URL");
        refuses(config -> config.setInstanceUrl("https://user:pw@acme.service-now.com"), "without user info");
        refuses(config -> config.setInstanceUrl("https://acme.service-now.com?x=1"), "without user info or query");
        refuses(config -> config.setInstanceUrl("acme.service-now.com"), "not a valid absolute https URL");
        ServiceNowInstanceConfig local = oauth();
        local.setInstanceUrl("http://localhost:8080/");
        local.validate("a");
        assertThat(local.getInstanceUrl()).isEqualTo("http://localhost:8080");
    }

    @Test
    void tableNamesOfTheAllowListAreValidated() {
        refuses(
                config -> config.setAllowedTables(List.of("incident", "Bad Table")),
                "allowed-tables must hold table names");
        ServiceNowInstanceConfig config = oauth();
        config.setAllowedTables(List.of(" incident ", "", "change_request"));
        config.validate("a");
        assertThat(config.getAllowedTables()).containsExactly("incident", "change_request");
        assertThat(config.allows("incident")).isTrue();
        assertThat(config.allows("sys_user")).isFalse();
    }

    @Test
    void theStringVariableLimitIsBoundedTo4000() {
        refuses(config -> config.setStringVariableLimit(0), "string-variable-limit must be between 1 and 4000");
        refuses(config -> config.setStringVariableLimit(4001), "string-variable-limit must be between 1 and 4000");
        ServiceNowInstanceConfig config = oauth();
        config.setStringVariableLimit(4000);
        config.validate("a");
    }

    @Test
    void sizesAndDurationsAreBounded() {
        refuses(config -> config.setPageSize(0), "page-size must be between 1 and 1000");
        refuses(config -> config.setPageSize(1001), "page-size must be between 1 and 1000");
        refuses(config -> config.setMaxQueryRecords(0), "max-query-records");
        refuses(config -> config.setMaxQueryRecords(100_001), "max-query-records must be between 1 and 100000");
        refuses(config -> config.setMaxRetries(11), "max-retries must be between 0 and 10");
        refuses(config -> config.setRequestTimeout(Duration.ZERO), "request-timeout must be a positive duration");
        refuses(config -> config.setConnectTimeout(null), "connect-timeout must be a positive duration");
        refuses(config -> config.setRequestTimeout(Duration.ofSeconds(60)), "one request can take up to");
        refuses(config -> config.setMaxCallDuration(Duration.ofMinutes(6)), "longer than the job lock time");
        refuses(config -> config.setTokenMaxAge(Duration.ofMinutes(3)), "token-max-age");
        refuses(config -> config.setJobLockTime(Duration.ofDays(8)), "job-lock-time must be at most");
        refuses(
                config -> {
                    config.setRequestTimeout(Duration.ofSeconds(Long.MAX_VALUE / 4));
                    config.setMaxRetries(10);
                },
                "too large");
    }

    @Test
    void basicAuthNeedsNoTokenLifetimeCheckAndAShorterWorstCase() {
        ServiceNowInstanceConfig config = basic();
        config.setTokenMaxAge(Duration.ofSeconds(1));
        config.validate("a");
        assertThat(config.worstCaseRequestDuration()).isLessThan(oauth().worstCaseRequestDuration());
    }

    @Test
    void theRegistryValidatesAtConstructionAndResolvesTheDefault() {
        assertThatThrownBy(() -> new ServiceNowRegistry(Map.of(), null))
                .hasMessageContaining("No ServiceNow instance configured");
        ServiceNowInstanceConfig bad = oauth();
        bad.setClientSecret(null);
        assertThatThrownBy(() -> new ServiceNowRegistry(Map.of("a", bad), null))
                .hasMessageContaining("ServiceNow instance 'a'");
        assertThatThrownBy(() -> new ServiceNowRegistry(Map.of("a", oauth()), "b"))
                .hasMessageContaining("default ServiceNow instance 'b' is not configured");

        ServiceNowRegistry one = new ServiceNowRegistry(Map.of("a", oauth()), null);
        assertThat(one.instance(null).name()).isEqualTo("a");
        assertThatThrownBy(() -> one.instance("zzz")).hasMessageContaining("Unknown ServiceNow instance");

        Map<String, ServiceNowInstanceConfig> two = new java.util.LinkedHashMap<>();
        two.put("a", oauth());
        two.put("b", basic());
        ServiceNowRegistry both = new ServiceNowRegistry(two, null);
        assertThatThrownBy(() -> both.instance(null)).hasMessageContaining("no default");
        assertThat(new ServiceNowRegistry(two, "b").instance(" ").name()).isEqualTo("b");

        one.close();
        assertThatThrownBy(() -> one.instance("a")).hasMessageContaining("closed");
    }
}
