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
package io.github.kthoms.operaton.connector.jms.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code jms-send} and {@code jms-request}; the parameters are listed in {@link SendAction}. */
public class JmsRequest extends AbstractConnectorRequest<JmsResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    JmsRequest(AbstractJmsConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public JmsRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public JmsRequest destination(String destination) {
        return with(SendAction.DESTINATION, destination);
    }

    public JmsRequest body(Object body) {
        return with(SendAction.BODY, body);
    }

    public JmsRequest properties(Map<String, ?> properties) {
        return with(SendAction.PROPERTIES, properties);
    }
}
