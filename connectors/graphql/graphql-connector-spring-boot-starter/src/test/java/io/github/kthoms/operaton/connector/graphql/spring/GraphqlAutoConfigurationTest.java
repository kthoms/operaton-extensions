/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.graphql.GraphqlEndpointConfig;
import io.github.kthoms.operaton.connector.graphql.GraphqlPlugin;
import io.github.kthoms.operaton.connector.graphql.GraphqlRegistry;
import io.github.kthoms.operaton.connector.graphql.delegate.GraphqlDelegate;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Property binding, the switch, the conditional beans, startup validation and the plugin in a real engine (TEST-11). */
class GraphqlAutoConfigurationTest {

    private static final String PREFIX = GraphqlProperties.PREFIX + ".";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(GraphqlAutoConfiguration.class));

    private static final String[] ONE_ENDPOINT = {
        PREFIX + "endpoints.crm.url=https://crm.example/graphql", PREFIX + "endpoints.crm.authentication=none"
    };

    @Test
    void bindsEndpointsAndRegistersRegistryPluginAndDelegate() {
        runner.withPropertyValues(
                        PREFIX + "default-endpoint=crm",
                        PREFIX + "endpoints.crm.url=https://crm.example/graphql",
                        PREFIX + "endpoints.crm.authentication=bearer",
                        PREFIX + "endpoints.crm.token=s3cr3t",
                        PREFIX + "endpoints.crm.headers.X-Tenant=acme",
                        PREFIX + "endpoints.crm.connect-timeout=2s",
                        PREFIX + "endpoints.crm.request-timeout=PT20S",
                        PREFIX + "endpoints.crm.max-call-duration=PT2M",
                        PREFIX + "endpoints.crm.max-retries=2",
                        PREFIX + "endpoints.crm.retry-delay=500ms",
                        PREFIX + "endpoints.crm.max-retry-wait=10s",
                        PREFIX + "endpoints.crm.string-variable-limit=4000",
                        PREFIX + "endpoints.shop.url=https://shop.example/api/graphql",
                        PREFIX + "endpoints.shop.authentication=basic",
                        PREFIX + "endpoints.shop.username=integration",
                        PREFIX + "endpoints.shop.password=hunter2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(GraphqlRegistry.class)
                            .hasSingleBean(GraphqlPlugin.class)
                            .hasSingleBean(GraphqlDelegate.class);
                    GraphqlRegistry registry = context.getBean(GraphqlRegistry.class);
                    assertThat(registry.endpoint(null).name()).isEqualTo("crm");
                    assertThat(registry.names()).containsExactly("crm", "shop");
                    GraphqlEndpointConfig crm = context.getBean(GraphqlProperties.class)
                            .getEndpoints()
                            .get("crm");
                    assertThat(crm.getUrl()).isEqualTo("https://crm.example/graphql");
                    assertThat(crm.getAuthentication()).isEqualTo("bearer");
                    assertThat(crm.getHeaders()).containsEntry("X-Tenant", "acme");
                    assertThat(crm.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(crm.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(crm.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(crm.getMaxRetries()).isEqualTo(2);
                    assertThat(crm.getRetryDelay()).isEqualTo(Duration.ofMillis(500));
                    assertThat(crm.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(crm.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(crm.toString()).doesNotContain("s3cr3t");
                    assertThat(registry.endpoint("shop").stringVariableLimit()).isEqualTo(2000);
                    assertThat(context.getBean(GraphqlProperties.class).isEnabled())
                            .isTrue();
                });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context)
                    .doesNotHaveBean(GraphqlRegistry.class)
                    .doesNotHaveBean(GraphqlPlugin.class)
                    .doesNotHaveBean(GraphqlDelegate.class);
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void refusesToStartWithoutEndpoints() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No GraphQL endpoint configured"));
    }

    @Test
    void refusesToStartWithAnIncompleteEndpoint() {
        runner.withPropertyValues(
                        PREFIX + "endpoints.a.url=https://crm.example/graphql",
                        PREFIX + "endpoints.a.authentication=basic",
                        PREFIX + "endpoints.a.username=u")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("password is required"));
    }

    @Test
    void refusesToStartWithAnUnencryptedUrl() {
        runner.withPropertyValues(
                        PREFIX + "endpoints.a.url=http://crm.example/graphql",
                        PREFIX + "endpoints.a.authentication=none")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("not a valid absolute https URL"));
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(
                        PREFIX + "endpoints.a.url=https://crm.example/graphql",
                        PREFIX + "endpoints.a.authentication=none",
                        PREFIX + "endpoints.a.string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void aUserRegistryReplacesTheDefault() {
        runner.withUserConfiguration(UserRegistryConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(GraphqlRegistry.class);
            assertThat(context.getBean(GraphqlRegistry.class)).isSameAs(UserRegistryConfiguration.REGISTRY);
            assertThat(context.getBean(GraphqlPlugin.class).getRegistry()).isSameAs(UserRegistryConfiguration.REGISTRY);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.withPropertyValues(ONE_ENDPOINT).run(context -> {
            GraphqlPlugin plugin = context.getBean(GraphqlPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("graphql-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                assertThat(plugin.getRegistry().names()).containsExactly("crm");
            } finally {
                engine.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserRegistryConfiguration {

        static final GraphqlRegistry REGISTRY;

        static {
            GraphqlEndpointConfig config = new GraphqlEndpointConfig();
            config.setUrl("https://own.example/graphql");
            config.setAuthentication("none");
            REGISTRY = new GraphqlRegistry(Map.of("own", config), null);
        }

        @Bean
        GraphqlRegistry graphqlRegistry() {
            return REGISTRY;
        }
    }
}
