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
package io.github.kthoms.operaton.connector.mongodb.spring;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;

/** The Operaton Spring Boot engine picks up the plugin and runs the connector against a real MongoDB. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.mongodb.connections.business.database=shop"
        })
@Testcontainers
class StarterEngineIT {

    @SpringBootApplication
    static class App {}

    @Container
    static MongoDBContainer mongo = new MongoDBContainer("mongo:8");

    @DynamicPropertySource
    static void mongoUri(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.mongodb.connections.business.uri", mongo::getConnectionString);
    }

    @Autowired
    RuntimeService runtimeService;

    @Test
    void connectorRunsInTheSpringBootEngine() {
        try (MongoClient client = MongoClients.create(mongo.getConnectionString())) {
            client.getDatabase("shop")
                    .getCollection("greetings")
                    .insertOne(new Document("_id", 1).append("text", "hello"));
        }

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("id", 1));

        assertThat(runtimeService.getVariable(instance.getId(), "greeting")).isEqualTo("hello");
    }
}
