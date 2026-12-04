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
package io.github.kthoms.operaton.connector.jms.example;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.TextMessage;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Stands in for the credit service on the other side of the queue {@code credit.check}: answers every request on
 * its {@code JMSReplyTo} with {@code APPROVED} (total up to 1000) or {@code DECLINED}.
 */
@Component
class CreditCheckResponder implements InitializingBean, DisposableBean {

    static final String QUEUE = "credit.check";
    static final long LIMIT = 1000;

    private final ConnectionFactory connectionFactory;
    private final ObjectMapper mapper = new ObjectMapper();
    private JMSContext context;

    CreditCheckResponder(ConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    @Override
    public void afterPropertiesSet() {
        context = connectionFactory.createContext();
        context.createConsumer(context.createQueue(QUEUE)).setMessageListener(request -> {
            try {
                JsonNode body = mapper.readTree(((TextMessage) request).getText());
                String decision = body.get("total").asLong() <= LIMIT ? "APPROVED" : "DECLINED";
                TextMessage reply = context.createTextMessage(decision);
                reply.setJMSCorrelationID(request.getJMSCorrelationID());
                context.createProducer().send(request.getJMSReplyTo(), reply);
            } catch (JMSException | java.io.IOException e) {
                // no reply: the requester fails with its reply timeout, which is the loud signal
                throw new IllegalStateException("cannot answer the credit check request", e);
            }
        });
    }

    @Override
    public void destroy() {
        context.close();
    }
}
