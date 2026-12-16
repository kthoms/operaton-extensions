/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The configuration is validated at startup: every invalid value stops the engine with a message that names it. */
class ConfigTest {

    private static ODataServiceConfig valid() {
        return Fixture.basic("http://localhost:8080");
    }

    private static void refused(Consumer<ODataServiceConfig> change, String message) {
        ODataServiceConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("erp"))
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("OData service 'erp': ")
                .hasMessageContaining(message);
    }

    @Test
    void aValidConfigurationPasses() {
        valid().validate("erp");
        Fixture.oauth("https://erp.example").validate("erp");
        Fixture.none("https://erp.example").validate("erp");
    }

    @Test
    void theServiceRootMustBeHttpsOrLoopbackWithoutUserInfoQueryOrFragment() {
        refused(c -> c.setServiceRoot(null), "service-root is required");
        refused(c -> c.setServiceRoot("http://erp.example/odata"), "not a valid absolute https URL");
        refused(c -> c.setServiceRoot("ftp://erp.example/odata"), "not a valid absolute https URL");
        refused(c -> c.setServiceRoot("https://user:pw@erp.example/odata"), "without user info");
        refused(c -> c.setServiceRoot("https://erp.example/odata?x=1"), "not a valid absolute https URL");
        refused(c -> c.setServiceRoot("https://erp.example/odata#f"), "not a valid absolute https URL");
        refused(c -> c.setServiceRoot("/odata"), "not a valid absolute https URL");
        ODataServiceConfig loopback = valid();
        loopback.setServiceRoot("http://127.0.0.1:9/odata/");
        loopback.validate("erp");
        assertThat(loopback.getServiceRoot()).isEqualTo("http://127.0.0.1:9/odata");
    }

    @Test
    void theAuthenticationMustBeNamedAndCompleteAndNotMixed() {
        refused(c -> c.setAuthentication(null), "authentication is required");
        refused(c -> c.setAuthentication("digest"), "authentication must be");
        refused(c -> c.setUsername(null), "username is required");
        refused(c -> c.setPassword(null), "password is required");
        refused(c -> c.setUsername("a:b"), "must not contain ':'");
        refused(c -> c.setToken("t"), "token is not used by this authentication");
        refused(c -> c.setClientId("c"), "token-url, client-id, client-secret, scope is not used");

        ODataServiceConfig none = Fixture.none("http://localhost");
        none.setPassword("p");
        assertThatThrownBy(() -> none.validate("erp")).hasMessageContaining("username, password is not used");

        ODataServiceConfig bearer = Fixture.none("http://localhost");
        bearer.setAuthentication("Bearer");
        assertThatThrownBy(() -> bearer.validate("erp")).hasMessageContaining("token is required");
        bearer.setToken("a\r\nb");
        assertThatThrownBy(() -> bearer.validate("erp")).hasMessageContaining("not allowed in a header value");

        ODataServiceConfig oauth = Fixture.oauth("http://localhost");
        oauth.setTokenUrl("http://idp.example/token");
        assertThatThrownBy(() -> oauth.validate("erp"))
                .hasMessageContaining("token-url is not a valid absolute https URL");
        oauth.setTokenUrl(null);
        assertThatThrownBy(() -> oauth.validate("erp")).hasMessageContaining("token-url is required");
        ODataServiceConfig oauth2 = Fixture.oauth("http://localhost");
        oauth2.setClientSecret(null);
        assertThatThrownBy(() -> oauth2.validate("erp")).hasMessageContaining("client-secret is required");
        oauth2.setClientSecret("s");
        oauth2.setTokenClientAuthentication("private-key-jwt");
        assertThatThrownBy(() -> oauth2.validate("erp")).hasMessageContaining("token-client-authentication must be");
        oauth2.setUsername("u");
        assertThatThrownBy(() -> oauth2.validate("erp")).hasMessageContaining("username, password is not used");
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndIsRefusedOutsideOneTo4000() {
        assertThat(valid().getStringVariableLimit()).isEqualTo(2000);
        ODataServiceConfig wide = valid();
        wide.setStringVariableLimit(4000);
        wide.validate("erp");
        refused(c -> c.setStringVariableLimit(4001), "string-variable-limit must be between 1 and 4000");
        refused(c -> c.setStringVariableLimit(0), "string-variable-limit must be between 1 and 4000");
    }

    @Test
    void maxCallDurationMustCoverOneRequestTimeoutAndTheFormerNameIsADeprecatedAlias() {
        refused(
                c -> {
                    c.setRequestTimeout(Duration.ofSeconds(20));
                    c.setMaxCallDuration(Duration.ofSeconds(19));
                },
                "max-call-duration must be at least request-timeout");
        ODataServiceConfig alias = valid();
        alias.setOperationTimeout(Duration.ofSeconds(90));
        assertThat(alias.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(90));
        alias.validate("erp");
        ODataServiceConfig both = valid();
        both.setOperationTimeout(Duration.ofSeconds(90));
        both.setMaxCallDuration(Duration.ofSeconds(90));
        assertThatThrownBy(() -> both.validate("erp"))
                .hasMessageContaining("OData service 'erp'")
                .hasMessageContaining("both operation-timeout")
                .hasMessageContaining("max-call-duration");
    }

    @Test
    void limitsAndDurationsAreChecked() {
        refused(c -> c.setMaxResults(0), "max-results must be between 1 and 100000");
        refused(c -> c.setMaxResults(100_001), "max-results must be between 1 and 100000");
        refused(c -> c.setMaxPageSize(0), "max-page-size must be between 1");
        refused(c -> c.setMaxRetries(11), "max-retries must be between 0 and 10");
        refused(c -> c.setMaxRetries(-1), "max-retries must be between 0 and 10");
        refused(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        refused(c -> c.setRequestTimeout(null), "request-timeout must be a positive duration");
        refused(c -> c.setMaxCallDuration(Duration.ofMinutes(5)), "max-call-duration must not exceed PT4M");
        refused(c -> c.setRetryDelay(Duration.ofSeconds(-1)), "retry-delay must be a positive duration");
        refused(c -> c.setMaxRetryWait(Duration.ofMinutes(10)), "max-retry-wait must not exceed");
        ODataServiceConfig noRetries = valid();
        noRetries.setMaxRetries(0);
        noRetries.setMaxRetryWait(Duration.ZERO);
        noRetries.validate("erp");
    }

    @Test
    void configuredHeadersMayNotReplaceWhatTheConnectorManages() {
        for (String reserved : new String[] {
            "Authorization",
            "cookie",
            "Accept",
            "content-type",
            "If-Match",
            "Prefer",
            "OData-Version",
            "X-CSRF-Token",
            "X-HTTP-Method",
            "X-HTTP-Method-Override",
            "Host"
        }) {
            refused(c -> c.setHeaders(Map.of(reserved, "x")), "is set by the connector");
        }
        refused(c -> c.setHeaders(Map.of("bad name", "x")), "is not a valid header name");
        refused(c -> c.setHeaders(Map.of("sap-client", " ")), "is blank");
        refused(c -> c.setHeaders(Map.of("sap-client", "1\r\nX-Evil: 1")), "not allowed in a header value");
        Map<String, String> ok = new LinkedHashMap<>();
        ok.put("sap-client", "100");
        ODataServiceConfig config = valid();
        config.setHeaders(ok);
        config.validate("erp");
    }

    @Test
    void theServiceNameIsChecked() {
        assertThatThrownBy(() -> valid().validate("bad name")).hasMessageContaining("must be 1 to 64");
        assertThatThrownBy(() -> valid().validate("-x")).hasMessageContaining("must be 1 to 64");
    }

    @Test
    void toStringHidesEverySecret() {
        ODataServiceConfig config = Fixture.oauth("http://localhost");
        config.setPassword("PW-MARKER");
        config.setToken("TOKEN-MARKER");
        assertThat(config.toString()).doesNotContain("PW-MARKER", "TOKEN-MARKER", "client-s3cr3t");
    }

    @Test
    void theRegistryRefusesAnEmptyOrInvalidConfigurationAndAnUnknownDefault() {
        assertThatThrownBy(() -> new ODataRegistry(Map.of(), null)).hasMessageContaining("No OData service configured");
        assertThatThrownBy(() -> new ODataRegistry(Map.of("erp", new ODataServiceConfig()), null))
                .hasMessageContaining("service-root is required");
        assertThatThrownBy(() -> new ODataRegistry(Map.of("erp", valid()), "other"))
                .hasMessageContaining("default OData service 'other' is not configured");
    }

    @Test
    void theRegistrySelectsTheServiceByNameByDefaultOrFailsWhenAmbiguous() {
        Map<String, ODataServiceConfig> two = new LinkedHashMap<>();
        two.put("erp", valid());
        two.put("crm", valid());
        ODataRegistry registry = new ODataRegistry(two, null);

        assertThat(registry.names()).containsExactly("erp", "crm");
        assertThat(registry.service("crm").name()).isEqualTo("crm");
        assertThatThrownBy(() -> registry.service(null)).hasMessageContaining("No 'service' given");
        assertThatThrownBy(() -> registry.service("nope")).hasMessageContaining("Unknown OData service");
        assertThat(new ODataRegistry(two, "crm").service(" ").name()).isEqualTo("crm");
        assertThat(new ODataRegistry(Map.of("only", valid()), null)
                        .service(null)
                        .name())
                .isEqualTo("only");
        registry.close();
        assertThatThrownBy(() -> registry.service("erp")).hasMessageContaining("closed");
    }

    @Test
    void laterChangesOfTheBeanDoNotReachTheRegistry() {
        ODataServiceConfig config = valid();
        ODataRegistry registry = new ODataRegistry(Map.of("erp", config), null);
        config.setServiceRoot("https://other.example");
        config.setStringVariableLimit(1);

        assertThat(registry.service("erp").stringVariableLimit()).isEqualTo(2000);
    }

    @Test
    void theRegistryOfAnEngineWithoutThePluginOrOutsideACommandFailsClearly() {
        assertThatThrownBy(ODataRegistry::current)
                .isInstanceOf(ODataException.class)
                .hasMessageContaining("inside a process engine command");
    }
}
