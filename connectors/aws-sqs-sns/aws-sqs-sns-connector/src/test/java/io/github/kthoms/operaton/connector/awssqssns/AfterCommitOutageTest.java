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
 * An AWS endpoint that accepts connections and never answers (every send takes seconds to fail) with the {@code THROW}
 * mode: the committing thread never waits for it, a send that fails on a sender thread is only logged, and only a
 * message that cannot be queued is thrown to the caller of the committed command.
 */
@Deployment(resources = "bpmn/sqs-send.bpmn")
class AfterCommitOutageTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> HANDLER_THREW = new CopyOnWriteArrayList<>();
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
                try {
                    throwing.onFailure(message, failure);
                } catch (RuntimeException e) {
                    HANDLER_THREW.add(message.destination());
                    throw e;
                }
            }

            @Override
            public void onRejected(OutboundMessage message, AwsDeliveryException failure) {
                REJECTED.add(message.destination());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }

    private static void start(RuntimeService runtime, String name) {
        runtime.startProcessInstanceByKey(
                "sqs-send", name, Variables.putValue("queue", queue(name)).putValue("payload", "x"));
    }

    @Test
    void theCommittingThreadDoesNotWaitForAwsAndASenderThreadFailureNeverFailsTheCommand() {
        RuntimeService runtime = engine.getRuntimeService();
        long begin = System.nanoTime();

        start(runtime, "down-one");

        // the send needs at least 2 s (the socket timeout) to fail; the command that committed it returned before
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofMillis(1500));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("down-one")
                        .finished()
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(120)).until(() -> FAILED.contains(queue("down-one")));
        // THROW did not make the failed send throw on its thread: nobody is waiting for it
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
                .isInstanceOf(AwsDeliveryException.class)
                .hasMessageContaining("full-3")
                .hasMessageContaining("queue is full or closed");

        assertThat(REJECTED).containsExactly(queue("full-3"));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey("full-3")
                        .finished()
                        .count())
                .as("the process state is committed although the call threw")
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(180))
                .until(() -> FAILED.containsAll(List.of(queue("full-1"), queue("full-2"))));
        assertThat(FAILED).doesNotContain(queue("full-3"));
        assertThat(HANDLER_THREW).isEmpty();
    }
}
