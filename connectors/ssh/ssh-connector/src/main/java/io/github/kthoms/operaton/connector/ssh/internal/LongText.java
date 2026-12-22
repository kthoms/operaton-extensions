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
 * Copied from connectors/notion (delegate/LongText.java) of this repository, which copied it from connectors/ai-llm.
 * Changes: package, the SSH exception and messages, value() and the map/list check left out (the
 * delegate stores only scalar values).
 */
package io.github.kthoms.operaton.connector.ssh.internal;

import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns text into variable values the engine can store: the one place stdout, stderr and every other
 * text the delegate writes passes through. A string variable is stored in a VARCHAR(4000) column
 * (NVARCHAR2(2000) on Oracle); the plugin's {@code string-variable-limit} says which. A longer text
 * would fail at flush time with a database error, after the command ran. Such text is stored as an
 * object value in the JSON data format (a byte array row instead), which reads back as the same
 * {@code String} in expressions and delegates. That needs a JSON serializer in the engine (Spin JSON,
 * {@code operaton-engine-plugin-spin} with {@code operaton-spin-dataformat-json-jackson}); without one
 * the call fails with an explanation instead of the database error.
 *
 * <p>Copied from the Notion connector of this repository (self-contained extensions share no code),
 * which copied it from the AI LLM connector, which ported it from CIB seven's {@code
 * AgentResponseImpl}. Stateless.
 */
public final class LongText {

    private LongText() {}

    /** A value for text: the string itself, or a JSON object value if it is longer than {@code limit}. */
    public static Object textValue(String text, int limit, ProcessEngineConfigurationImpl configuration) {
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
     * Refuses, before the command runs, an exec when the engine has no JSON serializer: its output may
     * need one to be stored, and a failure after the command ran would make every job retry run it
     * again.
     *
     * @param reason why the output may not fit a string variable, for the message
     */
    public static void requireStorable(ProcessEngineConfigurationImpl configuration, String reason) {
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = "Refused the SSH command before it ran: " + reason
                + ", and a failure to store the output after the command ran would make every retry run it"
                + " again, so this needs the Spin JSON serializer in the engine. Add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, or lower"
                + " max-output-bytes to the string-variable-limit.";
        if (configuration == null) {
            throw new SshConnectorException(refusal + " (no process engine configuration is active)");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new SshConnectorException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new SshConnectorException(refusal, e);
        }
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new SshConnectorException("Cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new SshConnectorException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new SshConnectorException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, "
                + "or lower max-output-bytes.";
    }
}
