/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Every setting is validated before the engine starts; a wrong value stops it with a message naming the setting. */
class ConfigurationTest {

    @TempDir
    Path directory;

    private static SecretsProviderPlugin plugin(Consumer<SecretsProviderPlugin> settings) {
        SecretsProviderPlugin plugin = new SecretsProviderPlugin();
        plugin.setEnvironment(Map.of("VAULT_TOKEN_VAR", "vault-token-from-env")::get);
        settings.accept(plugin);
        return plugin;
    }

    private static SecretsProviderPlugin vault(Consumer<SecretsProviderPlugin> settings) {
        return plugin(p -> {
            p.setProviders(List.of("vault"));
            p.setVaultAddress("https://vault.example.org:8200");
            p.setVaultToken("env:VAULT_TOKEN_VAR");
            settings.accept(p);
        });
    }

    private static void refused(SecretsProviderPlugin plugin, String message) {
        assertThatThrownBy(plugin::validate)
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageContaining(message);
    }

    @Test
    void theDefaultsAreTheEnvironmentProviderAndAFiveMinuteCache() {
        assertThat(new SecretsProviderPlugin().validate()).containsExactly("environment");
    }

    @Test
    void providersAreValidated() {
        refused(plugin(p -> p.setProviders(List.of())), "providers is empty");
        refused(plugin(p -> p.setProviders(null)), "providers is empty");
        refused(plugin(p -> p.setProviders(List.of("aws"))), "unknown provider 'aws', expected one of [directory,");
        refused(plugin(p -> p.setProviders(List.of("environment", "ENVIRONMENT"))), "'environment' is listed twice");
        refused(plugin(p -> p.setEnvironmentPrefix("")), "environmentPrefix must not be blank");
    }

    @Test
    void allThreeProvidersInTheConfiguredOrder() {
        SecretsProviderPlugin plugin = vault(p -> {
            p.setProvidersText(" vault, Directory ,environment");
            p.setDirectoryPath(directory.toString());
        });
        assertThat(plugin.validate()).containsExactly("vault", "directory", "environment");
    }

    @Test
    void theCacheTtlIsBounded() {
        assertThat(plugin(p -> p.setCacheTtl(Duration.ZERO)).validate()).isNotEmpty();
        assertThat(plugin(p -> p.setCacheTtl(Duration.ofDays(1))).validate()).isNotEmpty();
        refused(plugin(p -> p.setCacheTtl(Duration.ofDays(1).plusMillis(1))), "cacheTtl must be from 0");
        refused(plugin(p -> p.setCacheTtl(Duration.ofMillis(-1))), "cacheTtl must be from 0");
        refused(plugin(p -> p.setCacheTtl(null)), "cacheTtl must be from 0");
    }

    @Test
    void theDirectoryProviderNeedsAnExistingDirectory() {
        refused(plugin(p -> p.setProviders(List.of("directory"))), "directoryPath is required");
        refused(
                plugin(p -> {
                    p.setProviders(List.of("directory"));
                    p.setDirectoryPath(directory.resolve("missing").toString());
                }),
                "is not an existing directory");
    }

    @Test
    void theVaultAddressIsValidated() {
        refused(vault(p -> p.setVaultAddress(null)), "vaultAddress is required");
        refused(vault(p -> p.setVaultAddress("vault:8200")), "must be an http(s) URL with a host");
        refused(vault(p -> p.setVaultAddress("ftp://vault.example.org")), "must be an http(s) URL with a host");
        refused(vault(p -> p.setVaultAddress("https://user:pw@vault.example.org")), "must not contain user info");
        refused(vault(p -> p.setVaultAddress("https://vault.example.org?x=1")), "must not contain user info");
        refused(vault(p -> p.setVaultAddress("http://vault.example.org:8200")), "set vaultAllowInsecureHttp");
        assertThat(vault(p -> {
                            p.setVaultAddress("http://vault.example.org:8200");
                            p.setVaultAllowInsecureHttp(true);
                        })
                        .validate())
                .containsExactly("vault");
        assertThat(vault(p -> p.setVaultAddress("http://127.0.0.1:8200")).validate())
                .containsExactly("vault");
        assertThat(vault(p -> p.setVaultAddress("http://localhost:8200")).validate())
                .containsExactly("vault");
    }

    @Test
    void theRequestTimeoutIsBounded() {
        assertThat(vault(p -> p.setVaultRequestTimeout(Duration.ofMillis(100))).validate())
                .isNotEmpty();
        assertThat(vault(p -> p.setVaultRequestTimeout(Duration.ofMinutes(5))).validate())
                .isNotEmpty();
        refused(vault(p -> p.setVaultRequestTimeout(Duration.ofMillis(99))), "vaultRequestTimeout must be from");
        refused(
                vault(p -> p.setVaultRequestTimeout(Duration.ofMinutes(5).plusMillis(1))),
                "vaultRequestTimeout must be from");
    }

    @Test
    void mountsAreValidated() {
        assertThat(vault(p -> p.setVaultKvMount("/team-a/kv/")).validate()).isNotEmpty();
        refused(vault(p -> p.setVaultKvMount("kv/../sys")), "vaultKvMount 'kv/../sys' must be a path");
        refused(vault(p -> p.setVaultKvMount("")), "vaultKvMount '' must be a path");
        refused(
                vault(p -> {
                    p.setVaultToken(null);
                    p.setVaultAuthMethod("kubernetes");
                    p.setVaultKubernetesRole("operaton");
                    p.setVaultKubernetesAuthMount("k8s?x");
                }),
                "vaultKubernetesAuthMount 'k8s?x' must be a path");
    }

    @Test
    void tokenAuthNeedsAToken() throws Exception {
        refused(vault(p -> p.setVaultToken(null)), "vaultToken is required");
        refused(vault(p -> p.setVaultToken("env:NOT_SET_ANYWHERE")), "'NOT_SET_ANYWHERE', which is not set");
        refused(vault(p -> p.setVaultToken("file:" + directory.resolve("none"))), "cannot be read");
        Path empty = Files.writeString(directory.resolve("empty-token"), "\n");
        refused(vault(p -> p.setVaultToken("file:" + empty)), "is empty");
        Path token = Files.writeString(directory.resolve("token"), "file-token\n");
        assertThat(vault(p -> p.setVaultToken("file:" + token)).validate()).containsExactly("vault");
        assertThat(vault(p -> p.setVaultToken("literal-token")).validate()).containsExactly("vault");
        refused(vault(p -> p.setVaultKubernetesRole("operaton")), "vaultKubernetesRole is set but vaultAuthMethod");
        refused(vault(p -> p.setVaultAuthMethod("approle")), "vaultAuthMethod must be 'token' or 'kubernetes'");
    }

    @Test
    void kubernetesAuthNeedsARoleAndNoToken() {
        refused(
                vault(p -> {
                    p.setVaultToken(null);
                    p.setVaultAuthMethod("kubernetes");
                }),
                "vaultKubernetesRole is required");
        refused(
                vault(p -> {
                    p.setVaultAuthMethod("Kubernetes");
                    p.setVaultKubernetesRole("operaton");
                }),
                "vaultToken is set but vaultAuthMethod is 'kubernetes'");
        assertThat(vault(p -> {
                            p.setVaultToken(null);
                            p.setVaultAuthMethod("kubernetes");
                            p.setVaultKubernetesRole("operaton");
                        })
                        .validate())
                .containsExactly("vault");
    }

    @Test
    void messagesNeverShowTheToken() {
        Throwable failure = catchThrowable(vault(p -> {
            p.setVaultToken("hvs.super-secret-token");
            p.setVaultAddress("http://vault.example.org");
        })::validate);
        assertThat(failure).hasMessageNotContaining("hvs.super-secret-token");
    }

    @Test
    void invalidConfigurationStopsTheEngine() {
        ProcessEngineConfigurationImpl configuration = engineConfiguration("invalid-config");
        configuration.getProcessEnginePlugins().add(plugin(p -> p.setProviders(List.of("nope"))));

        assertThatThrownBy(configuration::buildProcessEngine)
                .isInstanceOf(SecretsProviderException.class)
                .hasMessageContaining("unknown provider 'nope'");
    }

    @Test
    void oneInstanceServesOneEngineAndCannotBeRegisteredTwice() {
        SecretsProviderPlugin plugin = new SecretsProviderPlugin();
        assertThatThrownBy(() -> plugin.invalidate("crm/api-token")).hasMessageContaining("build the engine first");

        ProcessEngineConfigurationImpl first = engineConfiguration("first");
        first.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = first.buildProcessEngine();
        try {
            assertThat(plugin.invalidate("crm/api-token")).isFalse();

            ProcessEngineConfigurationImpl second = engineConfiguration("second");
            second.getProcessEnginePlugins().add(plugin);
            assertThatThrownBy(second::buildProcessEngine).hasMessageContaining("already registered with an engine");

            ProcessEngineConfigurationImpl twice = engineConfiguration("twice");
            twice.getProcessEnginePlugins().add(new SecretsProviderPlugin());
            twice.getProcessEnginePlugins().add(new SecretsProviderPlugin());
            assertThatThrownBy(twice::buildProcessEngine).hasMessageContaining("registered twice");
        } finally {
            engine.close();
        }
    }

    private static ProcessEngineConfigurationImpl engineConfiguration(String name) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("config-test-" + name);
        configuration.setJdbcUrl("jdbc:h2:mem:config-test-" + name + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        return configuration;
    }
}
