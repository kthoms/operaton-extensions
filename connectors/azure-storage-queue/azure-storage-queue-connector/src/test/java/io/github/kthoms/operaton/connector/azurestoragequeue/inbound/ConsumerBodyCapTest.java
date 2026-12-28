/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzuriteSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.EngineSupport;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The connection's max-body-bytes on the inbound side: at the cap passes, one byte above is poison. */
class ConsumerBodyCapTest {

    static final int CAP = 40;
    static final String QUEUE = AzuriteSupport.newQueue();
    static final String POISON = AzuriteSupport.newQueue();

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    static AzureStorageQueueConnectorPlugin plugin() {
        QueueConnectionConfig config = AzuriteSupport.config();
        config.setMaxBodyBytes(CAP);
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
        plugin.setConnections(Map.of("azure", config));
        plugin.setSubscriptions(List.of(InboundSubscription.builder("capped")
                .queue(QUEUE)
                .startProcess("wait-task")
                .businessKey("$.k")
                .poisonQueue(POISON)
                .pollInterval(Duration.ofMillis(100))
                .build()));
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private static String body(String key, int length) {
        String json = "{\"k\":\"" + key + "\",\"p\":\"\"}";
        return json.replace("\"p\":\"\"", "\"p\":\"" + "x".repeat(length - json.length()) + "\"");
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aBodyAtTheCapIsHandledAndOneByteAboveIsPoison() {
        // written with a client that does not know the connection's cap
        AzuriteSupport.admin(QUEUE).sendMessage(body("cap-ok", CAP));
        AzuriteSupport.admin(QUEUE).sendMessage(body("cap-over", CAP + 1));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("cap-ok")
                                .count()
                        == 1);
        await().atMost(Duration.ofSeconds(30))
                .until(() -> AzuriteSupport.admin(POISON).peekMessages(32, null, null).stream()
                                .count()
                        == 1);
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("cap-over")
                        .count())
                .isZero();
    }
}
