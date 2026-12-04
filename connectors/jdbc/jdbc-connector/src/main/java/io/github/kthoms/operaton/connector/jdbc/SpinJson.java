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
package io.github.kthoms.operaton.connector.jdbc;

/** The only class that touches Spin, so that Spin is needed only for {@code resultAs=json}. */
final class SpinJson {

    private SpinJson() {}

    static Object parse(String json) {
        try {
            return org.operaton.spin.Spin.JSON(json);
        } catch (NoClassDefFoundError e) {
            throw new JdbcConnectorException(
                    "resultAs=json needs Operaton Spin (operaton-spin-core and operaton-spin-dataformat-json-jackson)"
                            + " on the classpath",
                    e);
        }
    }
}
