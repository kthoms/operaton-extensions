/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** With Spin JSON in the engine a text over the string-variable-limit is stored as a JSON object value. */
class StringVariableLimitSpinTest {

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN, true);

    static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(10);
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void aLongBodyBecomesAJsonObjectValueAndAShortOneStaysText() {
        String queue = AzuriteSupport.newQueue();
        AzuriteSupport.admin(queue).sendMessage("a body that is longer than ten");
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", Variables.putValue("queue", queue))
                .getId();
        var body = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(id)
                .variableName("queueBody")
                .singleResult();
        assertThat(body.getTypeName()).isEqualTo("object");
        assertThat(String.valueOf(body.getValue())).contains("a body that is longer than ten");

        AzuriteSupport.admin(queue).sendMessage("short");
        String second = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", Variables.putValue("queue", queue))
                .getId();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(second)
                        .variableName("queueDequeueCount")
                        .singleResult()
                        .getValue())
                .isEqualTo(1L);
    }
}
