/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest.example;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.client.javarest.ApiClient;
import io.github.kthoms.operaton.client.javarest.OperatonClientConfig;
import io.github.kthoms.operaton.client.javarest.api.HistoricActivityInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.model.HistoricActivityInstanceDto;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** The example end to end against a real engine: the order is approved, shipped and finished, and the second completion fails. */
@Testcontainers
class OrderApprovalExampleIT {

    @Container
    static final GenericContainer<?> ENGINE = new GenericContainer<>(
                    DockerImageName.parse("operaton/operaton:" + System.getProperty("operaton.version", "2.2.2")))
            .withExposedPorts(8080)
            .withTmpFs(java.util.Map.of(
                    "/tmp", "rw,mode=1777",
                    "/operaton/operaton-h2-default", "rw,uid=1000,gid=1000,mode=0755",
                    "/operaton/logs", "rw,uid=1000,gid=1000,mode=0755"))
            .waitingFor(
                    Wait.forHttp("/engine-rest/version").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(4)));

    /**
     * The image's invoice demo moves the engine's clock back by days while it starts, after /engine-rest already answers: wait
     * once until the historic invoice instances are more than 0 and unchanged for 3 s, bounded, before the test compares times.
     */
    @org.junit.jupiter.api.BeforeAll
    static void awaitTheDemoData() {
        io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi history =
                new io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi(client());
        java.util.concurrent.atomic.AtomicInteger last = new java.util.concurrent.atomic.AtomicInteger(-1);
        java.util.concurrent.atomic.AtomicLong stableSince =
                new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        org.awaitility.Awaitility.await("the invoice demo data of the engine image")
                .atMost(Duration.ofMinutes(2))
                .pollInterval(Duration.ofMillis(250))
                .until(() -> {
                    int count = history.getHistoricProcessInstances(io.github.kthoms.operaton.client.javarest.api
                                    .HistoricProcessInstanceApi.APIGetHistoricProcessInstancesRequest.newBuilder()
                                    .processDefinitionKey("invoice")
                                    .build())
                            .size();
                    if (count != last.getAndSet(count)) {
                        stableSince.set(System.nanoTime());
                    }
                    return count > 0
                            && System.nanoTime() - stableSince.get()
                                    >= Duration.ofSeconds(3).toNanos();
                });
    }

    private static ApiClient client() {
        return OperatonClientConfig.builder()
                .baseUrl("http://" + ENGINE.getHost() + ":" + ENGINE.getMappedPort(8080) + "/engine-rest")
                // plain http is refused for a host that is not this machine; the container of a remote Docker is such a
                // host
                .allowInsecureHttp(!(ENGINE.getHost().equals("localhost")
                        || ENGINE.getHost().startsWith("127.")))
                .build()
                .apiClient();
    }

    @Test
    void theOrderIsApprovedShippedAndFinished() throws Exception {
        ApiClient client = client();

        OrderApprovalExample.Result result = OrderApprovalExample.run(client);

        // the process instance ran to the end event "Order shipped" and left no running instance behind
        List<HistoricActivityInstanceDto> activities = new HistoricActivityInstanceApi(client)
                .getHistoricActivityInstances(
                        HistoricActivityInstanceApi.APIGetHistoricActivityInstancesRequest.newBuilder()
                                .processInstanceId(result.processInstanceId())
                                .sortBy("occurrence")
                                .sortOrder("asc")
                                .build());
        assertThat(activities)
                .extracting(HistoricActivityInstanceDto::getActivityId)
                .containsExactly("OrderReceived", "ReviewOrder", "OrderApproved", "ShipOrder", "OrderShipped");
        assertThat(new ProcessInstanceApi(client)
                        .getProcessInstances(ProcessInstanceApi.APIGetProcessInstancesRequest.newBuilder()
                                .processInstanceIds(result.processInstanceId())
                                .build()))
                .isEmpty();

        assertThat(result.finalState()).isEqualTo("COMPLETED");
        assertThat(result.businessKey()).startsWith("order-");
        assertThat(result.dueDate()).isNotNull();
        assertThat(result.historyVariables())
                .containsEntry("customer", "ACME Corp.")
                .containsEntry("amount", 1299.90)
                .containsEntry("items", 3)
                .containsEntry("approved", true);
    }

    @Test
    void completingAFinishedTaskAgainIsRaisedWithTheEnginesTypeAndMessage() throws Exception {
        OrderApprovalExample.Result result = OrderApprovalExample.run(client());

        assertThat(result.errorOnCompletingAgain().getCode()).isEqualTo(500);
        assertThat(result.errorOnCompletingAgain().getEngineErrorType()).isEqualTo("RestException");
        assertThat(result.errorOnCompletingAgain().getEngineErrorMessage())
                .contains("Cannot complete task")
                .contains("task is null");
    }
}
