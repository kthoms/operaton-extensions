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
 * API reduced to variableValue; remedy text changed; a configurable limit (string-variable-limit,
 * default 2000), requireStorable (a write is refused before the call).
 * Copied from connectors/ai-llm (internal/LongText.java), the extensions being
 * self-contained.
 */
package io.github.kthoms.operaton.connector.msgraph.internal;

import io.github.kthoms.operaton.connector.msgraph.GraphException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns results into variable values the engine can store. A string variable is stored in the
 * engine's text column ACT_RU_VARIABLE.TEXT_, NVARCHAR2(2000) on Oracle and 4000 characters wide on
 * PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 (the engine's create scripts); a longer text (for example {@code itemsJson} of a large folder) would fail
 * at flush time with a database error, roll the transaction back and repeat the Graph call on the
 * job's retry. Text over the configured limit (string-variable-limit, default 2000) is stored as an object value in the JSON data format (a byte array row
 * instead), which reads back as the same {@code String} in expressions and delegates. That needs a
 * JSON serializer in the engine (Spin JSON, {@code operaton-engine-plugin-spin} with {@code
 * operaton-spin-dataformat-json-jackson}). Stateless. Not API.
 */
public final class LongText {

    /** Default longest string stored as a string variable: the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private LongText() {}

    /**
     * Checks a configured limit.
     *
     * @return the limit
     * @throws GraphException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public static int checkLimit(int limit) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new GraphException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + limit + ": the engine stores a string variable in ACT_RU_VARIABLE.TEXT_, "
                    + "2000 characters on Oracle and 4000 on the other databases; no supported database stores more");
        }
        return limit;
    }

    /**
     * The value for a result variable: a text (any {@link CharSequence}) over {@code limit} characters as a
     * JSON object value, anything else as it is.
     *
     * @param limit the longest text stored as a string, see {@link #checkLimit}
     * @throws GraphException for a string over the limit when no engine configuration is
     *     active or the engine has no JSON serializer, naming the variable and the remedy
     */
    public static Object variableValue(
            String name, Object value, int limit, ProcessEngineConfigurationImpl configuration) {
        if (!(value instanceof CharSequence chars) || chars.length() <= limit) {
            return value;
        }
        String text = chars.toString();
        ObjectValue converted = objectValue(text);
        String what = "the variable '" + name + "' of " + text.length() + " characters (more than " + limit
                + ", the string-variable-limit)";
        if (configuration == null) {
            throw new GraphException("Cannot store " + what + ": no process engine configuration is active");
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
            throw new GraphException(
                    "Cannot store " + what
                            + ": the engine has no serializer for the data format application/json. Add "
                            + "operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, or narrow the "
                            + "request (a lower maxItems).",
                    cause);
        }
        return converted;
    }

    /**
     * Refuses a call, before it is made, whose result may not fit a string variable when the engine cannot store
     * a JSON object value: a write that Microsoft Graph applied cannot be undone, so a failure to store its result
     * would make every retry of the job repeat the write.
     *
     * @param action the action id, for example {@code msgraph-mail-send}
     * @param reason what makes the result too long, naming the length and the string-variable-limit
     * @param resultLength the longest text the result may hold; the remedy of raising the limit is named only when
     *     it is at most {@value #MAX_STRING_VARIABLE_LIMIT}
     * @throws GraphException when the engine has no JSON serializer (or no configuration is active)
     */
    public static void requireStorable(
            ProcessEngineConfigurationImpl configuration, String action, String reason, int resultLength) {
        ObjectValue probe = objectValue("probe");
        String refusal = "Refused the Microsoft Graph action '" + action + "' before the call: " + reason
                + ", and a failure to store the result after Microsoft Graph changed something would make every retry"
                + " repeat the change, so this action needs the Spin JSON serializer in the engine. Add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson"
                + (resultLength <= MAX_STRING_VARIABLE_LIMIT
                        ? ", or raise the string-variable-limit to at least " + resultLength + " (at most "
                                + MAX_STRING_VARIABLE_LIMIT + ")"
                        : "")
                + ".";
        if (configuration == null) {
            throw new GraphException(refusal + " (no process engine configuration is active)");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new GraphException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new GraphException(refusal, e);
        }
    }

    private static ObjectValue objectValue(String text) {
        return Variables.objectValue(text)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
    }
}
