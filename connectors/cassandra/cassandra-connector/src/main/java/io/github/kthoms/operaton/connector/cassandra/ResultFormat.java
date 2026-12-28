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
package io.github.kthoms.operaton.connector.cassandra;

import java.util.Arrays;
import java.util.Locale;

/** Shape of the result of {@code cassandra-select}. */
public enum ResultFormat {
    /** A list of rows, each a map from column name to value. An empty result is an empty list. */
    LIST,
    /**
     * The single row as a map. Zero rows fail unless {@code allowEmpty} permits them (result null); several rows always
     * fail.
     */
    SINGLE_ROW;

    public static ResultFormat parse(Object value) {
        if (value instanceof ResultFormat f) {
            return f;
        }
        String text = String.valueOf(value).trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return valueOf(text);
        } catch (IllegalArgumentException e) {
            // the exception is not chained: its text quotes the value
            throw new CassandraConnectorException("Unknown resultFormat; supported: " + Arrays.toString(values()));
        }
    }
}
