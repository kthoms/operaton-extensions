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

import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.TextMessage;
import java.util.function.Function;

/** Answers the requests on a queue to their {@code JMSReplyTo}, the other side of request/reply. */
final class Responder implements AutoCloseable {

    private final JMSContext context;
    private volatile String lastRequestId;

    Responder(String queue, Function<String, String> answer) {
        context = ArtemisBroker.factory().createContext();
        context.createConsumer(context.createQueue(queue)).setMessageListener(request -> {
            try {
                lastRequestId = request.getJMSMessageID();
                TextMessage reply = context.createTextMessage(answer.apply(((TextMessage) request).getText()));
                reply.setJMSCorrelationID(request.getJMSMessageID());
                reply.setStringProperty("answeredBy", "responder");
                context.createProducer().send(request.getJMSReplyTo(), reply);
            } catch (JMSException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** The {@code JMSMessageID} of the last request answered. */
    String lastRequestId() {
        return lastRequestId;
    }

    @Override
    public void close() {
        context.close();
    }
}
