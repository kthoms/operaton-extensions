/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderPlugin;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class SecretsProviderAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.plugin.secrets-provider.";

    @TempDir
    Path secrets;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SecretsProviderAutoConfiguration.class));

    @Test
    void registersThePluginWithTheEnvironmentProviderByDefault() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(SecretsProviderPlugin.class);
            assertThat(context.getBean(SecretsProviderPlugin.class).validate()).containsExactly("environment");
            assertThat(context.getBean(SecretsProviderProperties.class).getCacheTtl())
                    .hasMinutes(5);
        });
    }

    @Test
    void mapsEveryProperty() {
        runner.withPropertyValues(
                        PREFIX + "providers=vault,directory,environment",
                        PREFIX + "cache-ttl=30s",
                        PREFIX + "environment.prefix=APP_SECRET_",
                        PREFIX + "directory.path=" + secrets,
                        PREFIX + "vault.address=https://vault.example.org:8200",
                        PREFIX + "vault.kv-mount=team/kv",
                        PREFIX + "vault.auth-method=kubernetes",
                        PREFIX + "vault.kubernetes.role=operaton",
                        PREFIX + "vault.kubernetes.auth-mount=k8s-prod",
                        PREFIX + "vault.kubernetes.jwt-path=/var/run/secrets/tokens/vault",
                        PREFIX + "vault.request-timeout=3s",
                        PREFIX + "vault.allow-insecure-http=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(SecretsProviderPlugin.class).validate())
                            .containsExactly("vault", "directory", "environment");
                    SecretsProviderProperties properties = context.getBean(SecretsProviderProperties.class);
                    assertThat(properties.getCacheTtl()).hasSeconds(30);
                    assertThat(properties.getEnvironment().getPrefix()).isEqualTo("APP_SECRET_");
                    assertThat(properties.getVault().getKvMount()).isEqualTo("team/kv");
                    assertThat(properties.getVault().getKubernetes().getAuthMount())
                            .isEqualTo("k8s-prod");
                    assertThat(properties.getVault().getKubernetes().getJwtPath())
                            .isEqualTo("/var/run/secrets/tokens/vault");
                    assertThat(properties.getVault().getRequestTimeout()).hasSeconds(3);
                });
    }

    @Test
    void theTokenIsHiddenFromToString() {
        runner.withPropertyValues(
                        PREFIX + "providers=vault",
                        PREFIX + "vault.address=https://vault.example.org:8200",
                        PREFIX + "vault.token=hvs.do-not-print")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(SecretsProviderProperties.class)
                                    .getVault()
                                    .toString())
                            .contains("token=***")
                            .doesNotContain("hvs.do-not-print");
                });
    }

    @Test
    void failsStartupOnAnUnknownProvider() {
        runner.withPropertyValues(PREFIX + "providers=environment,aws")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("unknown provider 'aws'"));
    }

    @Test
    void failsStartupOnPlainHttpToARemoteVault() {
        runner.withPropertyValues(
                        PREFIX + "providers=vault",
                        PREFIX + "vault.address=http://vault.example.org:8200",
                        PREFIX + "vault.token=t")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("set vaultAllowInsecureHttp"));
        runner.withPropertyValues(
                        PREFIX + "providers=vault",
                        PREFIX + "vault.address=http://vault.example.org:8200",
                        PREFIX + "vault.token=t",
                        PREFIX + "vault.allow-insecure-http=true")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void failsStartupWhenTheDirectoryIsMissing() {
        runner.withPropertyValues(PREFIX + "providers=directory", PREFIX + "directory.path=" + secrets.resolve("x"))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("is not an existing directory"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SecretsProviderPlugin.class));
    }

    @Test
    void anApplicationBeanReplacesTheAutoConfiguredPlugin() {
        runner.withUserConfiguration(OwnPlugin.class).run(context -> {
            assertThat(context).hasSingleBean(SecretsProviderPlugin.class);
            assertThat(context).hasBean("ownPlugin").doesNotHaveBean("secretsProviderPlugin");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnPlugin {
        @Bean
        SecretsProviderPlugin ownPlugin() {
            return new SecretsProviderPlugin();
        }
    }
}
