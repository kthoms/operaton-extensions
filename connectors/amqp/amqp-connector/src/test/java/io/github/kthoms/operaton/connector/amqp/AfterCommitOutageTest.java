/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpDeliveryException;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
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
 * A broker that accepts connections and never answers the AMQP handshake (every publish takes about ten seconds to
 * fail) with the {@code THROW} mode: the committing thread never waits for it, a publish that fails on a sender thread
 * is only logged, and only a message that cannot be queued is thrown to the caller of the committed command.
 */
@Deployment(resources = "bpmn/publish-connector.bpmn")
class AfterCommitOutageTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> HANDLER_THREW = new CopyOnWriteArrayList<>();
    static final HangingEndpoint HANGING = new HangingEndpoint();

    static final AmqpConnectorPlugin PLUGIN = stalled();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
        HANGING.close();
    }

    private static AmqpConnectorPlugin stalled() {
        AmqpConnectorPlugin plugin = new AmqpConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main")
                        .host("localhost")
                        .port(HANGING.port())
                        .connectionTimeout(Duration.ofSeconds(1))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        DeliveryFailureHandler throwing = DeliveryFailureMode.THROW.handler();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, AmqpDeliveryException failure) {
                FAILED.add(message.routingKey());
                try {
                    throwing.onFailure(message, failure);
                } catch (RuntimeException e) {
                    HANDLER_THREW.add(message.routingKey());
                    throw e;
                }
            }

            @Override
            public void onRejected(OutboundMessage message, AmqpDeliveryException failure) {
                REJECTED.add(message.routingKey());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }

    private static void start(RuntimeService runtime, String routingKey) {
        runtime.startProcessInstanceByKey(
                "publish-connector",
                routingKey,
                Variables.putValue("exchange", "")
                        .putValue("routingKey", routingKey)
                        .putValue("payload", "x"));
    }

    @Test
    void theCommittingThreadDoesNotWaitForTheBrokerAndASenderThreadFailureNeverFailsTheCommand() {
        RuntimeService runtime = engine.getRuntimeService();
        long begin = System.nanoTime();

        start(runtime, "down-one");

        // the publish needs about 10 s to fail; the command that committed it returned long before
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(3));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("down-one")
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(120)).until(() -> FAILED.contains("down-one"));
        // THROW did not make the failed publish throw on its thread: nobody is waiting for it
        assertThat(HANDLER_THREW).isEmpty();
        assertThat(REJECTED).isEmpty();
    }

    @Test
    void aMessageThatCannotBeQueuedIsThrownToTheCallerAlthoughTheProcessCommitted() {
        RuntimeService runtime = engine.getRuntimeService();

        // one thread, a queue of one: the first message is being sent, the second waits, the third does not fit
        // the sender thread may still be finishing the message of the other test, so full-1 may sit in the queue for
        // a moment: wait until the sender took it (it opens a connection to the stalled endpoint) before the next one,
        // or the queue of one rejects full-2 and the failure is thrown where the test expects none
        int connectionsBefore = HANGING.accepted();
        start(runtime, "full-1");
        await().atMost(Duration.ofSeconds(10)).until(() -> HANGING.accepted() > connectionsBefore);
        start(runtime, "full-2");
        assertThatThrownBy(() -> start(runtime, "full-3"))
                .isInstanceOf(AmqpDeliveryException.class)
                .hasMessageContaining("routing key 'full-3'")
                .hasMessageContaining("queue is full or closed");

        assertThat(REJECTED).containsExactly("full-3");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("full-3")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(180)).until(() -> FAILED.containsAll(List.of("full-1", "full-2")));
        assertThat(FAILED).doesNotContain("full-3");
        assertThat(HANDLER_THREW).isEmpty();
    }
}
