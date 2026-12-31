/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.kthoms.operaton.connector.vault.VaultConnectionProperties;
import io.github.kthoms.operaton.connector.vault.VaultConnectorPlugin;
import io.github.kthoms.operaton.connector.vault.VaultRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property binding (one assertion per property), the switch, the conditional beans, the startup
 * validation and the plugin in a real engine (TEST-11).
 */
class VaultAutoConfigurationTest {

    private static final String PREFIX = VaultProperties.PREFIX + ".";
    private static final String DEFAULT = PREFIX + "connections.default.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(VaultAutoConfiguration.class))
            .withPropertyValues(DEFAULT + "address=http://127.0.0.1:8200", DEFAULT + "token=hvs.test-token");

    @Test
    void registersTheRegistryAndThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(VaultConnectorPlugin.class).hasBean("vaultConnectorPlugin");
            assertThat(context).hasSingleBean(VaultRegistry.class).hasBean("vaultRegistry");
            assertThat(context.getBean(VaultConnectorPlugin.class).getRegistry())
                    .isSameAs(context.getBean(VaultRegistry.class));
            assertThat(context.getBean(VaultRegistry.class).names()).containsExactly("default");
            assertThat(context.getBean(VaultProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void bindsEveryProperty(@TempDir Path dir) throws Exception {
        Path ca = dir.resolve("ca.pem");
        Files.copy(new org.springframework.core.io.ClassPathResource("test-ca.pem").getInputStream(), ca);
        String kyc = PREFIX + "connections.kyc.";
        runner.withPropertyValues(
                        PREFIX + "default-connection=kyc",
                        kyc + "address=https://vault.example.org:8200",
                        kyc + "namespace=team-a",
                        kyc + "auth-method=approle",
                        kyc + "approle.auth-mount=team-approle",
                        kyc + "approle.role-id=role-1",
                        kyc + "approle.secret-id=secret-1",
                        kyc + "transit-mount=team-transit",
                        kyc + "kv-mount=team-kv",
                        kyc + "tls-ca-file=" + ca,
                        kyc + "allow-insecure-http=true",
                        kyc + "connect-timeout=2s",
                        kyc + "request-timeout=15s",
                        kyc + "max-call-duration=1m",
                        kyc + "string-variable-limit=3000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    VaultProperties properties = context.getBean(VaultProperties.class);
                    assertThat(properties.getDefaultConnection()).isEqualTo("kyc");
                    VaultConnectionProperties config =
                            properties.getConnections().get("kyc");
                    assertThat(config.getAddress()).isEqualTo("https://vault.example.org:8200");
                    assertThat(config.getNamespace()).isEqualTo("team-a");
                    assertThat(config.getAuthMethod()).isEqualTo("approle");
                    assertThat(config.getToken()).isNull();
                    assertThat(config.getApprole().getAuthMount()).isEqualTo("team-approle");
                    assertThat(config.getApprole().getRoleId()).isEqualTo("role-1");
                    assertThat(config.getApprole().getSecretId()).isEqualTo("secret-1");
                    assertThat(config.getTransitMount()).isEqualTo("team-transit");
                    assertThat(config.getKvMount()).isEqualTo("team-kv");
                    assertThat(config.getTlsCaFile()).isEqualTo(ca.toString());
                    assertThat(config.isAllowInsecureHttp()).isTrue();
                    assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(1));
                    assertThat(config.getStringVariableLimit()).isEqualTo(3000);
                    VaultConnectionProperties token =
                            properties.getConnections().get("default");
                    assertThat(token.getToken()).isEqualTo("hvs.test-token");
                    assertThat(token.getAuthMethod()).isEqualTo("token");
                    assertThat(token.getStringVariableLimit()).isEqualTo(2000);
                    assertThat(context.getBean(VaultRegistry.class)
                                    .connection(null)
                                    .name())
                            .isEqualTo("kyc");
                });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(VaultConnectorPlugin.class).doesNotHaveBean(VaultRegistry.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasSingleBean(VaultConnectorPlugin.class);
            assertThat(context.getBean(VaultProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled"));
    }

    @Test
    void anInvalidConnectionFailsTheStartup() {
        runner.withPropertyValues(DEFAULT + "address=http://vault.example.org:8200")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "Vault connection 'default': address uses http to a host that is not" + " loopback"));
        runner.withPropertyValues(DEFAULT + "request-timeout=soon")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(DEFAULT + "request-timeout"));
    }

    @Test
    void aStringVariableLimitOutsideTheRangeFailsTheStartup() {
        for (String limit : new String[] {"0", "4001"}) {
            runner.withPropertyValues(DEFAULT + "string-variable-limit=" + limit)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(
                                    "Vault connection 'default': string-variable-limit must be between 1 and 4000, was "
                                            + limit));
        }
    }

    @Test
    void noConnectionFailsTheStartup() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(VaultAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("No Vault connection configured: define at least one under"
                                + " operaton.extensions.connector.vault.connections"));
    }

    @Test
    void anUnknownDefaultConnectionFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "default-connection=crm")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "The default Vault connection 'crm' is not configured; configured: [default]"));
    }

    @Test
    void userBeansReplaceTheDefaults() {
        runner.withUserConfiguration(UserConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(VaultRegistry.class)).isSameAs(UserConfiguration.REGISTRY);
            assertThat(context.getBean(VaultConnectorPlugin.class)).isSameAs(UserConfiguration.PLUGIN);
        });
    }

    @Test
    void theRegistryIsClosedWithTheContext() {
        VaultRegistry[] registry = new VaultRegistry[1];
        runner.run(context -> registry[0] = context.getBean(VaultRegistry.class));

        assertThat(catchThrowable(() -> registry[0].connection(null)))
                .hasMessage("The Vault connection registry is closed");
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            VaultConnectorPlugin plugin = context.getBean(VaultConnectorPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("vault-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                assertThat(plugin.getRegistry().connection(null).name()).isEqualTo("default");
            } finally {
                engine.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserConfiguration {

        static final VaultRegistry REGISTRY = new VaultRegistry(Map.of("own", ownConnection()), null);
        static final VaultConnectorPlugin PLUGIN = new VaultConnectorPlugin(REGISTRY);

        private static VaultConnectionProperties ownConnection() {
            VaultConnectionProperties config = new VaultConnectionProperties();
            config.setAddress("http://localhost:8200");
            config.setToken("own");
            return config;
        }

        @Bean
        VaultRegistry vaultRegistry() {
            return REGISTRY;
        }

        @Bean
        VaultConnectorPlugin vaultConnectorPlugin() {
            return PLUGIN;
        }
    }
}
