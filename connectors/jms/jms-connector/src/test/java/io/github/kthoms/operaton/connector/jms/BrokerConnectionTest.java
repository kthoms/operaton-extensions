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
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.IllegalStateRuntimeException;
import jakarta.jms.JMSContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * A connection factory whose connections refuse {@code setExceptionListener}, as the JMS specification demands of
 * the connections a Jakarta EE container hands out (the broker behind it is the real one): the connector fails
 * loudly and closes every connection it opened, it does not leak one per attempt.
 */
class BrokerConnectionTest {

    private static ConnectionFactory refusingListeners(AtomicInteger opened, AtomicInteger closed) {
        ConnectionFactory real = ArtemisBroker.factory();
        return (ConnectionFactory) Proxy.newProxyInstance(
                ConnectionFactory.class.getClassLoader(),
                new Class<?>[] {ConnectionFactory.class},
                (proxy, method, args) -> {
                    Object result = call(real, method, args);
                    if (!method.getName().equals("createContext")) {
                        return result;
                    }
                    opened.incrementAndGet();
                    JMSContext context = (JMSContext) result;
                    return Proxy.newProxyInstance(
                            JMSContext.class.getClassLoader(), new Class<?>[] {JMSContext.class}, (p, m, a) -> {
                                if (m.getName().equals("setExceptionListener")) {
                                    throw new IllegalStateRuntimeException("not allowed in a container");
                                }
                                if (m.getName().equals("close")) {
                                    closed.incrementAndGet();
                                }
                                return call(context, m, a);
                            });
                });
    }

    private static Object call(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    void connectionThatRefusesAnExceptionListenerIsClosedAndReportedEveryTime() {
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        try (JmsBroker broker = new JmsBroker(
                BrokerConfig.builder("container", refusingListeners(opened, closed))
                        .build(),
                DeliveryFailureHandler.logging())) {
            for (int attempt = 1; attempt <= 3; attempt++) {
                assertThatThrownBy(() -> broker.publisher()
                                .sendNow(OutboundMessage.builder("q").build()))
                        .isInstanceOf(JmsDeliveryException.class)
                        .hasMessageContaining("Cannot register the exception listener on broker 'container'")
                        .hasMessageContaining("not allowed in a container");
            }
            assertThat(opened).hasValue(3);
            assertThat(closed).hasValue(3);
        }
    }
}
