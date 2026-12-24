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

/**
 * ERR-9: the service confirmed the message, so a failure to store its id (one character over the limit, no Spin JSON in
 * the engine) neither fails the step nor repeats the send; the variable stays unset.
 */
class StringVariableLimitOverLimitTest {

    static final int ID_LENGTH = StringVariableLimitAtLimitTest.probe();

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN, false);

    static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setStringVariableLimit(ID_LENGTH - 1);
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/send-delegate.bpmn")
    void anIdOverTheLimitIsLoggedAndLeftUnsetWhileTheMessageIsSentOnce() {
        String queue = AzuriteSupport.newQueue();
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-delegate",
                        Variables.putValue("queue", queue)
                                .putValue("message", "once")
                                .putValue("deliveryMode", "IMMEDIATE"))
                .getId();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getEndTime())
                .isNotNull();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("queueMessageId")
                        .count())
                .isZero();
        assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                        .count())
                .isEqualTo(1);
    }
}
