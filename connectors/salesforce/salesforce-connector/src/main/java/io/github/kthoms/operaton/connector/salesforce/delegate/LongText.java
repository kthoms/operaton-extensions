/*
 * Copyright CIB software GmbH and/or licensed to CIB software GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. CIB software licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 *
 * Ported from https://github.com/cibseven/cibseven/blob/main/connect/ai-agent/src/main/java/org/cibseven/connect/ai/agent/impl/AgentResponseImpl.java (Apache-2.0)
 * Copied from connectors/ai-llm (internal/LongText.java) of this repository, which ported it.
 * Changes: Operaton packages, the check for a JSON serializer, the Salesforce exception and
 * messages, value() for every scalar result value, requireStorable() for the check before a write; jsonValue() left out (the delegate stores no
 * maps or lists).
 */
package io.github.kthoms.operaton.connector.salesforce.delegate;

import io.github.kthoms.operaton.connector.salesforce.SalesforceException;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns result values into variable values the engine can store: the one place every variable the
 * delegate writes from Salesforce data passes through. A string variable is stored in a
 * VARCHAR(4000) column (NVARCHAR2(2000) on Oracle); the org's {@code string-variable-limit} says
 * which. A longer text (a {@code recordsJson} of a query with many records) would
 * fail at flush time with a database error. Such text is stored as an object value in the JSON
 * data format (a byte array row instead), which reads back as the same {@code String} in
 * expressions and delegates. That needs a JSON serializer in the engine (Spin JSON, {@code
 * operaton-engine-plugin-spin} with {@code operaton-spin-dataformat-json-jackson}); without one the
 * call fails with an explanation instead of the database error.
 *
 * <p>Copied from the AI LLM connector of this repository (self-contained extensions share no code),
 * which ported it from CIB seven's {@code AgentResponseImpl}. Stateless.
 */
final class LongText {

    private LongText() {}

    /**
     * A value for a scalar result value: text (the {@code ...Json} documents included) through {@link
     * #textValue} with the org's string-variable-limit {@code limit}, numbers, booleans and {@code null} as they are. Maps and lists are refused: the
     * delegate stores their {@code ...Json} text instead.
     */
    static Object value(Object result, int limit, ProcessEngineConfigurationImpl configuration) {
        if (result instanceof Map<?, ?> || result instanceof Iterable<?>) {
            throw new IllegalArgumentException(
                    "not a scalar result value: " + result.getClass().getName());
        }
        if (result instanceof String text) {
            return textValue(text, limit, configuration);
        }
        return result;
    }

    /** A value for text: the string itself, or a JSON object value if it is longer than {@code limit}. */
    static Object textValue(String text, int limit, ProcessEngineConfigurationImpl configuration) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        ObjectValue value = Variables.objectValue(text)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        requireSerializer(
                value,
                configuration,
                "a text of " + text.length() + " characters (more than " + limit + ", the string-variable-limit)");
        return value;
    }

    /**
     * Refuses, before the call, an operation that changes Salesforce when the engine has no JSON
     * serializer: the result may need one to be stored, and a failure after the change would make every
     * job retry repeat it.
     *
     * @param operation the canonical operation id
     * @param reason why the result may not fit a string variable, for the message
     * @param resultLength the length of the longest result text; the limit can be raised to it when it is
     *     at most 4000
     */
    static void requireStorable(
            ProcessEngineConfigurationImpl configuration, String operation, String reason, int resultLength) {
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = "Refused the Salesforce operation '" + operation + "' before the call: " + reason
                + ", and a failure to store the result after Salesforce changed something would make every retry"
                + " repeat the change, so this operation needs the Spin JSON serializer in the engine. Add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson"
                + (resultLength <= 4000
                        ? ", or raise the string-variable-limit to at least " + resultLength + " (at most 4000)"
                        : "")
                + ".";
        if (configuration == null) {
            throw new SalesforceException(refusal + " (no process engine configuration is active)");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new SalesforceException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new SalesforceException(refusal, e);
        }
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new SalesforceException("Cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new SalesforceException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new SalesforceException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, "
                + "or narrow the result (fewer fields, a smaller maxRecords).";
    }
}
