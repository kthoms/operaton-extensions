/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.ProcessEngineImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The probes of an order-fulfillment service, as Kubernetes calls them: orders run end to end on PostgreSQL, and the
 * liveness and readiness endpoints answer 200 while the service works and 503 when the job executor is stopped, orders
 * pile up without retries, or the database stops answering (the database container is paused).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // no result cache, so every probe sees the change the test just made (the application default is 5s)
        properties = "operaton.extensions.plugin.health-probes.cache-ttl=0s")
@Testcontainers
class OrderProbesIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    ManagementService managementService;

    @Autowired
    HistoryService historyService;

    @Autowired
    org.operaton.bpm.engine.ProcessEngine engine;

    private final HttpClient http = HttpClient.newHttpClient();

    private record Probe(int status, String body) {}

    private Probe probe(String group) throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health/" + group))
                        .timeout(Duration.ofSeconds(10))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        return new Probe(response.statusCode(), response.body());
    }

    private ProcessInstance order(String businessKey, String sku) {
        return runtimeService.startProcessInstanceByKey("order-fulfillment", businessKey, Map.of("sku", sku));
    }

    @Test
    void aWorkingServiceIsLiveAndReadyAndShipsOrders() throws Exception {
        ProcessInstance order = order("happy-1", "SKU-1");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(order.getId())
                                .completed()
                                .count())
                        .isEqualTo(1));
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(order.getId())
                        .variableName("shipped")
                        .singleResult()
                        .getValue())
                .isEqualTo(true);

        Probe liveness = probe("liveness");
        Probe readiness = probe("readiness");

        assertThat(liveness.status()).isEqualTo(200);
        assertThat(liveness.body()).contains("\"operatonJobExecutor\"").doesNotContain("operatonDatabase");
        assertThat(readiness.status()).isEqualTo(200);
        assertThat(readiness.body())
                .contains(
                        "\"operatonJobExecutor\"",
                        "\"operatonDatabase\"",
                        "\"operatonDeployments\"",
                        "\"operatonFailedJobs\"");
    }

    @Test
    void aStoppedJobExecutorFailsLivenessAndReadiness() throws Exception {
        JobExecutor executor =
                ((ProcessEngineImpl) engine).getProcessEngineConfiguration().getJobExecutor();
        executor.shutdown();
        try {
            Probe liveness = probe("liveness");
            Probe readiness = probe("readiness");

            assertThat(liveness.status()).isEqualTo(503);
            assertThat(liveness.body()).contains("job executor is stopped");
            assertThat(readiness.status()).isEqualTo(503);
        } finally {
            executor.start();
        }

        assertThat(probe("liveness").status()).isEqualTo(200);
        assertThat(probe("readiness").status()).isEqualTo(200);
    }

    @Test
    void ordersThatFailWithoutRetriesFailReadinessAboveTheThreshold() throws Exception {
        List<ProcessInstance> broken = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            broken.add(order("broken-" + i, ValidateOrderDelegate.UNKNOWN_SKU));
            int expected = i;
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> assertThat(managementService
                                    .createJobQuery()
                                    .noRetriesLeft()
                                    .count())
                            .isEqualTo(expected));
            if (i <= 2) {
                assertThat(probe("readiness").status())
                        .as(i + " failed orders, threshold 2")
                        .isEqualTo(200);
            }
        }

        Probe readiness = probe("readiness");
        assertThat(readiness.status()).isEqualTo(503);
        assertThat(readiness.body()).contains("more than 2 jobs without retries left (threshold 2)");
        assertThat(probe("liveness").status())
                .as("stuck orders do not restart the service")
                .isEqualTo(200);

        for (ProcessInstance instance : broken) {
            runtimeService.deleteProcessInstance(instance.getId(), "unknown article");
        }

        assertThat(probe("readiness").status()).isEqualTo(200);
    }

    @Test
    void aDatabaseThatStopsAnsweringFailsReadinessWithinTheTimeoutAndLivenessStaysUp() throws Exception {
        var docker = postgres.getDockerClient();
        docker.pauseContainerCmd(postgres.getContainerId()).exec();
        try {
            long start = System.nanoTime();
            Probe readiness = probe("readiness");
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(readiness.status()).isEqualTo(503);
            assertThat(readiness.body()).contains("timed out after 1000 ms");
            assertThat(elapsed)
                    .as("the probe is bounded by the 1s database time-out")
                    .isLessThan(Duration.ofMillis(2500));
            assertThat(probe("liveness").status())
                    .as("a database outage must not restart the service")
                    .isEqualTo(200);
        } finally {
            docker.unpauseContainerCmd(postgres.getContainerId()).exec();
        }

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(probe("readiness").status()).isEqualTo(200));
    }
}
