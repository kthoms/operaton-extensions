/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Invalid settings stop the registry from being built. */
class LdapConnectionPropertiesTest {

    private static LdapConnectionProperties valid() {
        LdapConnectionProperties p = new LdapConnectionProperties();
        p.setUrl("ldap://localhost:1");
        p.setVerifyOnStartup(false);
        return p;
    }

    private static void build(Consumer<LdapConnectionProperties> change) {
        LdapConnectionProperties p = valid();
        change.accept(p);
        new LdapConnectionRegistry(Map.of("x", p)).close();
    }

    @Test
    void aValidConnectionIsAcceptedWithoutConnectingWhenVerifyOnStartupIsOff() {
        assertThatCode(() -> build(p -> {})).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "ldap:///x|has no host",
                "http://localhost|must start with ldap:// or ldaps://",
                "not a url|invalid url"
            })
    void aBadUrlIsRejected(String url, String message) {
        assertThatThrownBy(() -> build(p -> p.setUrl(url)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("Connection 'x'")
                .hasMessageContaining(message);
    }

    @Test
    void aMissingUrlIsRejected() {
        assertThatThrownBy(() -> build(p -> p.setUrl(null)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("needs a url");
    }

    @Test
    void startTlsWithLdapsIsRejected() {
        assertThatThrownBy(() -> build(p -> {
                    p.setUrl("ldaps://localhost");
                    p.setStartTls(true);
                }))
                .hasMessageContaining("start-tls cannot be combined with an ldaps:// url");
    }

    @Test
    void aBindDnWithoutPasswordIsRejectedBecauseItWouldBindAnonymously() {
        assertThatThrownBy(() -> build(p -> p.setBindDn("cn=admin,dc=example,dc=org")))
                .hasMessageContaining("bind-dn but no bind-password");
    }

    @Test
    void aBindPasswordWithoutDnIsRejected() {
        assertThatThrownBy(() -> build(p -> p.setBindPassword("secret")))
                .hasMessageContaining("bind-password but no bind-dn");
    }

    @Test
    void poolSizeAndLimitsAreChecked() {
        assertThatThrownBy(() -> build(p -> p.setMaxConnections(0))).hasMessageContaining("max-connections");
        assertThatThrownBy(() -> build(p -> p.setDefaultSizeLimit(-1))).hasMessageContaining("default-size-limit");
        assertThatThrownBy(() -> build(p -> p.setConnectTimeout(Duration.ofSeconds(-1))))
                .hasMessageContaining("connect-timeout");
        assertThatThrownBy(() -> build(p -> p.setResponseTimeout(Duration.ofSeconds(-1))))
                .hasMessageContaining("response-timeout");
        assertThatThrownBy(() -> build(p -> p.setDefaultTimeLimit(Duration.ofSeconds(-1))))
                .hasMessageContaining("default-time-limit");
    }

    @Test
    void aTrustStoreNeedsItsPassword() {
        assertThatThrownBy(() -> build(p -> {
                    p.setUrl("ldaps://localhost");
                    p.setTrustStore("/some/file.p12");
                }))
                .hasMessageContaining("trust-store but no trust-store-password");
    }

    @Test
    void anUnreachableDirectoryStopsTheStartWhenVerifyOnStartupIsOn() {
        assertThatThrownBy(() -> build(p -> {
                    p.setUrl("ldap://localhost:1");
                    p.setVerifyOnStartup(true);
                }))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("cannot connect to ldap://localhost:1");
    }

    @Test
    void aWrongBindPasswordStopsTheStart() throws Exception {
        try (InMemoryDirectory directory = new InMemoryDirectory()) {
            LdapConnectionProperties p = directory.properties();
            p.setBindPassword("wrong");

            assertThatThrownBy(() -> new LdapConnectionRegistry(Map.of("default", p)))
                    .isInstanceOf(LdapConnectorException.class)
                    .hasMessageContaining("cannot connect")
                    .hasMessageContaining("invalid credentials");
        }
    }

    @Test
    void nothingIsRegisteredWhenOneOfSeveralConnectionsFails() {
        LdapConnectionProperties good = valid();
        LdapConnectionProperties bad = valid();
        bad.setMaxConnections(0);

        assertThatThrownBy(() -> new LdapConnectionRegistry(Map.of("good", good, "bad", bad)))
                .isInstanceOf(LdapConnectorException.class);
    }

    @Test
    void credentialsInTheUrlAreRejectedWithoutEchoingThem() {
        assertThatThrownBy(() -> build(p -> p.setUrl("ldaps://svc:hunter2@localhost")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("must not contain credentials")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("hunter2"));
        assertThatThrownBy(() -> build(p -> p.setUrl("http://svc:hunter2@localhost")))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("hunter2"));
        assertThatThrownBy(() -> build(p -> p.setUrl("ldaps://svc:hunter2@local host")))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("hunter2"));
    }

    @Test
    void aBaseDnPathOrQueryInTheUrlIsRejected() {
        assertThatThrownBy(() -> build(p -> p.setUrl("ldap://localhost/dc=example,dc=org")))
                .hasMessageContaining("put the base DN in base-dn");
        assertThatThrownBy(() -> build(p -> p.setUrl("ldap://localhost?x=1"))).hasMessageContaining("base-dn");
    }

    @Test
    void timeoutsThatDoNotFitAnIntAreRejected() {
        assertThatThrownBy(() -> build(p -> p.setConnectTimeout(Duration.ofDays(30))))
                .hasMessageContaining("connect-timeout must be between");
        assertThatThrownBy(() -> build(p -> p.setDefaultTimeLimit(Duration.ofDays(365L * 100))))
                .hasMessageContaining("default-time-limit must be between");
    }
}
