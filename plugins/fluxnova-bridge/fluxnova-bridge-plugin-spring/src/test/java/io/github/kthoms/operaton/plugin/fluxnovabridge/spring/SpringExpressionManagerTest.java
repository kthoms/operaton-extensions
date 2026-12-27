/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.spring.SpringExpressionManager;
import org.finos.fluxnova.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;

/**
 * Fluxnova 7's {@code SpringExpressionManager} over Operaton's: the manager an extension hands to
 * {@code ProcessEngineConfigurationImpl#setExpressionManager} (bpmn-driven-testing's {@code SpringConfiguration} does)
 * is the engine's, and it resolves the beans of its application context.
 */
class SpringExpressionManagerTest {

    /** A bean the engine reaches only through the expression manager of the context. */
    public static final class Checker {
        public boolean pass() {
            return true;
        }
    }

    /** A public holder: the expression language invokes the function reflectively from another package. */
    public static final class Functions {
        public static int twice(int value) {
            return 2 * value;
        }
    }

    @Test
    void itIsAnAdapterOverOperatonsSpringExpressionManager() {
        GenericApplicationContext context = new GenericApplicationContext();
        context.refresh();

        SpringExpressionManager manager = new SpringExpressionManager(context);

        assertThat(manager).isInstanceOf(Adapter.class);
        assertThat(manager.unwrap()).isInstanceOf(org.operaton.bpm.engine.spring.SpringExpressionManager.class);
        assertThat(Bridge.toOperaton(manager, org.operaton.bpm.engine.impl.el.ExpressionManager.class))
                .isSameAs(manager.unwrap());
    }

    @Test
    void addFunctionRegistersWithOperatonsManager() throws Exception {
        GenericApplicationContext context = new GenericApplicationContext();
        context.refresh();
        SpringExpressionManager manager = new SpringExpressionManager(context);

        manager.addFunction("twice", Functions.class.getDeclaredMethod("twice", int.class));

        jakarta.el.ValueExpression expression = manager.unwrap().createValueExpression("${twice(21)}");
        Object value = expression.getValue(
                manager.unwrap().getElContext((org.operaton.bpm.engine.delegate.VariableScope) null));
        assertThat(value).isEqualTo(42);
    }

    @Test
    void theConfigurationHandsItToTheEngine() {
        GenericApplicationContext context = new GenericApplicationContext();
        context.refresh();
        SpringExpressionManager manager = new SpringExpressionManager(context);
        SpringProcessEngineConfiguration configuration = new SpringProcessEngineConfiguration();

        configuration.setExpressionManager(manager);

        assertThat(ProcessEngineConfigurationImpl.operatonOf(configuration).getExpressionManager())
                .isSameAs(manager.unwrap());
        assertThat(configuration.getExpressionManager()).isSameAs(manager);
    }

    @Test
    void theEngineEvaluatesBeanExpressionsThroughIt() {
        GenericApplicationContext context = new GenericApplicationContext();
        context.registerBean("checker", Checker.class, Checker::new);
        context.refresh();
        javax.sql.DataSource dataSource = new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                new org.h2.Driver(), "jdbc:h2:mem:cb-spring-expression;DB_CLOSE_DELAY=1000", "sa", "");
        SpringProcessEngineConfiguration configuration = new SpringProcessEngineConfiguration();
        configuration.setProcessEngineName("cb-spring-expression");
        configuration.setDataSource(dataSource);
        configuration.setTransactionManager(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setApplicationContext(context);
        SpringExpressionManager manager = new SpringExpressionManager(context);
        configuration.setExpressionManager(manager);

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            // as in Fluxnova 7: the very object that was set, not a view of the engine's manager
            assertThat(configuration.getExpressionManager()).isSameAs(manager);
            engine.getRepositoryService()
                    .createDeployment()
                    .addString("bean.bpmn", BEAN_PROCESS)
                    .deploy();

            org.finos.fluxnova.bpm.engine.runtime.ProcessInstance pi =
                    engine.getRuntimeService().startProcessInstanceByKey("bean");

            // the flow's condition ${checker.pass()} resolved the bean: the instance reached the user task
            assertThat(engine.getTaskService()
                            .createTaskQuery()
                            .processInstanceId(pi.getId())
                            .singleResult()
                            .getTaskDefinitionKey())
                    .isEqualTo("Passed");
        } finally {
            engine.close();
        }
    }

    @Test
    void aMissingContextFailsLikeOperatonsManager() {
        assertThatThrownBy(() -> new SpringExpressionManager(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("applicationContext");
    }

    private static final String BEAN_PROCESS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                xmlns:fluxnova="http://fluxnova.org/schema/1.0/bpmn" targetNamespace="test">
              <bpmn:process id="bean" isExecutable="true" fluxnova:historyTimeToLive="1">
                <bpmn:startEvent id="Start"/>
                <bpmn:exclusiveGateway id="Gateway" default="Other"/>
                <bpmn:userTask id="Passed"/>
                <bpmn:userTask id="Failed"/>
                <bpmn:sequenceFlow id="F1" sourceRef="Start" targetRef="Gateway"/>
                <bpmn:sequenceFlow id="Check" sourceRef="Gateway" targetRef="Passed">
                  <bpmn:conditionExpression xsi:type="bpmn:tFormalExpression">${checker.pass()}</bpmn:conditionExpression>
                </bpmn:sequenceFlow>
                <bpmn:sequenceFlow id="Other" sourceRef="Gateway" targetRef="Failed"/>
              </bpmn:process>
            </bpmn:definitions>
            """;
}
