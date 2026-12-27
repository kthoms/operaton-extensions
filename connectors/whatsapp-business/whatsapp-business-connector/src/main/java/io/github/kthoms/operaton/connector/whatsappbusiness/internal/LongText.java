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
 * Copied from connectors/telegram (internal/LongText.java) of this repository, which copied it from
 * connectors/aws-dynamodb, which copied it from
 * connectors/ai-llm.
 * Changes: Operaton packages, the check for a JSON serializer, a configurable limit
 * (string-variable-limit, default 2000), the WhatsApp Business exception and messages.
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.internal;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns text into variable values the engine can store: the one place every String variable the
 * WhatsApp Business connector writes passes through. A string variable is stored in the engine's text column
 * ACT_RU_VARIABLE.TEXT_, NVARCHAR2(2000) on Oracle and 4000 characters wide on the other supported databases
 * (the engine's create scripts); a longer value would fail at flush time with a database error, roll the
 * transaction back and let the job retry repeat the external call. Text over the configured limit
 * (string-variable-limit, default 2000) is stored as an object value in the JSON data format (a byte array row
 * instead), which reads back as the same {@code String} in expressions and delegates. That needs a JSON
 * serializer in the engine (Spin JSON, {@code operaton-engine-plugin-spin} with
 * {@code operaton-spin-dataformat-json-jackson}); without one the call fails with an explanation instead of the
 * database error. Stateless.
 *
 * <p>Copied from connectors/aws-dynamodb of this repository (self-contained extensions share no code), which
 * copied it from the AI LLM connector, which ported it from CIB seven's {@code AgentResponseImpl}.
 */
public final class LongText {

    /** Default longest string stored as a string variable: the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private LongText() {}

    /**
     * The engine has no serializer for the JSON data format. A subtype so that a caller that already got the
     * confirmation of the remote system (ERR-9) can tell this failure from every other one.
     */
    public static final class MissingSerializerException extends WhatsappBusinessException {
        private static final long serialVersionUID = 1L;

        MissingSerializerException(String message) {
            super(message);
        }

        MissingSerializerException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Checks a configured limit.
     *
     * @return the limit
     * @throws WhatsappBusinessException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public static int checkLimit(int limit) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new WhatsappBusinessException(
                    "string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
                            + ", was " + limit + ": the engine stores a string variable in ACT_RU_VARIABLE.TEXT_, "
                            + "2000 characters on Oracle and 4000 on the other databases; no supported database stores more");
        }
        return limit;
    }

    /**
     * A value for a result value: text through {@link #textValue}, everything else (numbers, booleans, maps,
     * lists, {@code null}) as it is.
     *
     * @param limit the longest text stored as a string, see {@link #checkLimit}
     */
    public static Object value(Object result, int limit, ProcessEngineConfigurationImpl configuration) {
        if (result instanceof String text) {
            return textValue(text, limit, configuration);
        }
        return result;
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
                "a text of " + text.length() + " characters (more than " + limit + ", the string-variable-limit)");
        return value;
    }

    /**
     * Refuses, before the call, an operation that changes the remote system when the engine has no JSON
     * serializer: its result may need one to be stored, and a failure after the change would make every job
     * retry repeat it.
     *
     * @param operation what is refused, for the message
     * @param reason why the result may not fit a string variable, for the message
     * @param resultLength the length of the longest result text; the limit can be raised to it when it is at
     *     most {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public static void requireStorable(
            ProcessEngineConfigurationImpl configuration, String operation, String reason, int resultLength) {
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = "Refused the WhatsApp Business operation '" + operation + "' before the call: " + reason
                + ", and a failure to store the result after the remote system changed something would make every"
                + " retry repeat the change, so this operation needs the Spin JSON serializer in the engine. Add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson"
                + (resultLength <= MAX_STRING_VARIABLE_LIMIT
                        ? ", or raise the string-variable-limit to at least " + resultLength + " (at most "
                                + MAX_STRING_VARIABLE_LIMIT + ")"
                        : "")
                + ".";
        if (configuration == null) {
            throw new WhatsappBusinessException(refusal + " (no process engine configuration is active)");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new WhatsappBusinessException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new WhatsappBusinessException(refusal, e);
        }
    }

    /**
     * Fails when the engine has no serializer for the JSON data format. For a component that stores text it does not
     * control the length of (a customer's reply, up to 4096 characters, more than the largest string variable): it
     * checks at startup instead of dropping the first long text later.
     *
     * @param purpose what needs the serializer, for the message
     * @throws WhatsappBusinessException when there is none
     */
    public static void requireJsonSerializer(ProcessEngineConfigurationImpl configuration, String purpose) {
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = purpose + " needs a serializer for the data format application/json in the engine: add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson to the engine.";
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new WhatsappBusinessException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new WhatsappBusinessException(refusal, e);
        }
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new WhatsappBusinessException("Cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new MissingSerializerException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new MissingSerializerException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Raise the string-variable-limit (at most " + MAX_STRING_VARIABLE_LIMIT + ") or add Spin JSON "
                + "(operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson).";
    }
}
