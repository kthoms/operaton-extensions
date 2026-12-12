/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.awssqssns.outbound.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** An AWS endpoint that cannot be reached: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final String URL = "http://localhost:1/000000000000/lost";

    static final AwsSqsSnsConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static AwsSqsSnsConnectorPlugin unreachable() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint("http://localhost:1");
        config.setRegion("us-east-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        config.setConnectTimeout(Duration.ofMillis(500));
        AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin();
        plugin.setConnections(Map.of("aws", config));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED.add(message.destination()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/sqs-send.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "sqs-send", Variables.putValue("queue", URL).putValue("payload", "x"));

        // the send runs on the sender threads: the command returned before it failed
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(FAILED).containsExactly(URL));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void immediateSendReportsTheFailure() {
        OutboundMessage message =
                new OutboundMessage(OutboundMessage.Service.SQS, URL, "x", null, Map.of(), null, null, null);

        assertThatThrownBy(() -> PLUGIN.getRegistry()
                        .sender()
                        .sendNow(PLUGIN.getRegistry().connection("aws"), message))
                .isInstanceOf(AwsDeliveryException.class)
                .hasMessageContaining(URL)
                .hasMessageNotContaining("secret");
    }

    @Test
    void throwModeThrowsOnlyForAMessageThatCannotBeQueued() {
        OutboundMessage message =
                new OutboundMessage(OutboundMessage.Service.SQS, URL, "x", null, Map.of(), null, null, null);
        AwsDeliveryException failure = new AwsDeliveryException("x", null);

        assertThatThrownBy(() -> DeliveryFailureMode.THROW.handler().onRejected(message, failure))
                .isSameAs(failure);
        // a failed send on a sender thread is only logged: nobody is waiting for it
        DeliveryFailureMode.THROW.handler().onFailure(message, failure);
        DeliveryFailureMode.LOG.handler().onRejected(message, failure);
    }
}
