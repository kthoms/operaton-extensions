/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A message the receive connector cannot read fails the step and is made visible again at once. */
class ReceiveConnectorFailureTest {

    static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureStorageQueueConnectorPlugin plugin() {
        AzuriteSupport.ensureStarted();
        QueueConnectionConfig small = AzuriteSupport.config();
        small.setMaxBodyBytes(10);
        QueueConnectionConfig base64 = AzuriteSupport.config();
        base64.setMessageEncoding(QueueConnectionConfig.MessageEncoding.BASE64);
        AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
        plugin.setConnections(Map.of("small", small, "b64", base64));
        plugin.setDefaultConnection("small");
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/receive-connector.bpmn")
    void aMessageOverMaxBodyBytesFailsTheStepAndComesBackAtOnce() {
        String queue = AzuriteSupport.newQueue();
        String body = "x".repeat(11);
        AzuriteSupport.admin(queue).sendMessage(body);
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "receive-connector",
                                Variables.putValue("queue", queue).putValue("connection", "small")))
                .hasStackTraceContaining("max-body-bytes")
                .satisfies(e -> assertThat(stack(e)).doesNotContain(body));
        // received with a 30 second visibility timeout and released: visible again now, with its delivery counted
        var visible = AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                .toList();
        assertThat(visible).hasSize(1);
        assertThat(visible.get(0).getDequeueCount()).isEqualTo(1L);
    }

    @Test
    @Deployment(resources = "bpmn/receive-connector.bpmn")
    void aMessageThatIsNotValidBase64FailsTheStepAndComesBackAtOnce() {
        String queue = AzuriteSupport.newQueue();
        AzuriteSupport.admin(queue).sendMessage("not base64 !!! SECRET-TEXT");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "receive-connector",
                                Variables.putValue("queue", queue).putValue("connection", "b64")))
                .satisfies(e -> assertThat(stack(e)).doesNotContain("SECRET-TEXT"))
                .hasStackTraceContaining("cannot be read");
        assertThat(AzuriteSupport.admin(queue).peekMessages(32, null, null).stream()
                        .count())
                .isEqualTo(1);
    }

    private static String stack(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString();
    }
}
