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
package io.github.kthoms.operaton.connector.camel.spring;

import io.github.kthoms.operaton.connector.camel.CamelSender;
import io.github.kthoms.operaton.connector.camel.OperatonBpmComponent;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.camel.*}. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.camel")
public class CamelConnectorProperties {

    /**
     * Whether the connector is configured: the {@code operaton-bpm:} component and the beans {@code camel} and
     * {@code camelSend} for service tasks.
     */
    private boolean enabled = true;

    /**
     * The Camel endpoint URI schemes that {@code camelSend} and {@code camel.sendTo} may send to. The endpoint URI can
     * come from a process variable, so anything else (http, file, exec, ...) is refused: call such endpoints from a
     * {@code direct:} route.
     */
    private java.util.List<String> allowedSchemes = new java.util.ArrayList<>(CamelSender.DEFAULT_ALLOWED_SCHEMES);

    /**
     * The longest text stored as a string variable, 1 to 4000; a longer text becomes a JSON object value (needs Spin
     * JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = OperatonBpmComponent.DEFAULT_STRING_VARIABLE_LIMIT;

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public java.util.List<String> getAllowedSchemes() {
        return allowedSchemes;
    }

    public void setAllowedSchemes(java.util.List<String> allowedSchemes) {
        this.allowedSchemes = allowedSchemes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
