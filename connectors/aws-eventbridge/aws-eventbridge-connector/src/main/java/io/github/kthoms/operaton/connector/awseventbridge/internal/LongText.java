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
 * Copied from connectors/aws-sqs-sns (internal/LongText.java) of this repository, which ported it via connectors/ai-llm.
 * Changes: Operaton packages, the check for a JSON serializer, a configurable limit
 * (string-variable-limit, default 2000), the exception and messages.
 */
package io.github.kthoms.operaton.connector.awseventbridge.internal;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns text into variable values the engine can store: the one place every String variable the
 * Amazon EventBridge connector writes passes through. A string variable is stored in the engine's text column
 * ACT_RU_VARIABLE.TEXT_, NVARCHAR2(2000) on Oracle and 4000 characters wide on the other supported databases
 * (the engine's create scripts); a longer value would fail at flush time with a database error, roll the
 * transaction back and let the job retry repeat the external call. Text over the configured limit
 * (string-variable-limit, default 2000) is stored as an object value in the JSON data format (a byte array row
 * instead), which reads back as the same {@code String} in expressions and delegates. That needs a JSON
 * serializer in the engine (Spin JSON, {@code operaton-engine-plugin-spin} with
 * {@code operaton-spin-dataformat-json-jackson}); without one the call fails with an explanation instead of the
 * database error. Stateless.
 *
 * <p>Copied from the AWS SQS and SNS connector of this repository (self-contained extensions share no code), which
 * ported it from CIB seven's {@code AgentResponseImpl}.
 */
public final class LongText {

    private static final Logger LOG = LoggerFactory.getLogger(LongText.class);

    /** Default longest string stored as a string variable: the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed limit: the width of the text column on every other supported database. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private LongText() {}

    /**
     * Checks a configured limit.
     *
     * @return the limit
     * @throws AwsEventbridgeException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public static int checkLimit(int limit) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new AwsEventbridgeException("string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT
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
        String refusal = "Refused the Amazon EventBridge operation '" + operation + "' before the call: " + reason
                + ", and a failure to store the result after the remote system changed something would make every"
                + " retry repeat the change, so this operation needs the Spin JSON serializer in the engine. Add"
                + " operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson"
                + (resultLength <= MAX_STRING_VARIABLE_LIMIT
                        ? ", or raise the string-variable-limit to at least " + resultLength + " (at most "
                                + MAX_STRING_VARIABLE_LIMIT + ")"
                        : "")
                + ".";
        if (configuration == null) {
            throw new AwsEventbridgeException(refusal + " (no process engine configuration is active)");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new AwsEventbridgeException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new AwsEventbridgeException(refusal, RedactedCause.of(e));
        }
    }

    /**
     * Whether the engine can store a JSON object value, that is whether it has a serializer for the JSON data format
     * (Spin JSON).
     */
    public static boolean hasJsonSerializer(ProcessEngineConfigurationImpl configuration) {
        if (configuration == null) {
            return false;
        }
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        try {
            return configuration.getVariableSerializers().findSerializerForValue(probe) != null;
        } catch (ProcessEngineException e) {
            // the engine answers "no serializer for this data format" with an exception: that is the answer false, not
            // an error
            LOG.debug("no serializer for the JSON data format: {}", e.getClass().getName());
            return false;
        }
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        if (configuration == null) {
            throw new AwsEventbridgeException("Cannot store " + what + ": no process engine configuration is active");
        }
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new AwsEventbridgeException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new AwsEventbridgeException(missingSerializer(what), RedactedCause.of(e));
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, "
                + "or narrow the result.";
    }
}
