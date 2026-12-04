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
package io.github.kthoms.operaton.connector.mongodb.example;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Runs the order-intake process end to end: PostgreSQL for the engine, MongoDB (seeded by the init script) for the data. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> mongo = new GenericContainer<>("mongo:8")
            .withEnv("MONGO_INITDB_ROOT_USERNAME", "operaton")
            .withEnv("MONGO_INITDB_ROOT_PASSWORD", "operaton")
            .withEnv("MONGO_INITDB_DATABASE", "business")
            .withExposedPorts(27017)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("initdb", "01-business.js")),
                    "/docker-entrypoint-initdb.d/01-business.js")
            // the init phase starts a temporary server first, so the final one is the second
            .waitingFor(Wait.forLogMessage(".*[Ww]aiting for connections.*", 2));

    @DynamicPropertySource
    static void businessDatabase(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.mongodb.connections.default.uri",
                () -> "mongodb://%s:%d/business?authSource=admin"
                        .formatted(mongo.getHost(), mongo.getMappedPort(27017)));
    }

    static MongoClient client;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    private static MongoClient client() {
        if (client == null) {
            client = MongoClients.create("mongodb://operaton:operaton@%s:%d/?authSource=admin"
                    .formatted(mongo.getHost(), mongo.getMappedPort(27017)));
        }
        return client;
    }

    @AfterAll
    static void closeClient() {
        if (client != null) {
            client.close();
        }
    }

    private MongoCollection<Document> orders() {
        return client().getDatabase("business").getCollection("orders");
    }

    private MongoCollection<Document> customers() {
        return client().getDatabase("business").getCollection("customers");
    }

    @BeforeEach
    void resetOrders() {
        orders().deleteMany(new Document());
        customers()
                .updateMany(
                        new Document(),
                        new Document(
                                "$set",
                                new Document("orderCount", 0).append("totalOrdered", new Decimal128(BigDecimal.ZERO))));
    }

    private ProcessInstance order(String customerId, String total) {
        return order("ORD-" + UUID.randomUUID(), customerId, total);
    }

    private ProcessInstance order(String orderNumber, String customerId, String total) {
        return runtimeService.startProcessInstanceByKey(
                "order-intake",
                Map.of(
                        "orderNumber",
                        orderNumber,
                        "customerId",
                        customerId,
                        "orderTotal",
                        new BigDecimal(total),
                        "items",
                        List.of(Map.of("sku", "KB-1", "qty", 2), Map.of("sku", "MS-9", "qty", 1))));
    }

    private String endEvent(ProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .filter(id -> id.equals("orderPlaced") || id.startsWith("rejected"))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void ordersOfAnActiveCustomerWithinTheLimitArePlaced() {
        ProcessInstance instance = order("ORD-1", "C-1000", "1234.50");

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("orderPlaced");
        assertThat(orders().countDocuments()).isEqualTo(1);
        Document order = orders().find().first();
        assertThat(order.getString("customerId")).isEqualTo("C-1000");
        assertThat(order.getString("status")).isEqualTo("PLACED");
        assertThat(order.get("total", Decimal128.class).bigDecimalValue()).isEqualByComparingTo("1234.50");
        assertThat(order.getList("items", Document.class)).hasSize(2);
        assertThat(order.getString("_id")).isEqualTo("ORD-1");

        Document customer = customers().find(new Document("_id", "C-1000")).first();
        assertThat(customer.getInteger("orderCount")).isEqualTo(1);
        assertThat(customer.get("totalOrdered", Decimal128.class).bigDecimalValue())
                .isEqualByComparingTo("1234.50");
    }

    @Test
    void severalOrdersAccumulateOnTheCustomer() {
        order("C-1000", "100.10");
        order("C-1000", "200.20");

        Document customer = customers().find(new Document("_id", "C-1000")).first();
        assertThat(customer.getInteger("orderCount")).isEqualTo(2);
        assertThat(customer.get("totalOrdered", Decimal128.class).bigDecimalValue())
                .isEqualByComparingTo("300.30");
    }

    @Test
    void runningTheSameOrderAgainIsRetrySafe() {
        // a job retry or a restart after an incident runs the same steps with the same inputs again
        order("ORD-RETRY", "C-1000", "100.10");
        ProcessInstance again = order("ORD-RETRY", "C-1000", "100.10");

        assertThat(endEvent(again)).isEqualTo("orderPlaced");
        assertThat(orders().countDocuments(new Document("_id", "ORD-RETRY"))).isEqualTo(1);
        assertThat(orders().countDocuments()).isEqualTo(1);
        Document customer = customers().find(new Document("_id", "C-1000")).first();
        assertThat(customer.getInteger("orderCount")).isEqualTo(1);
        assertThat(customer.get("totalOrdered", Decimal128.class).bigDecimalValue())
                .isEqualByComparingTo("100.10");
    }

    @Test
    void unknownCustomersAreRejectedWithoutWritingAnOrder() {
        ProcessInstance instance = order("C-9999", "10.00");

        assertThat(endEvent(instance)).isEqualTo("rejectedUnknown");
        assertThat(orders().countDocuments()).isZero();
    }

    @Test
    void anInjectionAttemptInTheCustomerIdIsJustAnUnknownCustomer() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "order-intake",
                Map.of(
                        "orderNumber",
                        "ORD-INJ",
                        "customerId",
                        "{\"$ne\": null}",
                        "orderTotal",
                        new BigDecimal("10.00"),
                        "items",
                        List.of()));

        assertThat(endEvent(instance)).isEqualTo("rejectedUnknown");
        assertThat(orders().countDocuments()).isZero();
    }

    @Test
    void inactiveCustomersAreRejected() {
        ProcessInstance instance = order("C-2000", "10.00");

        assertThat(endEvent(instance)).isEqualTo("rejectedUnknown");
        assertThat(orders().countDocuments()).isZero();
    }

    @Test
    void ordersAboveTheCreditLimitAreRejected() {
        ProcessInstance instance = order("C-3000", "100.01");

        assertThat(endEvent(instance)).isEqualTo("rejectedLimit");
        assertThat(orders().countDocuments()).isZero();
    }
}
