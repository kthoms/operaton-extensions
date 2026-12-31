/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Every configuration check of {@link KeycloakAdminConnectionConfig} and {@link KeycloakAdminRegistry}. */
class ConnectionConfigTest {

    private static KeycloakAdminConnectionConfig valid() {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl("https://sso.example.org/");
        config.setRealm("acme");
        config.setClientId("operaton");
        config.setClientSecret("s3cr3t-value");
        return config;
    }

    private static KeycloakAdminRegistry registry(KeycloakAdminConnectionConfig config) {
        return new KeycloakAdminRegistry(Map.of("hr", config), null);
    }

    @Test
    void aValidConnectionHasTheDocumentedDefaults() {
        KeycloakAdminConnectionConfig config = valid();

        KeycloakAdminClient client = registry(config).connection(null);

        assertThat(config.getServerUrl()).isEqualTo("https://sso.example.org");
        assertThat(config.effectiveAuthRealm()).isEqualTo("acme");
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(config.getMaxRetries()).isEqualTo(2);
        assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(500));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
        assertThat(config.isAllowInsecureHttp()).isFalse();
        assertThat(config.getAllowedRoles()).isEmpty();
        assertThat(config.getAllowedGroupPaths()).isEmpty();
        assertThat(config.isAllowEmailVerified()).isFalse();
        assertThat(client.name()).isEqualTo("hr");
        assertThat(client.realm()).isEqualTo("acme");
        assertThat(config.toString()).doesNotContain("s3cr3t-value");
    }

    static Stream<Arguments> invalid() {
        return Stream.of(
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setServerUrl(null), "server-url is required"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setServerUrl("ftp://sso.example.org"),
                        "server-url must be an absolute http or https URL"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setServerUrl("https://sso.example.org?x=1"),
                        "server-url must be an absolute http or https URL"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setServerUrl("https://u:p@sso.example.org"),
                        "server-url must be an absolute http or https URL"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setServerUrl("http://sso.example.org"),
                        "server-url uses http to a host other than localhost"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setRealm(null),
                        "realm (the realm whose" + " users are managed) is required"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setRealm("a\nb"),
                        "realm must be a name of at most 255 characters without control characters"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setRealm(".."),
                        "realm must be a name of at most 255 characters without control characters, and not '.' or"
                                + " '..'"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAuthRealm("."),
                        "auth-realm must be a name"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of("employee", "..")),
                        "allowed-roles must hold role names"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of(" ")),
                        "allowed-roles must hold role names"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of("employee", "*")),
                        "allowed-roles: '*' allows everything and must be the only entry"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of("/viewer")),
                        "allowed-roles must hold role names"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of("intranet/")),
                        "allowed-roles must hold role names"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of("intranet/..")),
                        "allowed-roles must hold role names"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedRoles(List.of("../viewer")),
                        "allowed-roles must hold role names"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedGroupPaths(List.of("*", "/staff")),
                        "allowed-group-paths: '*' allows everything and must be the only entry"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedGroupPaths(List.of("departments")),
                        "allowed-group-paths must hold group paths"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedGroupPaths(List.of("/a/../b")),
                        "allowed-group-paths must hold group paths"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAllowedGroupPaths(List.of("/a//b")),
                        "allowed-group-paths must hold group paths"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setAuthRealm("x".repeat(256)),
                        "auth-realm must be a name of at most 255 characters"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setClientId(null),
                        "client-id (the" + " service-account client) is required"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setClientSecret(null),
                        "client-secret is" + " required"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setClientSecret("s3cr3t value"),
                        "client-secret must consist of visible ASCII characters only"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setRequestTimeout(Duration.ZERO),
                        "request-timeout must be a positive duration, was PT0S"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setConnectTimeout(Duration.ofMinutes(11)),
                        "connect-timeout must be at most PT10M, was PT11M"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setMaxRetries(-1),
                        "max-retries must be between 0 and 10, was -1"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setMaxRetries(11),
                        "max-retries must be between 0 and 10, was 11"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setMaxRetryWait(Duration.ofHours(2)),
                        "max-retry-wait must be at most PT1H, was PT2H"),
                Arguments.of(
                        (Consumer<KeycloakAdminConnectionConfig>) c -> c.setMaxCallDuration(Duration.ofSeconds(19)),
                        "max-call-duration PT19S is shorter than request-timeout PT20S"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("invalid")
    void anInvalidConnectionIsRefusedWithoutEchoingTheSecret(
            Consumer<KeycloakAdminConnectionConfig> change, String message) {
        KeycloakAdminConnectionConfig config = valid();
        change.accept(config);

        assertThatThrownBy(() -> registry(config))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageStartingWith("Keycloak connection 'hr': ")
                .hasMessageContaining(message)
                .hasMessageNotContaining("s3cr3t");
    }

    @Test
    void httpIsAllowedToLoopbackAndWithTheExplicitSwitch() {
        KeycloakAdminConnectionConfig local = valid();
        local.setServerUrl("http://localhost:8080");
        KeycloakAdminConnectionConfig remote = valid();
        remote.setServerUrl("http://keycloak.internal:8080");
        remote.setAllowInsecureHttp(true);

        assertThat(registry(local).connection("hr").realm()).isEqualTo("acme");
        assertThat(registry(remote).connection("hr").realm()).isEqualTo("acme");
    }

    @Test
    void theRegistryChecksItsConnectionsAndTheDefault() {
        assertThatThrownBy(() -> new KeycloakAdminRegistry(Map.of(), null))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("operaton.extensions.connector.keycloak-admin.connections");
        assertThatThrownBy(() -> new KeycloakAdminRegistry(Map.of("hr", valid()), "it"))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageStartingWith("The default Keycloak connection 'it' is not configured; configured: [hr]");
        assertThatThrownBy(() -> new KeycloakAdminRegistry(Map.of("hr", valid()), null, 4001))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageStartingWith("string-variable-limit must be between 1 and 4000, was 4001");
        assertThatThrownBy(() -> new KeycloakAdminRegistry(Map.of("hr", valid()), null, 0))
                .hasMessageStartingWith("string-variable-limit must be between 1 and 4000, was 0");
        assertThat(new KeycloakAdminRegistry(Map.of("hr", valid()), null, 4000).stringVariableLimit())
                .isEqualTo(4000);
        assertThat(new KeycloakAdminRegistry(Map.of("hr", valid()), null, 1).stringVariableLimit())
                .isEqualTo(1);
    }

    @Test
    void twoConnectionsWithoutDefaultNeedAConnectionParameter() {
        KeycloakAdminRegistry registry = new KeycloakAdminRegistry(Map.of("hr", valid(), "it", valid()), null);

        assertThatThrownBy(() -> registry.connection(null))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageStartingWith("No 'connection' given and no default-connection configured");
        assertThat(registry.connection("it").name()).isEqualTo("it");
    }

    @Test
    void theRegistryKeepsASnapshotOfTheConfiguration() {
        KeycloakAdminConnectionConfig config = valid();
        KeycloakAdminRegistry registry = registry(config);

        config.setRealm("changed-later");

        assertThat(registry.connection("hr").realm()).isEqualTo("acme");
    }

    @Test
    void connectionsSlowerThanTheJobLockTimeAreNamed() {
        KeycloakAdminConnectionConfig slow = valid();
        slow.setMaxCallDuration(Duration.ofMinutes(10));
        KeycloakAdminRegistry registry = new KeycloakAdminRegistry(Map.of("hr", valid(), "slow", slow), "hr");

        assertThat(registry.connectionsExceeding(Duration.ofMinutes(5).toMillis()))
                .containsExactly("slow");
        assertThat(registry.connectionsExceeding(Duration.ofMinutes(10).toMillis()))
                .isEmpty();
    }

    @Test
    void theAllowListsTakeRealmRolesClientRolesPathsAndTheSingleStar() {
        KeycloakAdminConnectionConfig lists = valid();
        lists.setAllowedRoles(List.of("employee", "intranet/reader", "https://app.example.org/saml/viewer"));
        lists.setAllowedGroupPaths(List.of("/departments/engineering"));
        KeycloakAdminConnectionConfig all = valid();
        all.setAllowedRoles(List.of("*"));
        all.setAllowedGroupPaths(List.of("*"));

        assertThat(registry(lists).connection("hr").realm()).isEqualTo("acme");
        assertThat(registry(all).connection("hr").realm()).isEqualTo("acme");
    }

    @Test
    void allowListEntriesWithSurroundingSpacesAreRejectedAndANullEntryIsAClearError() {
        for (String entry : java.util.Arrays.asList(
                " employee",
                "employee ",
                " intranet/reader",
                "intranet/reader ",
                "intranet/ reader",
                "intranet /reader")) {
            KeycloakAdminConnectionConfig config = valid();
            config.setAllowedRoles(List.of(entry));
            assertThatThrownBy(() -> registry(config))
                    .as("role '%s'", entry)
                    .isInstanceOf(KeycloakAdminException.class)
                    .hasMessageContaining("allowed-roles must hold role names");
        }
        KeycloakAdminConnectionConfig trailing = valid();
        trailing.setAllowedGroupPaths(List.of("/staff "));
        assertThatThrownBy(() -> registry(trailing))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("no trailing space");
        KeycloakAdminConnectionConfig nullRole = valid();
        nullRole.setAllowedRoles(java.util.Arrays.asList("employee", null));
        assertThatThrownBy(() -> registry(nullRole))
                .isInstanceOf(KeycloakAdminException.class)
                .hasMessageContaining("allowed-roles must hold role names");
        KeycloakAdminConnectionConfig nullPath = valid();
        nullPath.setAllowedGroupPaths(java.util.Arrays.asList("/staff", null));
        assertThatThrownBy(() -> registry(nullPath)).isInstanceOf(KeycloakAdminException.class);
    }
}
