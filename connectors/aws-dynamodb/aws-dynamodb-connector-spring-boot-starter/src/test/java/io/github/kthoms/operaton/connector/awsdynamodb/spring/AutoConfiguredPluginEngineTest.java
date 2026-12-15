/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.spring;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorPlugin;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The auto-configured plugin serves a connector call in a real engine: the call reaches the configured connection. */
class AutoConfiguredPluginEngineTest {

    private static final String PROCESS = """
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL" \
            xmlns:operaton="http://operaton.org/schema/1.0/bpmn" targetNamespace="test">
              <bpmn:process id="get" isExecutable="true" operaton:historyTimeToLive="P1D">
                <bpmn:startEvent id="start"/>
                <bpmn:serviceTask id="readItem" name="get">
                  <bpmn:extensionElements>
                    <operaton:connector>
                      <operaton:inputOutput>
                        <operaton:inputParameter name="connection">shipments</operaton:inputParameter>
                        <operaton:inputParameter name="table">t</operaton:inputParameter>
                      </operaton:inputOutput>
                      <operaton:connectorId>aws-dynamodb-get</operaton:connectorId>
                    </operaton:connector>
                  </bpmn:extensionElements>
                </bpmn:serviceTask>
                <bpmn:sequenceFlow id="f0" sourceRef="start" targetRef="readItem"/>
                <bpmn:sequenceFlow id="f1" sourceRef="readItem" targetRef="end"/>
                <bpmn:endEvent id="end"/>
              </bpmn:process>
            </bpmn:definitions>
            """;

    @Test
    void theConnectorFindsTheConnectionsOfTheAutoConfiguredPlugin() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DynamoDbConnectorAutoConfiguration.class))
                .withPropertyValues("operaton.extensions.connector.aws-dynamodb.connections.shipments.region=eu-west-1")
                .run(context -> {
                    StandaloneInMemProcessEngineConfiguration configuration =
                            new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("starter-engine");
                    configuration.setJdbcUrl("jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=1000");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
                    configuration.getProcessEnginePlugins().add(context.getBean(DynamoDbConnectorPlugin.class));
                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        engine.getRepositoryService()
                                .createDeployment()
                                .addString("get.bpmn", PROCESS)
                                .deploy();

                        // the connection 'shipments' exists (else: "Unknown DynamoDB connection"); the key is missing
                        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("get"))
                                .hasStackTraceContaining(
                                        "aws-dynamodb-get: parameter 'key' is required and must not be empty");
                    } finally {
                        engine.close();
                    }
                });
    }
}
