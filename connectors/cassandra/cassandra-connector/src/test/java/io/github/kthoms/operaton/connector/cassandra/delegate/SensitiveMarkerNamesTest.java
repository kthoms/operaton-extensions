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
package io.github.kthoms.operaton.connector.cassandra.delegate;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Every word that keeps a marker from being read from a process variable, in the spellings a model uses. */
class SensitiveMarkerNamesTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "apiToken, true",
        "db_password, true",
        "clientSecret, true",
        "callbackUrl, true",
        "userName, true",
        "user_name, true",
        "USERNAME, true",
        "contactPoints, true",
        "contact_points, true",
        "contact-points, true",
        "contact.points, true",
        "deviceId, false",
        "user, false",
        "contact, false",
        "points, false"
    })
    void aMarkerNameIsSensitiveWhenItContainsOneOfTheWords(String name, boolean sensitive) {
        assertThat(AbstractCassandraDelegate.isSensitive(name)).isEqualTo(sensitive);
    }
}
