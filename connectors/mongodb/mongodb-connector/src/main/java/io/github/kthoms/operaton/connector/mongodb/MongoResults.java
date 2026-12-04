/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mongodb;

import io.github.kthoms.operaton.connector.mongodb.internal.JsonWriter;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.BpmnError;

/** Shapes the documents of a {@code find} or {@code aggregate} into the value of the {@code result} output. */
public final class MongoResults {

    /** What the database returned: at most the limit's documents, and whether there were more. */
    public record Fetched(List<Map<String, Object>> documents, boolean more) {}

    /** The shaped value, the number of documents in it and whether it is cut short. */
    public record Shaped(Object value, int count, boolean truncated) {}

    private MongoResults() {}

    /**
     * @param format shape of the value; {@code SINGLE_DOCUMENT} expects the fetch to have been limited to one document
     * @param truncate {@code LIST}: more documents than the limit return the first ones with {@code truncated=true}
     *     instead of failing
     * @param allowEmpty {@code SINGLE_DOCUMENT}: an empty result yields {@code null} instead of failing
     * @param errorCode if set, an empty result throws a {@link BpmnError} with this code (for modelled business errors,
     *     takes precedence over {@code allowEmpty})
     * @param json represent the value as Spin JSON; needs Spin on the classpath
     * @param decimalsAsStrings JSON only: write decimals as strings instead of JSON numbers
     * @param limit the document limit that was applied ({@code 0} none), for the message
     */
    public static Shaped shape(
            Fetched fetched,
            ResultFormat format,
            boolean truncate,
            boolean allowEmpty,
            String errorCode,
            boolean json,
            boolean decimalsAsStrings,
            int limit) {
        List<Map<String, Object>> documents = fetched.documents();
        if (documents.isEmpty() && errorCode != null && !errorCode.isBlank()) {
            throw new BpmnError(errorCode, "The operation returned no documents");
        }
        Object value;
        int count;
        boolean truncated = false;
        switch (format) {
            case LIST -> {
                if (fetched.more() && !truncate) {
                    throw new MongoConnectorException("The operation returned more than " + limit
                            + " documents; raise maxDocuments, or set truncate=true to keep the first " + limit);
                }
                truncated = fetched.more();
                value = documents;
                count = documents.size();
            }
            case SINGLE_DOCUMENT -> {
                if (fetched.more()) {
                    throw new MongoConnectorException(
                            "The operation returned more than one document, but a single document was expected");
                }
                if (documents.isEmpty()) {
                    if (!allowEmpty) {
                        throw new MongoConnectorException("The operation returned no document, but a single document"
                                + " was expected; set allowEmpty=true to accept an empty result");
                    }
                    return new Shaped(null, 0, false);
                }
                value = documents.get(0);
                count = 1;
            }
            default -> throw new IllegalStateException("unreachable: " + format);
        }
        if (!json) {
            return new Shaped(value, count, truncated);
        }
        return new Shaped(SpinJson.parse(JsonWriter.write(value, decimalsAsStrings)), count, truncated);
    }
}
