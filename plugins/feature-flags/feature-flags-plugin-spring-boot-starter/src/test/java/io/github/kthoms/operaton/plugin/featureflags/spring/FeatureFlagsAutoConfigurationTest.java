/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags.spring;

import static org.assertj.core.api.Assertions.assertThat;

import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.providers.memory.Flag;
import dev.openfeature.sdk.providers.memory.InMemoryProvider;
import io.github.kthoms.operaton.plugin.featureflags.ContextAttributes;
import io.github.kthoms.operaton.plugin.featureflags.FeatureFlagsPlugin;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** Property binding, the switch, the conditional bean and the plugin in a real engine (TEST-11). */
class FeatureFlagsAutoConfigurationTest {

    private static final String PREFIX = FeatureFlagsProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FeatureFlagsAutoConfiguration.class));

    @Test
    void isOffByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(FeatureFlagsPlugin.class);
        });
    }

    @Test
    void canBeSwitchedOffExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(FeatureFlagsPlugin.class));
    }

    @Test
    void enabledRegistersThePluginWithDefaults() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FeatureFlagsPlugin.class).hasBean("featureFlagsPlugin");
            FeatureFlagsPlugin plugin = context.getBean(FeatureFlagsPlugin.class);
            assertThat(plugin.getDomain()).isEqualTo(FeatureFlagsPlugin.DEFAULT_DOMAIN);
            assertThat(plugin.getContextVariables()).isEmpty();
            assertThat(plugin.getProvider()).isNull();
        });
    }

    @Test
    void bindsDomainAndContextVariables() {
        runner.withPropertyValues(
                        PREFIX + "enabled=true",
                        PREFIX + "domain=orders",
                        PREFIX + "context-variables=country,customerTier")
                .run(context -> {
                    FeatureFlagsPlugin plugin = context.getBean(FeatureFlagsPlugin.class);
                    assertThat(plugin.getDomain()).isEqualTo("orders");
                    assertThat(plugin.getContextVariables()).containsExactly("country", "customerTier");
                });
    }

    @Test
    void contextAttributesDefaultsToAllAndBindsHashedAndNone() {
        runner.withPropertyValues(PREFIX + "enabled=true")
                .run(context -> assertThat(
                                context.getBean(FeatureFlagsPlugin.class).getContextAttributes())
                        .isEqualTo(ContextAttributes.ALL));
        runner.withPropertyValues(PREFIX + "enabled=true", PREFIX + "context-attributes=hashed")
                .run(context -> assertThat(
                                context.getBean(FeatureFlagsPlugin.class).getContextAttributes())
                        .isEqualTo(ContextAttributes.HASHED));
        runner.withPropertyValues(PREFIX + "enabled=true", PREFIX + "context-attributes=none")
                .run(context -> assertThat(
                                context.getBean(FeatureFlagsPlugin.class).getContextAttributes())
                        .isEqualTo(ContextAttributes.NONE));
        runner.withPropertyValues(PREFIX + "enabled=true", PREFIX + "context-attributes=md5")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void onlyTrueOptsIn() {
        runner.withPropertyValues(PREFIX + "enabled=maybe")
                .run(context -> assertThat(context).doesNotHaveBean(FeatureFlagsPlugin.class));
    }

    @Test
    void aProviderBeanIsHandedToThePlugin() {
        runner.withPropertyValues(PREFIX + "enabled=true")
                .withUserConfiguration(ProviderConfiguration.class)
                .run(context -> assertThat(
                                context.getBean(FeatureFlagsPlugin.class).getProvider())
                        .isSameAs(ProviderConfiguration.PROVIDER));
    }

    @Test
    void twoProviderBeansFailTheContextStart() {
        runner.withPropertyValues(PREFIX + "enabled=true")
                .withUserConfiguration(TwoProvidersConfiguration.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(NoUniqueBeanDefinitionException.class)
                            .rootCause()
                            .hasMessageContaining(FeatureProvider.class.getName());
                });
    }

    @Test
    void aPrimaryProviderBeanIsChosenAmongSeveral() {
        runner.withPropertyValues(PREFIX + "enabled=true")
                .withUserConfiguration(TwoProvidersConfiguration.class, PrimaryProviderConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(FeatureFlagsPlugin.class).getProvider())
                            .isSameAs(PrimaryProviderConfiguration.PRIMARY);
                });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withPropertyValues(PREFIX + "enabled=true")
                .withUserConfiguration(UserPluginConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(FeatureFlagsPlugin.class);
                    assertThat(context.getBean(FeatureFlagsPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
                });
    }

    @Test
    void theAutoConfiguredPluginEvaluatesFlagsInAnEngine() {
        runner.withPropertyValues(PREFIX + "enabled=true", PREFIX + "domain=starter-" + UUID.randomUUID())
                .withUserConfiguration(ProviderConfiguration.class)
                .run(context -> {
                    ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("feature-flags-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
                    configuration.setJobExecutorActivate(false);
                    configuration.getProcessEnginePlugins().add(context.getBean(FeatureFlagsPlugin.class));
                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        engine.getRepositoryService()
                                .createDeployment()
                                .addModelInstance(
                                        "assign.bpmn",
                                        Bpmn.createExecutableProcess("assign")
                                                .operatonHistoryTimeToLive(1)
                                                .startEvent()
                                                .userTask("work")
                                                .operatonAssignee("${flag('assignee', 'nobody')}")
                                                .endEvent()
                                                .done())
                                .deploy();
                        String id = engine.getRuntimeService()
                                .startProcessInstanceByKey("assign")
                                .getId();
                        assertThat(engine.getTaskService()
                                        .createTaskQuery()
                                        .processInstanceId(id)
                                        .singleResult()
                                        .getAssignee())
                                .isEqualTo("alice");
                    } finally {
                        engine.close();
                    }
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class ProviderConfiguration {

        static final FeatureProvider PROVIDER = new InMemoryProvider(Map.of(
                "assignee",
                Flag.<String>builder().variant("v", "alice").defaultVariant("v").build()));

        @Bean
        FeatureProvider featureProvider() {
            return PROVIDER;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TwoProvidersConfiguration {

        @Bean
        FeatureProvider firstProvider() {
            return new InMemoryProvider(Map.of());
        }

        @Bean
        FeatureProvider secondProvider() {
            return new InMemoryProvider(Map.of());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class PrimaryProviderConfiguration {

        static final FeatureProvider PRIMARY = new InMemoryProvider(Map.of());

        @Bean
        @Primary
        FeatureProvider primaryProvider() {
            return PRIMARY;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final FeatureFlagsPlugin PLUGIN = new FeatureFlagsPlugin();

        @Bean
        FeatureFlagsPlugin featureFlagsPlugin() {
            return PLUGIN;
        }
    }
}
