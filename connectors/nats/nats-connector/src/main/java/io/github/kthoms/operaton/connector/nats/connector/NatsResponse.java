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
package io.github.kthoms.operaton.connector.nats.connector;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code nats-publish} and {@code nats-request}, usable in output parameter mappings.
 *
 * <ul>
 *   <li>{@code nats-publish}: {@code deliveryMode}, {@code server}, {@code subject}, {@code jetStream} and
 *       {@code confirmed} ({@code true} when the server already accepted the message, which is only the case for
 *       {@code IMMEDIATE}); once confirmed, a JetStream publish adds {@code stream}, {@code sequence} and
 *       {@code duplicate}
 *   <li>{@code nats-request}: {@code server}, {@code subject}, {@code replyBody}, {@code replyHeaders} and
 *       {@code replySubject}
 * </ul>
 */
public class NatsResponse extends AbstractConnectorResponse {

    private final Map<String, Object> parameters;

    public NatsResponse(Map<String, Object> parameters) {
        this.parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(parameters);
    }
}
