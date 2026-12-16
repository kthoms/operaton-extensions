/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import java.util.Map;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the DynamoDB plugin pointing at
 * LocalStack, see {@code operaton.cfg.xml}.
 */
abstract class AbstractDynamoDbEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static {
        LocalStackSupport.ensureStarted();
    }

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("dynamodb-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    /** Whether the instance passed through the end event with the given id. */
    static boolean ended(ProcessInstance instance, String endEventId) {
        return engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId(endEventId)
                        .count()
                == 1;
    }

    static Map<String, AttributeValue> rawItem(String table, String shipmentId) {
        try (DynamoDbClient admin = LocalStackSupport.admin()) {
            var response = admin.getItem(b -> b.tableName(table)
                    .consistentRead(true)
                    .key(Map.of(
                            "shipmentId", AttributeValue.builder().s(shipmentId).build())));
            return response.hasItem() ? response.item() : null;
        }
    }
}
