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
 * Changes: the DocuSign exception and messages, the package; jsonValue() and requireStorable() left out (the
 * delegates store no maps or lists, and every DocuSign operation is safe to repeat, so a failure to store a result
 * after the call repeats nothing on the job retry).
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import io.github.kthoms.operaton.connector.docusign.DocusignException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns DocuSign text into variable values the engine can store: the one place every text variable the delegates
 * write from DocuSign data passes through. A string variable is stored in the engine's text column
 * ACT_RU_VARIABLE.TEXT_, NVARCHAR2(2000) on Oracle and 4000 characters wide on the other databases; a longer text
 * would fail at flush time with a database error. Text over the configured limit ({@code string-variable-limit},
 * default 2000) is stored as an object value in the JSON data format (a byte array row instead), which reads back as
 * the same {@code String} in expressions and delegates. That needs a JSON serializer in the engine (Spin JSON,
 * {@code operaton-engine-plugin-spin} with {@code operaton-spin-dataformat-json-jackson}); without one the task fails
 * with an explanation instead of the database error. Not API. Stateless.
 */
public final class LongText {

    /** Default longest string stored as a string variable: the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private LongText() {}

    /**
     * A value for text: the string itself, or a JSON object value if it is longer than {@code limit}.
     *
     * @param limit the longest text stored as a string ({@code string-variable-limit})
     * @throws DocusignException when the text is longer and the engine has no JSON serializer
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
                "a text of " + text.length() + " characters (more than " + limit + ", the string-variable-limit)");
        return value;
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new DocusignException(
                    "docusign: cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new DocusignException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new DocusignException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "docusign: cannot store " + what + ": the engine has no serializer for the data format"
                + " application/json. Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson,"
                + " or raise string-variable-limit (at most " + MAX_STRING_VARIABLE_LIMIT + ").";
    }
}
