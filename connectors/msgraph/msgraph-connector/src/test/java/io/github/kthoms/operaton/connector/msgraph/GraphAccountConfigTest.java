/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class GraphAccountConfigTest {

    private static GraphAccountConfig valid() {
        GraphAccountConfig config = new GraphAccountConfig();
        config.setTenantId("contoso.onmicrosoft.com");
        config.setClientId("client");
        config.setClientSecret("secret");
        return config;
    }

    @Test
    void aMinimalSecretAccountIsValid() {
        assertThatCode(() -> valid().validate("m365")).doesNotThrowAnyException();
    }

    @Test
    void aRefreshTokenAloneIsACredentialForPublicClients() {
        GraphAccountConfig config = valid();
        config.setClientSecret(null);
        config.setRefreshToken("r");
        assertThatCode(() -> config.validate("m365")).doesNotThrowAnyException();
        assertThat(config.delegated()).isTrue();
    }

    static Stream<Arguments> invalid() {
        return Stream.of(
                Arguments.of(
                        "no tenant", (Consumer<GraphAccountConfig>) c -> c.setTenantId(" "), "tenant-id is required"),
                Arguments.of("tenant dot", (Consumer<GraphAccountConfig>) c -> c.setTenantId("."), "tenant-id must be"),
                Arguments.of(
                        "tenant dot dot", (Consumer<GraphAccountConfig>) c -> c.setTenantId(".."), "tenant-id must be"),
                Arguments.of(
                        "tenant with slash",
                        (Consumer<GraphAccountConfig>) c -> c.setTenantId("a/../b"),
                        "tenant-id must be"),
                Arguments.of(
                        "no client", (Consumer<GraphAccountConfig>) c -> c.setClientId(null), "client-id is required"),
                Arguments.of(
                        "no credential", (Consumer<GraphAccountConfig>) c -> c.setClientSecret(null), "no credential"),
                Arguments.of(
                        "secret and certificate",
                        (Consumer<GraphAccountConfig>) c -> c.setCertificateKeystore("/tmp/x.p12"),
                        "not both"),
                Arguments.of(
                        "certificate without password",
                        (Consumer<GraphAccountConfig>) c -> {
                            c.setClientSecret(null);
                            c.setCertificateKeystore("/tmp/x.p12");
                        },
                        "certificate-keystore-password is required"),
                Arguments.of(
                        "unreadable keystore",
                        (Consumer<GraphAccountConfig>) c -> {
                            c.setClientSecret(null);
                            c.setCertificateKeystore("/nonexistent/x.p12");
                            c.setCertificateKeystorePassword("pw");
                        },
                        "is not a readable file"),
                Arguments.of(
                        "bad base url",
                        (Consumer<GraphAccountConfig>) c -> c.setBaseUrl("ftp://graph"),
                        "base-url must be an https URL"),
                Arguments.of(
                        "blank authority",
                        (Consumer<GraphAccountConfig>) c -> c.setAuthority(""),
                        "authority must not be blank"),
                Arguments.of(
                        "zero timeout",
                        (Consumer<GraphAccountConfig>) c -> c.setRequestTimeout(Duration.ZERO),
                        "request-timeout must be a positive duration"),
                Arguments.of(
                        "max-call-duration below request-timeout",
                        (Consumer<GraphAccountConfig>) c -> {
                            c.setRequestTimeout(Duration.ofSeconds(20));
                            c.setMaxCallDuration(Duration.ofSeconds(19));
                        },
                        "max-call-duration must be at least request-timeout"),
                Arguments.of(
                        "max-call-duration unset",
                        (Consumer<GraphAccountConfig>) c -> c.setMaxCallDuration(null),
                        "max-call-duration must be at least request-timeout"),
                Arguments.of(
                        "max-call-duration above one hour",
                        (Consumer<GraphAccountConfig>) c -> c.setMaxCallDuration(Duration.ofHours(2)),
                        "max-call-duration must not exceed PT1H"),
                Arguments.of(
                        "too many retries",
                        (Consumer<GraphAccountConfig>) c -> c.setMaxRetries(11),
                        "max-retries must be between 0 and 10"),
                Arguments.of(
                        "negative download limit",
                        (Consumer<GraphAccountConfig>) c -> c.setMaxDownloadBytes(0),
                        "max-download-bytes must be between 1 and"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalid")
    void invalidConfigurationIsRefusedWithTheAccountNameAndTheReason(
            String name, Consumer<GraphAccountConfig> mutation, String message) {
        GraphAccountConfig config = valid();
        mutation.accept(config);
        assertThatThrownBy(() -> config.validate("m365"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("Microsoft Graph account 'm365'")
                .hasMessageContaining(message);
    }

    @Test
    void toStringNeverContainsASecret() {
        GraphAccountConfig config = valid();
        config.setClientSecret("very-secret-value");
        config.setRefreshToken("very-secret-refresh");
        config.setCertificateKeystorePassword("very-secret-password");
        assertThat(config.toString())
                .doesNotContain("very-secret-value", "very-secret-refresh", "very-secret-password")
                .contains("contoso.onmicrosoft.com");
    }

    @Test
    void theRegistryRefusesNoAccountsUnknownDefaultsAndAmbiguity() {
        assertThatThrownBy(() -> new GraphAccountRegistry(Map.of(), null))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("No Microsoft Graph account configured");
        assertThatThrownBy(() -> new GraphAccountRegistry(Map.of("a", valid()), "b"))
                .hasMessageContaining("default Microsoft Graph account 'b' is not configured");
        GraphAccountRegistry two = new GraphAccountRegistry(Map.of("a", valid(), "b", valid()), null);
        assertThatThrownBy(() -> two.account(null)).hasMessageContaining("no default account configured");
        assertThatThrownBy(() -> two.account("c"))
                .hasMessageContaining("Unknown Microsoft Graph account in parameter 'account'");
        assertThat(new GraphAccountRegistry(Map.of("only", valid()), null)
                        .account(null)
                        .account())
                .isEqualTo("only");
    }

    @Test
    void aLimitSetOnThePluginThatDiffersFromTheGivenRegistryStopsTheEngine() {
        GraphAccountRegistry registryA =
                new GraphAccountRegistry(Map.of("a", valid()), null, new InMemoryRefreshTokenStore());
        GraphConnectorPlugin pluginA = new GraphConnectorPlugin(registryA);
        pluginA.setStringVariableLimit(4000);

        assertThatThrownBy(() -> pluginA.preInit(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("string-variable-limit 4000 was set on the plugin")
                .hasMessageContaining("a ready registry with string-variable-limit 2000");

        GraphAccountRegistry registryB =
                new GraphAccountRegistry(Map.of("a", valid()), null, new InMemoryRefreshTokenStore(), 4000);
        GraphConnectorPlugin pluginB = new GraphConnectorPlugin(registryB);
        pluginB.setStringVariableLimit(4000);
        pluginB.preInit(null);
        assertThat(pluginB.getRegistry()).isSameAs(registryB);

        GraphConnectorPlugin pluginC = new GraphConnectorPlugin(registryA);
        pluginC.preInit(null);
        assertThat(pluginC.getRegistry().stringVariableLimit()).isEqualTo(2000);
    }
}
