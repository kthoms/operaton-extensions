/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.example;

import com.rabbitmq.client.Channel;
import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import java.io.IOException;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Declares the exchange {@code payments} and the queue {@code payment-events} that receives the events the process
 * publishes. The connector publishes with {@code mandatory}, so an event without a bound queue would fail loudly.
 */
@Component
public class PaymentTopology implements InitializingBean {

    static final String EXCHANGE = "payments";
    static final String EVENTS_QUEUE = "payment-events";

    private final AmqpBrokers brokers;

    PaymentTopology(AmqpBrokers brokers) {
        this.brokers = brokers;
    }

    @Override
    public void afterPropertiesSet() throws IOException, TimeoutException {
        try (Channel channel = brokers.get(null).openChannel()) {
            channel.exchangeDeclare(EXCHANGE, "topic", true);
            channel.queueDeclare(EVENTS_QUEUE, true, false, false, null);
            channel.queueBind(EVENTS_QUEUE, EXCHANGE, "payment.completed");
            channel.queueBind(EVENTS_QUEUE, EXCHANGE, "payment.rejected");
        }
    }
}
