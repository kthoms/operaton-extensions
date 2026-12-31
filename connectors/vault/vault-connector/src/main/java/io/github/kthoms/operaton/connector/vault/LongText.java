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
 * Copied from connectors/notion (delegate/LongText.java) of this repository, which copied it from connectors/ai-llm,
 * which ported it.
 * Changes: Operaton packages, the Vault exception and messages, the configurable limit
 * (string-variable-limit, default 2000, at most 4000) with checkLimit; the JSON object value for a longer text
 * (textValue, value, requireStorable and the serializer check) left out, because a connector's response goes through
 * the output mapping, which stores the plain string; requireWithin refuses a longer text instead.
 */
package io.github.kthoms.operaton.connector.vault;

/**
 * Keeps the text results of a connector call storable: the one place the ciphertext, signature and HMAC of a call pass
 * through. A connector's response reaches process variables only through output mappings, which evaluate {@code
 * ${ciphertext}} to the plain string and store it as a string variable. That is the engine's text column
 * ({@code ACT_RU_VARIABLE.TEXT_}): NVARCHAR2(2000) on Oracle, 4000 characters wide on the other supported databases. A
 * longer value would fail at flush time with a database error, which rolls the transaction back and lets the job retry
 * run the Vault call again. The connection's {@code string-variable-limit} (default 2000) says how long a text may be;
 * a longer one fails the call with an explanation instead (a JSON object value, as delegates store it, would not
 * survive the output mapping). Stateless.
 *
 * <p>Copied from connectors/notion of this repository (self-contained extensions share no code), which copied it from
 * the AI LLM connector, which ported it from CIB seven's {@code AgentResponseImpl}.
 */
final class LongText {

    /** Default longest string stored as a string variable: the width of the text column on Oracle. */
    static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** Largest allowed limit: the width of the text column on every other supported database. */
    static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private LongText() {}

    /**
     * Checks a configured limit.
     *
     * @return the limit
     * @throws VaultConnectorException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    static int checkLimit(int limit, String where) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new VaultConnectorException(where + "string-variable-limit must be between 1 and "
                    + MAX_STRING_VARIABLE_LIMIT + ", was " + limit);
        }
        return limit;
    }

    /**
     * Refuses a result text that a string variable cannot hold. The message names the result and the lengths, never
     * the text.
     *
     * @param operation the connector id
     * @param name the result, for example {@code ciphertext}
     * @param text the text
     * @param limit the connection's string-variable-limit
     * @return {@code text}
     * @throws VaultConnectorException when {@code text} is longer than {@code limit}
     */
    static String requireWithin(String operation, String name, String text, int limit) {
        if (text != null && text.length() > limit) {
            throw new VaultConnectorException(operation + ": the result '" + name + "' has " + text.length()
                    + " characters, more than the string-variable-limit of " + limit + " (the width of a string"
                    + " variable; at most " + MAX_STRING_VARIABLE_LIMIT
                    + "). The Vault call was made but stores no data"
                    + " in Vault; encrypt a shorter value, or raise the string-variable-limit of the connection if the"
                    + " engine database allows it");
        }
        return text;
    }
}
