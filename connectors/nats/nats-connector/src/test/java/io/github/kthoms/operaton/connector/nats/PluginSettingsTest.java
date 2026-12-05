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
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Settings of the plugin that are checked when set; no server needed. */
class PluginSettingsTest {

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE})
    void aShutdownTimeoutOfZeroOrLessIsRejected(long millis) {
        assertThatThrownBy(() -> new NatsConnectorPlugin().setShutdownTimeoutMillis(millis))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdownTimeoutMillis must be positive");
    }

    @Test
    void aPositiveShutdownTimeoutIsAccepted() {
        assertThatCode(() -> new NatsConnectorPlugin().setShutdownTimeoutMillis(1))
                .doesNotThrowAnyException();
    }
}
