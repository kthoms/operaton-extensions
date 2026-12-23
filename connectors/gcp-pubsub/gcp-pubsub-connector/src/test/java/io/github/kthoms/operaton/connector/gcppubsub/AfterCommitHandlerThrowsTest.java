/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.MessageSender;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A delivery failure handler that throws is logged at ERROR and does not stop the sender. */
class AfterCommitHandlerThrowsTest {

    static final AtomicInteger CALLS = new AtomicInteger();
    static final GcpPubSubConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static GcpPubSubConnectorPlugin plugin() {
        EmulatorSupport.ensureStarted();
        GcpPubSubConnectorPlugin plugin = new GcpPubSubConnectorPlugin();
        plugin.setConnections(Map.of("gcp", EmulatorSupport.connectionConfig()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> {
            CALLS.incrementAndGet();
            throw new IllegalStateException("handler bug");
        });
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish.bpmn")
    void aThrowingHandlerIsLoggedAtErrorAndEveryFailureStillReachesIt() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MessageSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String missing = EmulatorSupport.unique("missing-handler");
            for (int i = 0; i < 2; i++) {
                engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "pubsub-publish",
                                Variables.putValue("topic", missing).putValue("payload", "SECRET"));
            }

            await().atMost(Duration.ofSeconds(60)).until(() -> CALLS.get() == 2);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(appender.list)
                            .filteredOn(e -> e.getLevel() == Level.ERROR)
                            // only the handler lines: a stalled publish is reported by the sender on its own
                            .filteredOn(e -> e.getFormattedMessage().contains("delivery failure handler threw"))
                            .hasSize(2)
                            .allSatisfy(event -> {
                                assertThat(event.getFormattedMessage())
                                        .contains("delivery failure handler threw")
                                        .contains(missing)
                                        .doesNotContain("SECRET");
                                assertThat(event.getThrowableProxy()).isNotNull();
                            }));
        } finally {
            logger.detachAppender(appender);
        }
    }
}
