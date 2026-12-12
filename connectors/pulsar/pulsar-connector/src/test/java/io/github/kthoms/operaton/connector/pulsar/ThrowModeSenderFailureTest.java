/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureMode;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/**
 * {@code THROW} throws only for a message that cannot be queued. A send that fails on a sender thread (here: an
 * unreachable broker) has nobody to throw to: the command that started the process returns normally and the failure
 * is logged at ERROR.
 */
class ThrowModeSenderFailureTest {

    static final PulsarConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static PulsarConnectorPlugin unreachable() {
        PulsarConnectorPlugin plugin = EngineSupport.plugin("pulsar://localhost:1");
        plugin.setClientProperties(Map.of("operationTimeoutMs", "500", "lookupTimeoutMs", "1000"));
        plugin.setSendTimeoutMillis(1000);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/produce-connector.bpmn")
    void aSendThatFailsOnTheSenderThreadIsOnlyLoggedAlthoughTheModeIsThrow() {
        Logger logger = (Logger) LoggerFactory.getLogger(DeliveryFailureHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "produce-connector",
                            Variables.putValue("topic", "lost").putValue("payload", "x"));

            await().atMost(Duration.ofSeconds(120))
                    .untilAsserted(() -> assertThat(appender.list)
                            .anySatisfy(e -> assertThat(e.getLevel()).isEqualTo(Level.ERROR))
                            .anySatisfy(e -> assertThat(e.getFormattedMessage()).contains("NOT delivered")));
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .finished()
                            .count())
                    .isEqualTo(1);
        } finally {
            logger.detachAppender(appender);
        }
    }
}
