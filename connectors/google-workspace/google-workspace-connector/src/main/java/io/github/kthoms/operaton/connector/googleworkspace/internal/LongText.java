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
 * Changes: Operaton packages, the check for a JSON serializer, the variable name in the message,
 * API reduced to variableValue; remedy text changed.
 * Copied from connectors/ai-llm (internal/LongText.java), the extensions being
 * self-contained.
 */
package io.github.kthoms.operaton.connector.googleworkspace.internal;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns results into variable values the engine can store. A string variable is stored in a
 * VARCHAR(4000) column; a longer text (for example {@code valuesJson} of a large range) would fail
 * at flush time with a database error, roll the transaction back and repeat the Google call on the
 * job's retry. Such text is stored as an object value in the JSON data format (a byte array row
 * instead), which reads back as the same {@code String} in expressions and delegates. That needs a
 * JSON serializer in the engine (Spin JSON, {@code operaton-engine-plugin-spin} with {@code
 * operaton-spin-dataformat-json-jackson}). Stateless. Not API.
 */
public final class LongText {

    /** Longest string the engine stores in a string variable. */
    public static final int STRING_VARIABLE_LIMIT = 4000;

    private LongText() {}

    /**
     * The value for a result variable: a text (any {@link CharSequence}) over the limit as a JSON object value, anything else
     * as it is.
     *
     * @throws GoogleWorkspaceException for a string over the limit when no engine configuration is
     *     active or the engine has no JSON serializer, naming the variable and the remedy
     */
    public static Object variableValue(String name, Object value, ProcessEngineConfigurationImpl configuration) {
        if (!(value instanceof CharSequence chars) || chars.length() <= STRING_VARIABLE_LIMIT) {
            return value;
        }
        String text = chars.toString();
        ObjectValue converted = objectValue(text);
        String what = "the variable '" + name + "' of " + text.length() + " characters (more than "
                + STRING_VARIABLE_LIMIT + ", the limit of a string variable)";
        if (configuration == null) {
            throw new GoogleWorkspaceException("Cannot store " + what + ": no process engine configuration is active");
        }
        ProcessEngineException cause = null;
        boolean found;
        try {
            found = configuration.getVariableSerializers().findSerializerForValue(converted) != null;
        } catch (ProcessEngineException e) {
            found = false;
            cause = e;
        }
        if (!found) {
            throw new GoogleWorkspaceException(
                    "Cannot store " + what
                            + ": the engine has no serializer for the data format application/json. Add "
                            + "operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, or narrow the "
                            + "request (a smaller range, fewer files).",
                    cause);
        }
        return converted;
    }

    private static ObjectValue objectValue(String text) {
        return Variables.objectValue(text)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
    }
}
