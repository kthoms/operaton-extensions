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
package io.github.kthoms.operaton.connector.nats.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.Message;
import io.nats.client.impl.NatsMessage;
import java.time.Duration;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** What of the consumer needs no server. */
class NatsProcessConsumerUnitTest {

    private static NatsSubscription subscription() {
        return NatsSubscription.builder("orders").stream("ORDERS")
                .durable("engine")
                .filterSubject("orders.created")
                .startProcess("order-process")
                .deadLetterSubject("dlq.orders")
                .build();
    }

    @Test
    void aMessageWithoutJetStreamMetadataHasAnUnknownDeliveryCountThatIsLoggedNotDefaulted() {
        Logger logger = (Logger) LoggerFactory.getLogger(NatsProcessConsumer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Message plain = NatsMessage.builder()
                    .subject("orders.created")
                    .data("SECRET-PAYLOAD")
                    .build();

            OptionalLong count = NatsProcessConsumer.deliveryCount(subscription(), plain);

            assertThat(count).as("no default of 1").isEmpty();
            assertThat(appender.list).hasSize(1);
            ILoggingEvent event = appender.list.get(0);
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("delivery count")
                    .contains("unknown")
                    .contains("IllegalStateException")
                    .doesNotContain("SECRET-PAYLOAD");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aJetStreamMessageHasItsServerDeliveryCount() {
        Message message = new JetStreamTestMessage("orders.created", null, new byte[0]);

        assertThat(NatsProcessConsumer.deliveryCount(subscription(), message)).hasValue(4);
    }

    @Test
    void aShutdownTimeoutOfZeroOrLessIsRejected() {
        NatsServer server = new NatsServer(
                ServerConfig.builder("main").url("nats://localhost:1").build(),
                io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler.logging());
        for (Duration bad : new Duration[] {Duration.ZERO, Duration.ofMillis(-1)}) {
            assertThatThrownBy(() -> NatsProcessConsumer.create(
                            subscription(),
                            server,
                            (org.operaton.bpm.engine.RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                                    getClass().getClassLoader(),
                                    new Class<?>[] {org.operaton.bpm.engine.RuntimeService.class},
                                    (p, m, a) -> null),
                            bad))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("shutdown timeout must be positive");
        }
    }

    private static NatsProcessConsumer consumer() {
        NatsServer server = new NatsServer(
                ServerConfig.builder("main").url("nats://localhost:1").build(),
                io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler.logging());
        return NatsProcessConsumer.create(
                subscription(),
                server,
                (org.operaton.bpm.engine.RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                        NatsProcessConsumerUnitTest.class.getClassLoader(),
                        new Class<?>[] {org.operaton.bpm.engine.RuntimeService.class},
                        (p, m, a) -> null),
                Duration.ofSeconds(5));
    }

    /** A management whose stream lookup fails like the server does (a real 5xx cannot be produced on demand). */
    private static JetStreamManagement failing(int status) {
        JetStreamApiException failure = new JetStreamApiException(
                io.nats.client.api.Error.convert(new io.nats.client.support.Status(status, "stubbed")));
        return (JetStreamManagement) java.lang.reflect.Proxy.newProxyInstance(
                NatsProcessConsumerUnitTest.class.getClassLoader(),
                new Class<?>[] {JetStreamManagement.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getStreamNames")) {
                        throw failure;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void aTransient5xxOfTheDeadLetterCheckDoesNotFailTheStartButIsLogged() {
        Logger logger = (Logger) LoggerFactory.getLogger(NatsProcessConsumer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (int status : new int[] {500, 503}) {
                appender.list.clear();

                assertThatCode(() -> consumer().checkDeadLetterSubject(failing(status)))
                        .doesNotThrowAnyException();

                assertThat(appender.list).hasSize(1);
                assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.WARN);
                assertThat(appender.list.get(0).getFormattedMessage())
                        .contains("cannot check the dead-letter subject now")
                        .contains("JetStream error code " + status);
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void a4xxOfTheDeadLetterCheckFailsTheStart() {
        assertThatThrownBy(() -> consumer().checkDeadLetterSubject(failing(404)))
                .isInstanceOf(JetStreamApiException.class);
    }
}
