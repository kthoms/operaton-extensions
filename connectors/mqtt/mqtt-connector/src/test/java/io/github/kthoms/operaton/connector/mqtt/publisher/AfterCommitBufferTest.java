/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt.publisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker.Collector;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/** The buffer of after-commit messages: no leak, no silent drop, no report for a plain rollback. */
@Deployment(resources = "bpmn/buffer-scenario.bpmn")
class AfterCommitBufferTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setDeliveryFailureHandler((message, failure) -> {
            FAILED.add(message.topic() + " | " + failure.getMessage());
            if (message.topic().startsWith("settle-1")) {
                // an Error from the handler must not skip the report of the messages after it
                throw new AssertionError("an Error from the handler");
            }
        });
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
    }

    private Throwable run(String topic, boolean earlierListenerThrows, boolean fail) {
        BufferScenarioDelegate.plugin = PLUGIN;
        return catchThrowable(() -> engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "buffer-scenario",
                        Variables.putValue("topic", topic)
                                .putValue("earlierListenerThrows", earlierListenerThrows)
                                .putValue("fail", fail)));
    }

    @Test
    void aCommittedMessageIsSentOnceAndNothingStaysBuffered() {
        String topic = MosquittoBroker.unique("buffer-ok");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            assertThat(run(topic, false, false)).isNull();

            await().atMost(Duration.ofSeconds(10))
                    .until(() -> collector.messages().size() == 1);
            assertThat(AfterCommitBuffer.pending()).isZero();
            assertThat(FAILED).noneMatch(f -> f.startsWith(topic));
        }
    }

    @Test
    void aRollbackDropsTheMessageWithoutAReportAndLeavesNothingBuffered() {
        String topic = MosquittoBroker.unique("buffer-rollback");
        try (Collector collector = MosquittoBroker.collect(topic)) {
            assertThat(run(topic, false, true)).hasStackTraceContaining("the process step fails");

            // nothing was queued: the dispatcher has nothing to run and no message reaches the broker
            assertThat(PLUGIN.getBrokers().dispatcher().queued()).isZero();
            await().during(Duration.ofSeconds(1))
                    .atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(collector.messages()).isEmpty());
            assertThat(AfterCommitBuffer.pending()).isZero();
            assertThat(FAILED).noneMatch(f -> f.startsWith(topic));
        }
    }

    @Test
    void aMessageWhoseCommitListenerWasSkippedIsLoggedAndReportedNotDropped() {
        String topic = MosquittoBroker.unique("buffer-skipped");
        Logger logger = (Logger) LoggerFactory.getLogger(AfterCommitBuffer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (Collector collector = MosquittoBroker.collect(topic)) {
            // another COMMITTED listener throws first: the engine skips ours, the transaction is committed
            Throwable thrown = run(topic, true, false);

            assertThat(thrown).hasStackTraceContaining("an earlier COMMITTED listener fails");
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(FAILED)
                            .singleElement()
                            .satisfies(f -> assertThat(f).startsWith(topic).contains("was not queued")));
            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage()).contains("NOT sent").contains(topic);
            });
            assertThat(collector.messages()).isEmpty();
            assertThat(AfterCommitBuffer.pending()).isZero();
        } finally {
            logger.detachAppender(appender);
            FAILED.clear();
        }
    }

    @Test
    void aFailureHandlerErrorDoesNotSkipTheLaterUndeliveredMessagesOfAnAbandonedCommit() {
        var executor = engine.getProcessEngineConfiguration().getCommandExecutorTxRequired();
        var publisher = PLUGIN.getBrokers().get("main").publisher();
        Logger logger = (Logger) LoggerFactory.getLogger(AfterCommitBuffer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Throwable thrown = catchThrowable(() -> executor.execute(commandContext -> {
                commandContext
                        .getTransactionContext()
                        .addTransactionListener(org.operaton.bpm.engine.impl.cfg.TransactionState.COMMITTED, ctx -> {
                            throw new IllegalStateException("an earlier COMMITTED listener fails");
                        });
                for (String name : List.of("settle-1", "settle-2", "settle-3")) {
                    publisher.publishAfterCommit(
                            OutboundMessage.builder(name).text("x").build());
                }
                return null;
            }));

            assertThat(thrown).hasStackTraceContaining("an earlier COMMITTED listener fails");
            assertThat(FAILED).hasSize(3);
            assertThat(FAILED.get(0)).startsWith("settle-1");
            assertThat(FAILED.get(1)).startsWith("settle-2");
            assertThat(FAILED.get(2)).startsWith("settle-3");
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == Level.ERROR
                            && e.getFormattedMessage().contains("NOT sent"))
                    .singleElement()
                    .satisfies(e -> assertThat(e.getFormattedMessage())
                            .contains("3 message(s)")
                            .contains("settle-1")
                            .contains("settle-2")
                            .contains("settle-3"));
            assertThat(appender.list)
                    .filteredOn(e -> e.getLevel() == Level.ERROR
                            && e.getFormattedMessage().contains("failure handler failed"))
                    .hasSize(1);
            assertThat(AfterCommitBuffer.pending()).isZero();
        } finally {
            logger.detachAppender(appender);
            FAILED.clear();
        }
    }
}
