/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-camel (Apache-2.0)
 * and adapted to Operaton and Camel 4 by the Operaton Extensions contributors.
 */
package io.github.kthoms.operaton.connector.camel.producer;

import io.github.kthoms.operaton.connector.camel.OperatonBpmEndpoint;
import java.util.HashMap;
import java.util.Map;
import org.apache.camel.Exchange;

/**
 * Reads what an exchange carries for the engine: the identifiers (an exchange property wins over a header of the
 * same name) and the variables made from the body. Derived from {@code ExchangeUtils} of camunda-bpm-camel.
 */
final class Exchanges {

    private Exchanges() {}

    /** The value of a property or, when there is none, of a header with the given name; {@code null} when neither is set. */
    static String lookup(Exchange exchange, String name) {
        String value = exchange.getProperty(name, String.class);
        if (value == null) {
            value = exchange.getMessage().getHeader(name, String.class);
        }
        return value;
    }

    /**
     * The process variables of the message body: the entries of a {@link Map} body (keys must be strings), or any
     * other non-null body as the variable {@code copyBodyAsVariable} (the engine rejects a value it cannot store). A
     * text longer than the string-variable-limit becomes a JSON object value ({@link OperatonBpmEndpoint#storable}).
     */
    static Map<String, Object> bodyVariables(Exchange exchange, OperatonBpmEndpoint endpoint) {
        Map<String, Object> variables = new HashMap<>();
        Object body = exchange.getMessage().getBody();
        if (body instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name)) {
                    throw new IllegalArgumentException("The map body of the exchange has a key that is not a string ("
                            + (entry.getKey() == null
                                    ? "null"
                                    : entry.getKey().getClass().getName()) + ")");
                }
                variables.put(name, endpoint.storable(entry.getValue()));
            }
        } else if (body != null) {
            variables.put(endpoint.getCopyBodyAsVariable(), endpoint.storable(body));
        }
        return variables;
    }
}
