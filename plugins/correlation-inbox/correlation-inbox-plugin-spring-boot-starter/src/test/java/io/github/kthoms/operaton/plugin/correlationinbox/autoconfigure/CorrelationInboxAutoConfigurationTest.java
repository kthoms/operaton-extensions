/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInbox;
import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInboxPlugin;
import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationRequest;
import io.github.kthoms.operaton.plugin.correlationinbox.InboxEntry;
import io.github.kthoms.operaton.plugin.correlationinbox.InboxQuery;
import io.github.kthoms.operaton.plugin.correlationinbox.InboxState;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class CorrelationInboxAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CorrelationInboxAutoConfiguration.class));

    @Configuration(proxyBeanMethods = false)
    static class Engine {
        @Bean
        ProcessEngine processEngine() {
            return mock(ProcessEngine.class);
        }
    }

    @Test
    void registersThePluginWithItsDefaults() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(CorrelationInboxPlugin.class);
            assertThat(ctx).doesNotHaveBean(CorrelationInbox.class);
        });
    }

    @Test
    void theEnginePicksUpTheConfiguredPluginAndTheInboxWorks() {
        runner.withPropertyValues(
                        "operaton.extensions.plugin.correlation-inbox.max-attempts=3",
                        "operaton.extensions.plugin.correlation-inbox.initial-delay=PT1S",
                        "operaton.extensions.plugin.correlation-inbox.max-delay=PT2S",
                        "operaton.extensions.plugin.correlation-inbox.backoff-multiplier=1.5",
                        "operaton.extensions.plugin.correlation-inbox.default-ttl=PT30M",
                        "operaton.extensions.plugin.correlation-inbox.job-retries=5",
                        "operaton.extensions.plugin.correlation-inbox.create-table=true")
                .run(ctx -> {
                    ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                            ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("starter-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.setHistory("none");
                    configuration.getProcessEnginePlugins().add(ctx.getBean(CorrelationInboxPlugin.class));

                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        InboxEntry entry = new CorrelationInbox(engine)
                                .submit(CorrelationRequest.message("m").build())
                                .entry();
                        // the properties reached the plugin: the default time to live applies to the entry
                        assertThat(entry.ttl()).isEqualTo(Duration.ofMinutes(30));
                        assertThat(entry.state()).isEqualTo(InboxState.PENDING);
                        assertThat(new CorrelationInbox(engine).count(InboxQuery.create()))
                                .isEqualTo(1);
                        assertThat(engine.getManagementService()
                                        .createJobQuery()
                                        .singleResult()
                                        .getRetries())
                                .isEqualTo(5);
                    } finally {
                        engine.close();
                    }
                });
    }

    private static ProcessEngine realEngine(boolean withPlugin) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("starter-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("none");
        if (withPlugin) {
            configuration.getProcessEnginePlugins().add(new CorrelationInboxPlugin());
        }
        return configuration.buildProcessEngine();
    }

    @Test
    void exposesTheInboxWhenAnEngineWithThePluginExists() {
        ProcessEngine engine = realEngine(true);
        try {
            runner.withBean(ProcessEngine.class, () -> engine)
                    .run(ctx -> assertThat(ctx).hasSingleBean(CorrelationInbox.class));
        } finally {
            engine.close();
        }
    }

    @Test
    void anEngineWithoutThePluginFailsLoudly() {
        ProcessEngine engine = realEngine(false);
        try {
            runner.withBean(ProcessEngine.class, () -> engine)
                    .run(ctx -> assertThat(ctx)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("has no CorrelationInboxPlugin"));
        } finally {
            engine.close();
        }
    }

    @Test
    void canBeDisabled() {
        runner.withUserConfiguration(Engine.class)
                .withPropertyValues("operaton.extensions.plugin.correlation-inbox.enabled=false")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(CorrelationInboxPlugin.class);
                    assertThat(ctx).doesNotHaveBean(CorrelationInbox.class);
                });
    }

    @Test
    void backsOffForAnApplicationDefinedPlugin() {
        runner.withBean("myPlugin", CorrelationInboxPlugin.class, CorrelationInboxPlugin::new)
                .run(ctx -> assertThat(ctx)
                        .hasSingleBean(CorrelationInboxPlugin.class)
                        .hasBean("myPlugin"));
    }
}
