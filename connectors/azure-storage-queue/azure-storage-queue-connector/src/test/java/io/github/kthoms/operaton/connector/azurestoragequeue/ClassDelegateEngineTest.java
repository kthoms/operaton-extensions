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

/** The receive and delete delegates referenced as {@code operaton:class}, without a bean: the registry comes from the engine. */
class ClassDelegateEngineTest {

    static final AzureStorageQueueConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static Object variable(String processInstanceId, String name) {
        var variable = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .variableName(name)
                .singleResult();
        return variable == null ? null : variable.getValue();
    }

    @Test
    @Deployment(resources = {"bpmn/receive-class-delegate.bpmn", "bpmn/delete-class-delegate.bpmn"})
    void receiveAndDeleteWorkAsClassesWithoutABean() {
        String queue = AzuriteSupport.newQueue();
        AzuriteSupport.admin(queue).sendMessage("by class");
        String received = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-class-delegate", Variables.putValue("queue", queue))
                .getId();
        assertThat(variable(received, "queueCount")).isEqualTo(1L);
        assertThat(variable(received, "queueBody")).isEqualTo("by class");
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "delete-class-delegate",
                        Variables.putValue("queue", queue)
                                .putValue("messageId", variable(received, "queueMessageId"))
                                .putValue("popReceipt", variable(received, "queuePopReceipt")));
        assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                        .count())
                .isZero();
    }
}
