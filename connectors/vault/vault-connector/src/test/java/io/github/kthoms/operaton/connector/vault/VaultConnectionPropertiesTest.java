/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every setting is validated at startup with a message that names the connection and the property (ERR-5, CFG-7). */
class VaultConnectionPropertiesTest {

    private static VaultConnectionProperties valid() {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress("https://vault.example.org:8200/");
        config.setToken("hvs.valid-token");
        return config;
    }

    private static void assertRefused(Consumer<VaultConnectionProperties> change, String message) {
        VaultConnectionProperties config = valid();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("crm"))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("Vault connection 'crm': " + message);
    }

    private static void assertAccepted(Consumer<VaultConnectionProperties> change) {
        VaultConnectionProperties config = valid();
        change.accept(config);
        assertThatCode(() -> config.validate("crm")).doesNotThrowAnyException();
    }

    @Test
    void defaults() {
        VaultConnectionProperties config = valid();

        assertThat(config.getAddress()).isEqualTo("https://vault.example.org:8200");
        assertThat(config.getAuthMethod()).isEqualTo("token");
        assertThat(config.getTransitMount()).isEqualTo("transit");
        assertThat(config.getKvMount()).isEqualTo("secret");
        assertThat(config.getApprole().getAuthMount()).isEqualTo("approle");
        assertThat(config.getNamespace()).isNull();
        assertThat(config.getTlsCaFile()).isNull();
        assertThat(config.isAllowInsecureHttp()).isFalse();
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(30));
        assertThatCode(() -> config.validate("crm")).doesNotThrowAnyException();
    }

    @Test
    void theAddressMustBeHttpsOrLoopbackHttp() {
        assertRefused(c -> c.setAddress(null), "address is required");
        assertRefused(
                c -> c.setAddress("ftp://vault.example.org"),
                "address must be an absolute http or https URL with a host and without user info, query or fragment");
        assertRefused(
                c -> c.setAddress("https://user:pw@vault.example.org"),
                "address must be an absolute http or https URL with a host and without user info, query or fragment");
        assertRefused(
                c -> c.setAddress("https://vault.example.org?x=1"),
                "address must be an absolute http or https URL with a host and without user info, query or fragment");
        assertRefused(c -> c.setAddress("https://vault example"), "address is not a valid URL");
        assertRefused(
                c -> c.setAddress("http://vault.example.org:8200"),
                "address uses http to a host that is not loopback; use https, or set allow-insecure-http (tokens and"
                        + " values then travel unencrypted)");
        assertAccepted(c -> c.setAddress("http://127.0.0.1:8200"));
        assertAccepted(c -> c.setAddress("http://localhost:8200"));
        assertAccepted(c -> c.setAddress("http://[::1]:8200"));
        assertAccepted(c -> {
            c.setAddress("http://vault.internal:8200");
            c.setAllowInsecureHttp(true);
        });
    }

    @Test
    void authenticationIsATokenOrAnAppRole() {
        assertRefused(c -> c.setToken(" "), "token is required with auth-method token");
        assertRefused(c -> c.setToken("with space"), "token must consist of visible ASCII characters only");
        assertRefused(
                c -> c.getApprole().setRoleId("r"),
                "approle.role-id and approle.secret-id must be unset with auth-method token");
        assertRefused(c -> c.setAuthMethod("kubernetes"), "auth-method must be 'token' or 'approle', was 'kubernetes'");
        assertRefused(c -> c.setAuthMethod(""), "auth-method must be 'token' or 'approle', was empty");
        assertRefused(c -> c.setAuthMethod("approle"), "token must be unset with auth-method approle");
        assertRefused(
                c -> {
                    c.setAuthMethod("approle");
                    c.setToken(null);
                },
                "approle.role-id is required with auth-method approle");
        assertRefused(
                c -> {
                    c.setAuthMethod("approle");
                    c.setToken(null);
                    c.getApprole().setRoleId("role");
                },
                "approle.secret-id is required with auth-method approle");
        assertRefused(
                c -> {
                    c.setAuthMethod("approle");
                    c.setToken(null);
                    c.getApprole().setRoleId("role");
                    c.getApprole().setSecretId("se cret");
                },
                "approle.secret-id must consist of visible ASCII characters only");
        assertRefused(c -> c.setApprole(null), "approle must not be null");
        assertAccepted(c -> {
            c.setAuthMethod("APPROLE");
            c.setToken(null);
            c.getApprole().setRoleId("role");
            c.getApprole().setSecretId("secret");
            c.getApprole().setAuthMount("/team/approle/");
        });
    }

    @Test
    void pathsAreSegmentsWithoutTraversal() {
        String rule = " must be a path of letters, digits, '_', '.' and '-' segments separated by '/', without a '.' or"
                + " '..' segment";
        assertRefused(c -> c.setTransitMount("transit/../sys"), "transit-mount" + rule);
        assertRefused(c -> c.setKvMount("kv/./v2"), "kv-mount" + rule);
        assertRefused(c -> c.setKvMount("kv/.."), "kv-mount" + rule);
        assertRefused(c -> c.setKvMount("kv v2"), "kv-mount" + rule);
        assertRefused(c -> c.setKvMount(" "), "kv-mount" + rule);
        assertRefused(c -> c.setNamespace("a//b"), "namespace" + rule);
        assertAccepted(c -> {
            c.setTransitMount("/team-a/transit/");
            c.setKvMount("kv-v2");
            c.setNamespace("team-a/kyc");
        });
    }

    @Test
    void theStringVariableLimitIsBetweenOneAndFourThousand() {
        assertThat(new VaultConnectionProperties().getStringVariableLimit()).isEqualTo(2000);
        assertRefused(c -> c.setStringVariableLimit(0), "string-variable-limit must be between 1 and 4000, was 0");
        assertRefused(c -> c.setStringVariableLimit(-5), "string-variable-limit must be between 1 and 4000, was -5");
        assertRefused(
                c -> c.setStringVariableLimit(4001), "string-variable-limit must be between 1 and 4000, was 4001");
        assertAccepted(c -> c.setStringVariableLimit(1));
        assertAccepted(c -> c.setStringVariableLimit(4000));
    }

    @Test
    void durationsHaveBounds() {
        assertRefused(
                c -> c.setRequestTimeout(Duration.ofMillis(99)),
                "request-timeout must be between PT0.1S and PT2M, was PT0.099S");
        assertRefused(
                c -> c.setRequestTimeout(Duration.ofSeconds(121)),
                "request-timeout must be between PT0.1S and PT2M, was PT2M1S");
        assertRefused(c -> c.setRequestTimeout(null), "request-timeout must be between PT0.1S and PT2M, was null");
        assertRefused(
                c -> c.setConnectTimeout(Duration.ofSeconds(11)),
                "connect-timeout must be between PT0.1S and PT10S, was PT11S");
        assertRefused(
                c -> c.setMaxCallDuration(Duration.ofSeconds(9)),
                "max-call-duration must be between PT10S and PT4M, was PT9S");
        assertRefused(
                c -> c.setMaxCallDuration(Duration.ofMinutes(4).plusMillis(1)),
                "max-call-duration must be between PT10S and PT4M, was PT4M0.001S");
        assertAccepted(c -> {
            c.setRequestTimeout(Duration.ofMillis(100));
            c.setConnectTimeout(Duration.ofMillis(100));
            c.setMaxCallDuration(Duration.ofMillis(100));
        });
        assertAccepted(c -> {
            c.setRequestTimeout(Duration.ofMinutes(2));
            c.setMaxCallDuration(Duration.ofMinutes(4));
        });
    }

    @Test
    void theCaFileMustBeReadableAndNeedsHttps(@TempDir Path dir) throws Exception {
        Path ca = Files.writeString(dir.resolve("ca.pem"), "not used here");
        assertRefused(
                c -> c.setTlsCaFile(dir.resolve("missing.pem").toString()),
                "tls-ca-file " + dir.resolve("missing.pem") + " is not a readable file");
        assertRefused(
                c -> {
                    c.setAddress("http://localhost:8200");
                    c.setTlsCaFile(ca.toString());
                },
                "tls-ca-file is set, but the address uses http");
        assertAccepted(c -> c.setTlsCaFile(ca.toString()));
    }

    @Test
    void secretsAreHiddenInToString() {
        VaultConnectionProperties config = valid();
        config.getApprole().setSecretId("the-secret-id");
        config.getApprole().setRoleId("the-role-id");

        assertThat(config.toString())
                .contains("token=***", "secretId=***", "roleId=set", "address=https://vault.example.org:8200")
                .doesNotContain("hvs.valid-token", "the-secret-id", "the-role-id");
    }

    @Test
    void theRegistryKeepsAValidatedCopy() {
        VaultConnectionProperties config = valid();
        VaultRegistry registry = new VaultRegistry(Map.of("crm", config), null);
        config.setAddress("http://vault.example.org");

        assertThat(registry.connection(null).name()).isEqualTo("crm");
        assertThatThrownBy(() -> new VaultRegistry(Map.of("crm", config), null))
                .hasMessageStartingWith("Vault connection 'crm': address uses http");
    }
}
