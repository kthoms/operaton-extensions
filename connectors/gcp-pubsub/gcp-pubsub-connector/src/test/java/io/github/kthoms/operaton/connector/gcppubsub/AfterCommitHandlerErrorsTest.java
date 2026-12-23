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

/**
 * A failure handler that throws an {@link Error} or sneakily throws a checked exception is logged at ERROR, and the
 * messages behind it on the same ordering key are still published and reported.
 */
class AfterCommitHandlerErrorsTest {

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
            int call = CALLS.incrementAndGet();
            if (call % 2 == 1) {
                throw new NoClassDefFoundError("com/example/Missing");
            }
            AfterCommitHandlerErrorsTest.<RuntimeException>sneaky(new java.io.IOException("outbox down"));
        });
        return plugin;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneaky(Throwable t) throws T {
        throw (T) t;
    }

    @Test
    @Deployment(resources = "bpmn/pubsub-publish.bpmn")
    void anErrorAndASneakyCheckedExceptionFromTheHandlerAreLoggedAndTheKeyGoesOn() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MessageSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String missing = EmulatorSupport.unique("missing-errors");
            // the same ordering key: the second message is published only after the first one was reported
            for (int i = 0; i < 2; i++) {
                engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "pubsub-publish",
                                Variables.putValue("topic", missing)
                                        .putValue("payload", "SECRET")
                                        .putValue("orderingKey", "same-key"));
            }

            await().atMost(Duration.ofSeconds(90)).until(() -> CALLS.get() == 2);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(appender.list)
                            .filteredOn(e -> e.getLevel() == Level.ERROR)
                            // only the handler lines: the sender may also log "got no answer" for a publish that
                            // stalled, which is a separate, legitimate report of that publish
                            .filteredOn(e -> e.getFormattedMessage().contains("delivery failure handler threw"))
                            .hasSize(2)
                            .allSatisfy(event -> {
                                assertThat(event.getFormattedMessage())
                                        .contains("delivery failure handler threw")
                                        .contains(missing)
                                        .doesNotContain("SECRET");
                                assertThat(event.getThrowableProxy()).isNotNull();
                            }));
            assertThat(appender.list.stream()
                            .filter(e -> e.getFormattedMessage().contains("delivery failure handler threw"))
                            .map(e -> e.getThrowableProxy().getClassName())
                            .toList())
                    .containsExactlyInAnyOrder("java.lang.NoClassDefFoundError", "java.io.IOException");
        } finally {
            logger.detachAppender(appender);
        }
    }
}
