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
package io.github.kthoms.operaton.plugin.idempotentstart.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.DuplicateProcessInstanceException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the order intake end to end against PostgreSQL: the shop posts orders over HTTP, retries them, posts the
 * same order from several threads at once and posts it again after it was accepted. Every order number gets one
 * order process; every repeated post is answered with 409 and the existing process instance. A duplicate start inside
 * a surrounding Spring transaction rolls that transaction back.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class OrderIntakeIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> post(String json) throws IOException, InterruptedException {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/orders"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postOrder(String orderNumber) throws IOException, InterruptedException {
        return post("{\"orderNumber\":\"" + orderNumber + "\",\"customer\":\"ACME Corp\",\"amount\":149.9}");
    }

    private ProcessInstance orderProcess(String orderNumber) {
        return runtimeService
                .createProcessInstanceQuery()
                .processDefinitionKey(OrderController.PROCESS)
                .processInstanceBusinessKey(orderNumber)
                .singleResult();
    }

    private long orderProcesses(String orderNumber) {
        return historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey(OrderController.PROCESS)
                .processInstanceBusinessKey(orderNumber)
                .count();
    }

    private void accept(String orderNumber) {
        Task review = taskService
                .createTaskQuery()
                .processInstanceBusinessKey(orderNumber)
                .taskDefinitionKey("reviewOrder")
                .taskCandidateUser("alice")
                .singleResult();
        taskService.complete(review.getId());
    }

    @Test
    void anOrderIsTakenOnceAndARetryIsAConflictWithTheExistingOrder() throws Exception {
        String orderNumber = "SO-" + UUID.randomUUID();

        HttpResponse<String> created = postOrder(orderNumber);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        ProcessInstance order = orderProcess(orderNumber);
        assertThat(created.body()).contains("\"processInstanceId\":\"" + order.getId() + "\"");
        assertThat(runtimeService.getVariable(order.getId(), "customer")).isEqualTo("ACME Corp");

        // the shop's call timed out on its side: it posts the same order again
        HttpResponse<String> retry = postOrder(orderNumber);
        assertThat(retry.statusCode()).as(retry.body()).isEqualTo(409);
        assertThat(retry.body())
                .contains("\"existingProcessInstanceId\":\"" + order.getId() + "\"")
                .contains("\"existingEnded\":false");
        assertThat(orderProcesses(orderNumber)).isEqualTo(1);

        // alice accepts the order; within 24 hours the number is still taken
        accept(orderNumber);
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(order.getId())
                        .singleResult()
                        .getEndActivityId())
                .isEqualTo("orderAccepted");
        HttpResponse<String> late = postOrder(orderNumber);
        assertThat(late.statusCode()).as(late.body()).isEqualTo(409);
        assertThat(late.body())
                .contains("\"existingProcessInstanceId\":\"" + order.getId() + "\"")
                .contains("\"existingEnded\":true");
        assertThat(orderProcesses(orderNumber)).isEqualTo(1);
    }

    @Test
    void theSameOrderPostedConcurrentlyStartsOneOrderProcess() throws Exception {
        String orderNumber = "SO-" + UUID.randomUUID();
        int shops = 8;
        ExecutorService pool = Executors.newFixedThreadPool(shops);
        try {
            CyclicBarrier barrier = new CyclicBarrier(shops);
            List<Future<HttpResponse<String>>> posts = new ArrayList<>();
            for (int i = 0; i < shops; i++) {
                posts.add(pool.submit(() -> {
                    barrier.await(30, TimeUnit.SECONDS);
                    return postOrder(orderNumber);
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<HttpResponse<String>> post : posts) {
                statuses.add(post.get(60, TimeUnit.SECONDS).statusCode());
            }

            assertThat(statuses)
                    .containsOnly(201, 409)
                    .filteredOn(s -> s == 201)
                    .hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(orderProcesses(orderNumber)).isEqualTo(1);
        assertThat(orderProcess(orderNumber)).isNotNull();
    }

    @Test
    void aDuplicateInsideASurroundingTransactionRollsThatTransactionBack() throws Exception {
        String orderNumber = "SO-" + UUID.randomUUID();
        assertThat(postOrder(orderNumber).statusCode()).isEqualTo(201);
        String other = "SO-" + UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // the caller catches the refusal, but the engine's transaction joined the surrounding one and marked it
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    runtimeService.startProcessInstanceByKey(OrderController.PROCESS, other);
                    assertThatThrownBy(() ->
                                    runtimeService.startProcessInstanceByKey(OrderController.PROCESS, orderNumber))
                            .isInstanceOf(DuplicateProcessInstanceException.class);
                }))
                .isInstanceOf(UnexpectedRollbackException.class);

        assertThat(orderProcesses(other)).isZero();
        assertThat(orderProcesses(orderNumber)).isEqualTo(1);
    }

    @Test
    void anOrderWithoutNumberIsRefusedAndStartsNothing() throws Exception {
        long before = runtimeService.createProcessInstanceQuery().count();

        HttpResponse<String> response = post("{\"customer\":\"ACME Corp\",\"amount\":10}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.body()).contains("an order needs an order number");
        assertThat(runtimeService.createProcessInstanceQuery().count()).isEqualTo(before);
    }
}
