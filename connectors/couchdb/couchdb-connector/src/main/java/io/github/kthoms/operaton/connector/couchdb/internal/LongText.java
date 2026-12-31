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
 * Copied from connectors/neo4j (internal/LongText.java) of this repository, which ported it from connectors/ai-llm.
 * Changes: Operaton packages, the CouchDB exception and messages, the limit check names the connection;
 * textValue() and the JSON serializer check left out (a connector's output mapping hands the engine the plain
 * text, so the JSON object-value path does not apply: a text over the limit is refused or left unset);
 * fits() added.
 */
package io.github.kthoms.operaton.connector.couchdb.internal;

import io.github.kthoms.operaton.connector.couchdb.CouchDbConnectorException;

/**
 * The string-variable-limit of the CouchDB connector: the one place that knows how long a text output may be. A
 * string variable is stored in the engine's text column ACT_RU_VARIABLE.TEXT_, NVARCHAR2(2000) on Oracle and 4000
 * characters wide on the other supported databases (the engine's create scripts); a longer value would fail at
 * flush time with a database error, roll the transaction back and let the job retry repeat the external call.
 * The other connectors of this repository store such a text as a JSON object value, which works for a delegate
 * that sets typed variables; a connector's output mappings ({@code ${id}}) hand the engine the plain text, so
 * this connector enforces the limit instead. Stateless.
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
     * @param connection the connection's name, for the message
     * @return the limit
     * @throws CouchDbConnectorException unless it is between 1 and {@value #MAX_STRING_VARIABLE_LIMIT}
     */
    public static int checkLimit(String connection, int limit) {
        if (limit < 1 || limit > MAX_STRING_VARIABLE_LIMIT) {
            throw new CouchDbConnectorException("Connection '" + connection
                    + "': string-variable-limit must be between 1 and " + MAX_STRING_VARIABLE_LIMIT + ", but is "
                    + limit + " (the engine stores a string variable in ACT_RU_VARIABLE.TEXT_: 2000 characters on"
                    + " Oracle, 4000 on the other databases)");
        }
        return limit;
    }

    /** Whether a text of {@code length} characters can be stored as a string variable under {@code limit}. */
    public static boolean fits(int length, int limit) {
        return length <= limit;
    }
}
