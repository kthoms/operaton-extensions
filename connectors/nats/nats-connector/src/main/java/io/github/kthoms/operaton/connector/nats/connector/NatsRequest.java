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

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code nats-publish} and {@code nats-request}; the parameters are listed in {@link PublishAction}. */
public class NatsRequest extends AbstractConnectorRequest<NatsResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    NatsRequest(AbstractNatsConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public NatsRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public NatsRequest subject(String subject) {
        return with(PublishAction.SUBJECT, subject);
    }

    public NatsRequest body(Object body) {
        return with(PublishAction.BODY, body);
    }

    public NatsRequest headers(Map<String, ?> headers) {
        return with(PublishAction.HEADERS, headers);
    }
}
