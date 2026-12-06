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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Registry lookup on a thread without an engine command. Operaton 2.0 and 2.1 return null from
 * {@code Context.getProcessEngineConfiguration()} there and 2.2 throws; the lookup must behave the same on all of them.
 */
class MongoConnectorsOutsideCommandTest {

    @Test
    void usesTheSharedRegistryOutsideACommand() {
        MongoConnectionProperties properties = new MongoConnectionProperties();
        properties.setUri("mongodb://localhost:27999/shop");
        try (MongoClientRegistry shared = new MongoClientRegistry(Map.of("default", properties), Map.of())) {
            MongoConnectors.setShared(shared);
            try {
                assertThat(MongoConnectors.current()).isSameAs(shared);
            } finally {
                MongoConnectors.clearShared(shared);
            }
        }
    }

    @Test
    void failsWithTheConnectorsOwnExceptionWhenNothingIsSet() {
        assertThatThrownBy(MongoConnectors::current)
                .isExactlyInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("outside a process engine and no shared registry set");
    }
}
