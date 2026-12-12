/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.awssqssns.outbound.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Three messages in one transaction, {@code THROW}, a queue of one that is already taken by an earlier send: the engine
 * stops firing the listeners of a transaction at the first that throws, so every message must be handled before the
 * first failure is thrown. One message is queued, two are rejected and both reported; nothing is dropped silently.
 */
@Deployment(resources = {"bpmn/sqs-send.bpmn", "bpmn/sqs-send-three.bpmn"})
class AfterCommitBatchTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();

    static final AwsSqsSnsConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        HANGING.close();
    }

    private static String queue(String name) {
        return HANGING.url() + "/000000000000/" + name;
    }

    private static AwsSqsSnsConnectorPlugin stalled() {
        AwsConnectionConfig config = new AwsConnectionConfig();
        config.setEndpoint(HANGING.url());
        config.setRegion("us-east-1");
        config.setAccessKey("test");
        config.setSecretKey("test");
        config.setConnectTimeout(Duration.ofSeconds(1));
        config.setSocketTimeout(Duration.ofSeconds(2));
        AwsSqsSnsConnectorPlugin plugin = new AwsSqsSnsConnectorPlugin();
        plugin.setConnections(Map.of("aws", config));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        DeliveryFailureHandler throwing = DeliveryFailureMode.THROW.handler();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, AwsDeliveryException failure) {
                FAILED.add(message.destination());
                throwing.onFailure(message, failure);
            }

            @Override
            public void onRejected(OutboundMessage message, AwsDeliveryException failure) {
                REJECTED.add(message.destination());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }

    @Test
    void everyMessageOfATransactionIsHandledBeforeTheFirstFailureIsThrown() {
        RuntimeService runtime = engine.getRuntimeService();
        // the only sender thread is busy for seconds with this one
        runtime.startProcessInstanceByKey(
                "sqs-send", "busy", Variables.putValue("queue", queue("busy")).putValue("payload", "x"));
        await().atMost(Duration.ofSeconds(10)).until(() -> HANGING.accepted() > 0);

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "sqs-send-three",
                        "batch",
                        Variables.putValue("queue1", queue("b-1"))
                                .putValue("body1", "x")
                                .putValue("queue2", queue("b-2"))
                                .putValue("body2", "x")
                                .putValue("queue3", queue("b-3"))
                                .putValue("body3", "x")))
                .isInstanceOf(AwsDeliveryException.class)
                .hasMessageContaining("b-2")
                .hasMessageContaining("queue is full or closed")
                .satisfies(e -> assertThat(e.getSuppressed())
                        .singleElement()
                        .satisfies(s -> assertThat(s).hasMessageContaining("b-3")));

        assertThat(REJECTED).containsExactly(queue("b-2"), queue("b-3"));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("batch")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        // the message that fitted is still sent
        await().atMost(Duration.ofSeconds(120)).until(() -> FAILED.containsAll(List.of(queue("busy"), queue("b-1"))));
        assertThat(FAILED).doesNotContain(queue("b-2"), queue("b-3"));
    }
}
