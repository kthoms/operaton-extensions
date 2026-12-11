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

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The registry validates and uses a snapshot of the caller's {@link MongoConnectionProperties}: a later setter call or
 * property refresh on the caller's object must not reach the client or the connection defaults.
 */
class MongoConnectionPropertiesCopyTest {

    /** Every instance field must be copied, or the registry would run with that field's default instead. */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        MongoConnectionProperties original = new MongoConnectionProperties();
        MongoConnectionProperties defaults = new MongoConnectionProperties();
        int fields = 0;
        for (Field field : MongoConnectionProperties.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field, field.get(defaults));
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        MongoConnectionProperties copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(19);
        for (Field field : MongoConnectionProperties.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
    }

    @Test
    void changingTheCallersPropertiesAfterConstructionDoesNotChangeWhatTheRegistryUses() {
        MongoConnectionProperties original = new MongoConnectionProperties();
        original.setUri("mongodb://localhost:27999/shop");
        original.setDefaultMaxDocuments(50);
        original.setDefaultTimeout(Duration.ofSeconds(7));
        try (MongoClientRegistry registry = new MongoClientRegistry(Map.of("default", original), Map.of())) {
            original.setDatabase("other");
            original.setDefaultMaxDocuments(-1);
            original.setDefaultTimeout(Duration.ofSeconds(-1));
            original.setAllowServerSideJavaScript(true);
            original.setAllowWriteStages(true);

            MongoClientRegistry.Connection used = registry.connection("default");

            assertThat(used.database()).isEqualTo("shop");
            assertThat(used.defaultMaxDocuments()).isEqualTo(50);
            assertThat(used.defaultTimeout()).isEqualTo(Duration.ofSeconds(7));
            assertThat(used.allowServerSideJavaScript()).isFalse();
            assertThat(used.allowWriteStages()).isFalse();
        }
    }

    private static Object nonDefault(Field field, Object defaultValue) {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "changed-" + field.getName();
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == int.class || type == Integer.class) {
            return 7;
        }
        if (type == boolean.class) {
            return !(boolean) defaultValue;
        }
        if (type == Boolean.class) {
            return Boolean.TRUE.equals(defaultValue) ? Boolean.FALSE : Boolean.TRUE;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }
}
