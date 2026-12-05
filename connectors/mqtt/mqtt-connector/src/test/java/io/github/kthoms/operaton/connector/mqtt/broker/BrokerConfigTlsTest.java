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
package io.github.kthoms.operaton.connector.mqtt.broker;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BrokerConfigTlsTest {

    private static BrokerConfig.Builder broker() {
        return BrokerConfig.builder("b", "localhost");
    }

    @Test
    void aStorePasswordWithoutItsStoreIsRefused() {
        assertThatThrownBy(() -> broker().tls(new BrokerConfig.Tls(true, null, null, "pw", null, null, "PKCS12"))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("trust store password is set, but no trustStore")
                .hasMessageNotContaining("pw'");
        assertThatThrownBy(() -> broker().tls(new BrokerConfig.Tls(true, null, null, null, null, "pw", "PKCS12"))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("key store password is set, but no keyStore");
    }
}
