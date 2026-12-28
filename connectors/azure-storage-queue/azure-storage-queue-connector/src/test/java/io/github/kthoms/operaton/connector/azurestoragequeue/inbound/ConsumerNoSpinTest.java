/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzuriteSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.EngineSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.LogCapture;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The string-variable-limit on the inbound side in an engine without Spin JSON: a value at the limit is stored, one
 * character above cannot be stored and its message is poison, without the payload in the log.
 */
class ConsumerNoSpinTest {

    static final int LIMIT = 50;
    static final String QUEUE = AzuriteSupport.newQueue();
    static final String POISON = AzuriteSupport.newQueue();

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN, false);

    private static AzureStorageQueueConnectorPlugin plugin() {
        AzureStorageQueueConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAutoStartConsumers(true);
        plugin.setStringVariableLimit(LIMIT);
        plugin.setSubscriptions(List.of(InboundSubscription.builder("limit")
                .queue(QUEUE)
                .startProcess("wait-task")
                .businessKey("$.k")
                .variable("data", "$.data")
                .poisonQueue(POISON)
                .pollInterval(Duration.ofMillis(100))
                .build()));
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aValueAtTheLimitIsStoredAndOneAboveIsPoisonWithoutItsPayloadInTheLog() {
        String atLimit = "a".repeat(LIMIT);
        String over = "SECRET-" + "b".repeat(LIMIT - 6);
        assertThat(over).hasSize(LIMIT + 1);
        try (LogCapture log = LogCapture.ofConnector()) {
            AzuriteSupport.admin(QUEUE).sendMessage("{\"k\":\"lim-ok\",\"data\":\"" + atLimit + "\"}");
            AzuriteSupport.admin(QUEUE).sendMessage("{\"k\":\"lim-over\",\"data\":\"" + over + "\"}");
            await().atMost(Duration.ofSeconds(30))
                    .until(() -> engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .processInstanceBusinessKey("lim-ok")
                                    .count()
                            == 1);
            await().atMost(Duration.ofSeconds(30))
                    .until(() -> AzuriteSupport.admin(POISON).peekMessages(32, null, null).stream()
                                    .count()
                            == 1);
            assertThat(log.has(Level.ERROR, "variable 'data' cannot be stored")).isTrue();
            assertThat(log.text()).doesNotContain(over).doesNotContain("SECRET-");
        }
        String id = engine.getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceBusinessKey("lim-ok")
                .singleResult()
                .getId();
        assertThat(engine.getRuntimeService().getVariable(id, "data")).isEqualTo(atLimit);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("lim-over")
                        .count())
                .isZero();
    }
}
