/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisConnectorPlugin;
import io.github.kthoms.operaton.connector.awskinesis.EngineSupport;
import io.github.kthoms.operaton.connector.awskinesis.LogCapture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The duplicate check of the start routes against an embedded engine: running instances are found without history. */
class MessageHandlerTest {

    static final AwsKinesisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static InboundSubscription subscription() {
        return InboundSubscription.builder("orders").stream("orders-stream")
                .startProcess("wait-task")
                .build();
    }

    private static MessageHandler handler() {
        return new MessageHandler(
                subscription(), engine.getRuntimeService(), engine.getHistoryService(), 2000, configuration());
    }

    private static ProcessEngineConfigurationImpl configuration() {
        return (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration();
    }

    private static InboundMessage record(String sequenceNumber) {
        return new InboundMessage(
                "orders-stream", "shardId-000000000000", sequenceNumber, "k", "{}", 2, null, new ObjectMapper());
    }

    private static long instances() {
        return engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("wait-task")
                .count();
    }

    private static long historicEventIds() {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .variableName(InboundSubscription.EVENT_ID_VARIABLE)
                .count();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aRunningInstanceIsFoundWithoutItsHistory() {
        MessageHandler handler = handler();
        handler.handle(record("1"));
        assertThat(instances()).isEqualTo(1);

        // the history tables hold nothing, as with the default DB history event handler switched off
        engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .variableName(InboundSubscription.EVENT_ID_VARIABLE)
                .list()
                .forEach(v -> engine.getHistoryService().deleteHistoricVariableInstance(v.getId()));
        assertThat(historicEventIds()).isZero();

        handler.handle(record("1"));

        assertThat(instances()).as("the redelivered record is a duplicate").isEqualTo(1);
        // a different record is not
        handler.handle(record("2"));
        assertThat(instances()).isEqualTo(2);
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aFinishedInstanceIsFoundThroughItsHistory() {
        MessageHandler handler = handler();
        handler.handle(record("7"));
        String id = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processDefinitionKey("wait-task")
                .singleResult()
                .getId();
        engine.getRuntimeService().deleteProcessInstance(id, "finished for the test");
        assertThat(instances()).isZero();

        handler.handle(record("7"));

        assertThat(instances())
                .as("the ended instance's history makes it a duplicate")
                .isZero();
    }

    @Test
    void aStartRouteWarnsWhenTheEngineKeepsNoVariableHistory() {
        ProcessEngineConfigurationImpl configuration = configuration();
        boolean before = configuration.isEnableDefaultDbHistoryEventHandler();
        try (LogCapture log = new LogCapture()) {
            handler().verifyEngine();
            assertThat(log.text()).doesNotContain("keeps no variable history");

            configuration.setEnableDefaultDbHistoryEventHandler(false);
            handler().verifyEngine();

            assertThat(log.text()).contains("keeps no variable history").contains("finds running instances only");
        } finally {
            configuration.setEnableDefaultDbHistoryEventHandler(before);
        }
    }

    @Test
    void aStartRouteWarnsAtHistoryLevelsWithoutVariableHistory() {
        ProcessEngineConfigurationImpl configuration = configuration();
        org.operaton.bpm.engine.impl.history.HistoryLevel before = configuration.getHistoryLevel();
        try (LogCapture log = new LogCapture()) {
            // audit records variables: no warning
            configuration.setHistoryLevel(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT);
            handler().verifyEngine();
            assertThat(log.text()).doesNotContain("keeps no variable history");

            // activity records process and activity instances only
            configuration.setHistoryLevel(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);
            handler().verifyEngine();
            assertThat(log.text()).contains("keeps no variable history");
        } finally {
            configuration.setHistoryLevel(before);
        }
    }
}
