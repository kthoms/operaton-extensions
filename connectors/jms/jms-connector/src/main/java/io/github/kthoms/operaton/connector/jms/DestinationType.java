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

import jakarta.jms.Destination;
import jakarta.jms.JMSContext;

/** The kind of a JMS destination: point-to-point queue or publish/subscribe topic. */
public enum DestinationType {
    QUEUE,
    TOPIC;

    /** Creates the destination object of this type for the name on the context. */
    public Destination create(JMSContext context, String name) {
        return this == QUEUE ? context.createQueue(name) : context.createTopic(name);
    }
}
