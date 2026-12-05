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
package io.github.kthoms.operaton.connector.nats.publisher;

/**
 * A message could not be sent: the connection failed, the subject or message is invalid, or the server refused it
 * (for JetStream: no stream stores the subject, an expectation failed). After a failure on a connection the message
 * may still have been delivered: delivery is at-least-once.
 */
public class NatsDeliveryException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NatsDeliveryException(String message) {
        super(message);
    }

    public NatsDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
