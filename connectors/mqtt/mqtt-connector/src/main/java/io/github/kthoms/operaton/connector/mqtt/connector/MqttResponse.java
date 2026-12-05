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
package io.github.kthoms.operaton.connector.mqtt.connector;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code mqtt-publish}, usable in output parameter mappings: {@code deliveryMode}, {@code broker},
 * {@code topic}, {@code qos} and {@code confirmed} ({@code true} when the broker already acknowledged the message,
 * which is only the case for {@code IMMEDIATE} with QoS 1 or 2).
 */
public class MqttResponse extends AbstractConnectorResponse {

    private final Map<String, Object> parameters;

    public MqttResponse(Map<String, Object> parameters) {
        this.parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(parameters);
    }
}
