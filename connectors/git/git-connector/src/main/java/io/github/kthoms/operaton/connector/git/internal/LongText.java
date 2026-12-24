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
 * Copied from connectors/ssh (internal/LongText.java) of this repository, which copied it from connectors/notion and connectors/ai-llm.
 * Changes: package, the Git exception and messages, the pre-flight check left out (the read operations
 * that return long text have no effect on the remote, so a failure to store them cannot repeat one).
 */
package io.github.kthoms.operaton.connector.git.internal;

import io.github.kthoms.operaton.connector.git.GitConnectorException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns text into variable values the engine can store: the one place file content and the commit
 * list pass through. A string variable is stored in a VARCHAR(4000) column (NVARCHAR2(2000) on
 * Oracle); the plugin's {@code string-variable-limit} says which. A longer text would fail at flush
 * time with a database error. Such text is stored as an object value in the JSON data format (a byte
 * array row instead), which reads back as the same {@code String} in expressions and delegates. That
 * needs a JSON serializer in the engine (Spin JSON, {@code operaton-engine-plugin-spin} with {@code
 * operaton-spin-dataformat-json-jackson}); without one the call fails with an explanation instead of
 * the database error.
 *
 * <p>Copied from the SSH connector of this repository (self-contained extensions share no code),
 * which ported it from CIB seven's {@code AgentResponseImpl}. Stateless.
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

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new GitConnectorException("Cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new GitConnectorException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new GitConnectorException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, "
                + "or lower the limit that produced the text (max-file-bytes, max-log-entries).";
    }
}
