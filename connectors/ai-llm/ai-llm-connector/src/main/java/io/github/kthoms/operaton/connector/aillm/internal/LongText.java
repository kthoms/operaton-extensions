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
 * Changes: Operaton packages, the check for a JSON serializer, values for JSON documents, a
 * configurable limit (string-variable-limit, default 2000).
 */
package io.github.kthoms.operaton.connector.aillm.internal;

import io.github.kthoms.operaton.connector.aillm.AiLlmException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns model output into variable values the engine can store. A string variable is stored in the
 * engine's text column ACT_RU_VARIABLE.TEXT_, NVARCHAR2(2000) on Oracle and 4000 characters wide on
 * PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 (the engine's create scripts); a longer answer
 * would fail at flush time with a database error. Text over the configured limit (string-variable-limit,
 * default 2000) is stored as an object value in the JSON data format (a byte array row instead), which reads back as
 * the same {@code String} in expressions and delegates. That needs a JSON serializer in the engine
 * (Spin JSON, {@code operaton-engine-plugin-spin} with {@code operaton-spin-dataformat-json-jackson});
 * without one the call fails with an explanation instead of the database error. Stateless.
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
     * @throws AiLlmException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public static int checkLimit(int limit) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new AiLlmException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                    + ", was " + limit + ": the engine stores a string variable in ACT_RU_VARIABLE.TEXT_, "
                    + "2000 characters on Oracle and 4000 on the other databases; no supported database stores more");
        }
        return limit;
    }

    /**
     * A value for text: the string itself, or a JSON object value if it is longer than {@code limit}.
     *
     * @param limit the longest text stored as a string, see {@link #checkLimit}
     */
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
                "an answer of " + text.length() + " characters (more than " + limit + ", the string-variable-limit)");
        return value;
    }

    /**
     * A value for a parsed JSON document: maps and lists as an object value in the JSON data format
     * (needs a JSON serializer, see above), strings as {@link #textValue}, other scalars as they are.
     */
    public static Object jsonValue(Object document, int limit, ProcessEngineConfigurationImpl configuration) {
        if (document instanceof String text) {
            return textValue(text, limit, configuration);
        }
        if (!(document instanceof java.util.Map<?, ?>) && !(document instanceof java.util.List<?>)) {
            return document;
        }
        ObjectValue value = Variables.objectValue(document)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        requireSerializer(value, configuration, "a JSON object or array (resultFormat 'json')");
        return value;
    }

    /**
     * Refuses, before the call, an operation that may change another system when the engine has no JSON
     * serializer: its answer may need one to be stored, and a failure after the call would make every job
     * retry repeat the change.
     *
     * @param operation what is refused, for the message
     */
    public static void requireStorable(ProcessEngineConfigurationImpl configuration, String operation) {
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = "Refused " + operation + " before the model or any tool was called: the length of the"
                + " answer is unknown before the call, and a failure to store it afterwards would make every retry"
                + " run the tools again, so this operation needs the Spin JSON serializer in the engine. Add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson.";
        if (configuration == null) {
            throw new AiLlmException(refusal + " (no process engine configuration is active)");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new AiLlmException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new AiLlmException(refusal, e);
        }
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new AiLlmException("Cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new AiLlmException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new AiLlmException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, "
                + "or use resultFormat 'string' and a smaller maxTokens.";
    }
}
