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
 * Copied from connectors/ssh (internal/LongText.java) of this repository, which copied it from connectors/notion, which
 * copied it from connectors/ai-llm.
 * Changes: package, the connector exceptions and messages, value() and the map/list check left out (only scalar
 * text is stored).
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobRefusedException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * Turns text into variable values the engine can store: the one place the log tail and every other text the worker
 * writes passes through. A string variable is stored in a VARCHAR(4000) column (NVARCHAR2(2000) on Oracle); the
 * connector's {@code string-variable-limit} says which. A longer text would fail at flush time with a database
 * error, after the Job ran. Such text is stored as an object value in the JSON data format (a byte array row
 * instead), which reads back as the same {@code String} in expressions and delegates. That needs a JSON serializer
 * in the engine (Spin JSON, {@code operaton-engine-plugin-spin} with {@code operaton-spin-dataformat-json-jackson});
 * without one the call fails with an explanation instead of the database error.
 *
 * <p>Copied from the SSH connector of this repository (self-contained extensions share no code), which copied it
 * from the Notion connector, which copied it from the AI LLM connector, which ported it from CIB seven's {@code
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
     * Refuses, before the Job is created, a call whose log tail may need a JSON serializer the engine does not have:
     * a failure to store the tail after the Job ran would make every retry of the step find the finished Job again.
     *
     * @param reason why the log tail may not fit a string variable, for the message
     * @throws KubernetesJobRefusedException when the engine has no JSON serializer
     */
    public static void requireStorable(ProcessEngineConfigurationImpl configuration, String reason) {
        ObjectValue probe = Variables.objectValue("probe")
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = "Refused the Kubernetes Job before it was created: " + reason
                + ", and a failure to store the log tail after the Job ran could not be retried, so this needs the"
                + " Spin JSON serializer in the engine. Add operaton-engine-plugin-spin and"
                + " operaton-spin-dataformat-json-jackson, or lower logTailChars to the string-variable-limit.";
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(probe) == null) {
                throw new KubernetesJobRefusedException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new KubernetesJobRefusedException(refusal + " (" + e.getMessage() + ")");
        }
    }

    private static void requireSerializer(
            ObjectValue value, ProcessEngineConfigurationImpl configuration, String what) {
        try {
            if (configuration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new KubernetesJobConnectorException(missingSerializer(what));
            }
        } catch (ProcessEngineException e) {
            throw new KubernetesJobConnectorException(missingSerializer(what), e);
        }
    }

    private static String missingSerializer(String what) {
        return "Cannot store " + what + ": the engine has no serializer for the data format application/json. "
                + "Add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson, "
                + "or lower logTailChars.";
    }
}
