/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A text exactly at the string-variable-limit is stored as a plain string (an engine without Spin JSON): the id the
 * service assigns, and a received body.
 */
class StringVariableLimitAtLimitTest {

    static final int ID_LENGTH = probe();

    static int probe() {
        var client = AzuriteSupport.admin(AzuriteSupport.newQueue());
        return client.sendMessage("probe").getMessageId().length();
    }

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN, false);

    static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(ID_LENGTH);
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void theIdAtTheLimitIsStored() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate",
                        Variables.putValue("queue", queue)
                                .putValue("message", "x")
                                .putValue("deliveryMode", "IMMEDIATE"))
                .getId();
        Object stored = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(id)
                .variableName("queueMessageId")
                .singleResult()
                .getValue();
        assertThat(stored).isInstanceOf(String.class);
        assertThat((String) stored).hasSize(ID_LENGTH);
    }

    @Test
    @Deployment(resources = "bpmn/receive-delegate.bpmn")
    void anEmptyReceiveFitsButAReceivedMessageDoesNotAndIsGivenBack() {
        String queue = AzuriteSupport.newQueue();
        var admin = AzuriteSupport.admin(queue);
        String empty = engine.getRuntimeService()
                .startProcessInstanceByKey("receive-delegate", Variables.putValue("queue", queue))
                .getId();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(empty)
                        .variableName("queueMessages")
                        .singleResult()
                        .getValue())
                .isEqualTo("[]");

        admin.sendMessage("c".repeat(5));
        // the Messages array (JSON) is longer than the limit and the engine has no Spin: the step fails, naming the
        // limit
        // but not the body, and the message is visible again at once
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey("receive-delegate", Variables.putValue("queue", queue)))
                .hasMessageContaining("string-variable-limit")
                .hasMessageNotContaining("ccccc");
        assertThat(admin.receiveMessages(5).stream().count()).isEqualTo(1);
    }
}
