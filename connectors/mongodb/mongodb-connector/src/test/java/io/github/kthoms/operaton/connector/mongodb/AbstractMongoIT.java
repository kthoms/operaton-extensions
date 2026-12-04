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

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.mongodb.MongoDBContainer;

/** Starts one real MongoDB for the test class (the image is chosen by the subclass) and gives direct access to it. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class AbstractMongoIT {

    static final String DB = "shop";

    MongoDBContainer mongo;
    MongoClientRegistry registry;
    MongoOperations operations;
    MongoClient raw;

    abstract String image();

    @BeforeAll
    void startMongo() {
        mongo = new MongoDBContainer(image());
        mongo.start();
        MongoConnectionProperties properties = new MongoConnectionProperties();
        properties.setUri(mongo.getConnectionString());
        properties.setDatabase(DB);
        registry = new MongoClientRegistry(Map.of("default", properties), Map.of());
        operations = new MongoOperations(registry);
        raw = MongoClients.create(mongo.getConnectionString());
    }

    @AfterAll
    void stopMongo() {
        raw.close();
        registry.close();
        mongo.stop();
    }

    @BeforeEach
    void cleanDatabase() {
        raw.getDatabase(DB).drop();
    }

    com.mongodb.client.MongoCollection<Document> collection(String name) {
        return raw.getDatabase(DB).getCollection(name);
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    Map<String, Object> call(MongoOperation operation, Map<String, Object> inputs) {
        return operations.execute(
                operation, inputs, MongoParameters.resolver(MongoParameters.placeholderValues(inputs)));
    }
}
