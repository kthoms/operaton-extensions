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
package io.github.kthoms.operaton.connector.camel.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.camel.CamelSendDelegate;
import io.github.kthoms.operaton.connector.camel.CamelSender;
import io.github.kthoms.operaton.connector.camel.CamelService;
import io.github.kthoms.operaton.connector.camel.OperatonBpmComponent;
import java.util.Map;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.spring.boot.CamelAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The starter on a real engine (H2) and a real Camel context started by Camel's own Spring Boot starter. */
class CamelConnectorAutoConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    static class EngineAndRoutes {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setJdbcUrl("jdbc:h2:mem:camel-starter-test;DB_CLOSE_DELAY=1000");
            configuration.setJobExecutorActivate(false);
            configuration.setDatabaseSchemaUpdate("true");
            configuration.setHistoryTimeToLive("P1D");
            return configuration.buildProcessEngine();
        }

        @Bean
        RouteBuilder routes() {
            return new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:start").to("operaton-bpm:start?processDefinitionKey=starter-test");
                }
            };
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(
                    AutoConfigurations.of(CamelAutoConfiguration.class, CamelConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineAndRoutes.class)
            .withPropertyValues("camel.springboot.name=starter-test");

    @Test
    void registersTheComponentTheSenderAndTheBeansForServiceTasks() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean("operaton-bpm")).isInstanceOf(OperatonBpmComponent.class);
            assertThat(context).hasSingleBean(CamelSender.class);
            assertThat(context.getBean("camel")).isInstanceOf(CamelService.class);
            assertThat(context.getBean("camelSend")).isInstanceOf(CamelSendDelegate.class);
            // Camel resolves the component from the registry, not from service discovery
            assertThat(context.getBean(CamelContext.class).getComponent("operaton-bpm"))
                    .isSameAs(context.getBean("operaton-bpm"));
        });
    }

    @Test
    void bindsTheStringVariableLimitWithDefault2000() {
        runner.run(context -> assertThat(context.getBean("operaton-bpm", OperatonBpmComponent.class)
                        .getStringVariableLimit())
                .isEqualTo(2000));
        runner.withPropertyValues("operaton.extensions.connector.camel.string-variable-limit=4000")
                .run(context -> assertThat(context.getBean("operaton-bpm", OperatonBpmComponent.class)
                                .getStringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues("operaton.extensions.connector.camel.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void aRouteStartsAProcess() {
        runner.run(context -> {
            ProcessEngine engine = context.getBean(ProcessEngine.class);
            engine.getRepositoryService()
                    .createDeployment()
                    .addString("starter-test.bpmn", """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                                         xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                                         targetNamespace="http://operaton.org/extensions/test">
                              <process id="starter-test" isExecutable="true" operaton:historyTimeToLive="1">
                                <startEvent id="start"/>
                                <sequenceFlow id="f1" sourceRef="start" targetRef="wait"/>
                                <receiveTask id="wait"/>
                                <sequenceFlow id="f2" sourceRef="wait" targetRef="end"/>
                                <endEvent id="end"/>
                              </process>
                            </definitions>
                            """)
                    .deploy();

            ProducerTemplate template = context.getBean(CamelContext.class).createProducerTemplate();
            Object id = template.requestBody("direct:start", Map.of("order", "o-1"));

            ProcessInstance instance =
                    engine.getRuntimeService().createProcessInstanceQuery().singleResult();
            assertThat(id).isEqualTo(instance.getId());
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "order"))
                    .isEqualTo("o-1");
        });
    }

    @Test
    void theSenderSendsToInJvmRoutesOnlyUnlessTheAllowedSchemesAreConfigured() {
        runner.run(context -> assertThat(context.getBean(CamelSender.class).allowedSchemes())
                .containsExactlyInAnyOrder("direct", "direct-vm", "seda"));
        runner.withPropertyValues("operaton.extensions.connector.camel.allowed-schemes=direct,SEDA, mock")
                .run(context -> assertThat(context.getBean(CamelSender.class).allowedSchemes())
                        .containsExactlyInAnyOrder("direct", "seda", "mock"));
    }

    @Test
    void anEmptyAllowedSchemesListFailsTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.camel.allowed-schemes=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("At least one endpoint scheme must be allowed");
                });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues("operaton.extensions.connector.camel.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(CamelSender.class);
                    assertThat(context).doesNotHaveBean("camel");
                    assertThat(context).doesNotHaveBean("operaton-bpm");
                });
    }

    @Test
    void anApplicationBeanWinsOverTheDefaults() {
        runner.withBean("camel", String.class, () -> "mine").run(context -> {
            assertThat(context.getBean("camel")).isEqualTo("mine");
            assertThat(context).hasBean("camelSend");
        });
    }
}
