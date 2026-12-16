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
package io.github.kthoms.operaton.plugin.idempotentstart.spring;

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.DuplicateProcessInstanceException;
import io.github.kthoms.operaton.plugin.idempotentstart.ExistingProcessInstance;
import io.github.kthoms.operaton.plugin.idempotentstart.IdempotentStartPlugin;
import io.github.kthoms.operaton.plugin.idempotentstart.StartRule;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class IdempotentStartAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.plugin.idempotent-start.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IdempotentStartAutoConfiguration.class));

    @Test
    void registersThePluginWithoutRulesByDefault() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(IdempotentStartPlugin.class);
            assertThat(ctx.getBean(IdempotentStartPlugin.class).getRules()).isEmpty();
        });
    }

    @Test
    void bindsTheRulesInOrder() {
        runner.withPropertyValues(
                        PREFIX + "rules[0].pattern=order-intake",
                        PREFIX + "rules[0].mode=reject",
                        PREFIX + "rules[0].finished-window=PT24H",
                        PREFIX + "rules[1].pattern=invoice-*",
                        PREFIX + "rules[1].mode=return-existing")
                .run(ctx -> assertThat(ctx.getBean(IdempotentStartPlugin.class).getRules())
                        .containsExactly(
                                new StartRule("order-intake", REJECT, Duration.ofHours(24)),
                                StartRule.of("invoice-*", RETURN_EXISTING)));
    }

    @Test
    void anInvalidRuleFailsTheContextWithItsIndex() {
        runner.withPropertyValues(
                        PREFIX + "rules[0].pattern=order",
                        PREFIX + "rules[0].mode=reject",
                        PREFIX + "rules[1].pattern=invoice")
                .run(ctx -> assertThat(ctx)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "rules[1] is invalid: the rule for 'invoice' needs a mode"));
        runner.withPropertyValues(
                        PREFIX + "rules[0].pattern=order",
                        PREFIX + "rules[0].mode=reject",
                        PREFIX + "rules[0].finished-window=-PT1H")
                .run(ctx -> assertThat(ctx)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("must be a positive duration"));
        runner.withPropertyValues(PREFIX + "rules[0].pattern=order", PREFIX + "rules[0].mode=sometimes")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void theEnginePicksUpTheConfiguredPlugin() {
        runner.withPropertyValues(
                        PREFIX + "rules[0].pattern=order-*",
                        PREFIX + "rules[0].mode=reject",
                        PREFIX + "rules[1].pattern=invoice",
                        PREFIX + "rules[1].mode=return-existing",
                        PREFIX + "create-table=true")
                .run(ctx -> {
                    ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                            ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("starter-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.getProcessEnginePlugins().add(ctx.getBean(IdempotentStartPlugin.class));

                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        for (String key : new String[] {"order-intake", "invoice"}) {
                            engine.getRepositoryService()
                                    .createDeployment()
                                    .addModelInstance(
                                            key + ".bpmn",
                                            Bpmn.createExecutableProcess(key)
                                                    .operatonHistoryTimeToLive(1)
                                                    .startEvent()
                                                    .userTask()
                                                    .endEvent()
                                                    .done())
                                    .deploy();
                        }
                        RuntimeService runtime = engine.getRuntimeService();
                        runtime.startProcessInstanceByKey("order-intake", "1");
                        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("order-intake", "1"))
                                .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
                        String invoice = runtime.startProcessInstanceByKey("invoice", "1")
                                .getId();
                        assertThat(runtime.startProcessInstanceByKey("invoice", "1"))
                                .isInstanceOf(ExistingProcessInstance.class)
                                .extracting(i -> i.getId())
                                .isEqualTo(invoice);
                    } finally {
                        engine.close();
                    }
                });
    }

    @Test
    void allowUntrackedKeyChangesLetsAnEngineWithoutHistoryStart() {
        runner.withPropertyValues(
                        PREFIX + "rules[0].pattern=order",
                        PREFIX + "rules[0].mode=reject",
                        PREFIX + "allow-untracked-key-changes=true")
                .run(ctx -> {
                    ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                            ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("starter-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.setHistory("none");
                    configuration.getProcessEnginePlugins().add(ctx.getBean(IdempotentStartPlugin.class));
                    configuration.buildProcessEngine().close();
                });
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(IdempotentStartPlugin.class));
    }

    @Test
    void backsOffForAnApplicationDefinedPlugin() {
        runner.withBean("myPlugin", IdempotentStartPlugin.class, IdempotentStartPlugin::new)
                .run(ctx -> assertThat(ctx)
                        .hasSingleBean(IdempotentStartPlugin.class)
                        .hasBean("myPlugin"));
    }
}
