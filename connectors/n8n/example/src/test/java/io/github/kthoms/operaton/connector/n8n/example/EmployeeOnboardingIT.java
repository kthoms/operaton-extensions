/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the employee-onboarding process end to end against PostgreSQL and a real n8n container. The
 * container imports and activates {@code n8n/onboarding.workflow.json} before it starts; the workflow
 * answers the webhook, signs a callback with a Crypto node and posts it to the application through
 * {@code host.testcontainers.internal}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@Testcontainers
class EmployeeOnboardingIT {

    static final String N8N_IMAGE = "docker.n8n.io/n8nio/n8n:2.50.18";
    static final String WORKFLOW_FILE = "n8n/onboarding.workflow.json";
    /** The callback URL in the workflow file, which the container reaches through the Testcontainers host alias. */
    static final String WORKFLOW_CALLBACK_HOST = "http://host.docker.internal:8080";

    /** The application listens on this port, so that n8n can be told before the application starts. */
    static final int APP_PORT = freePort();

    static {
        org.testcontainers.Testcontainers.exposeHostPorts(APP_PORT);
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> n8n = new GenericContainer<>(N8N_IMAGE)
            .withExposedPorts(5678)
            .withEnv("N8N_ENCRYPTION_KEY", "it-n8n-encryption-key-0123456789")
            .withEnv("N8N_DIAGNOSTICS_ENABLED", "false")
            .withEnv("N8N_VERSION_NOTIFICATIONS_ENABLED", "false")
            .withEnv("N8N_SECURE_COOKIE", "false")
            .withCopyToContainer(Transferable.of(workflow(), 0644), "/home/node/onboarding.workflow.json")
            .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(
                    "sh",
                    "-c",
                    "n8n import:workflow --input=/home/node/onboarding.workflow.json"
                            + " && n8n publish:workflow --id=onboarding01 && exec n8n start"))
            .withLogConsumer(new Slf4jLogConsumer(LoggerFactory.getLogger("n8n")))
            .waitingFor(
                    Wait.forLogMessage(".*Editor is now accessible.*", 1).withStartupTimeout(Duration.ofMinutes(4)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> APP_PORT);
        registry.add("server.address", () -> "0.0.0.0");
        registry.add(
                "operaton.extensions.connector.n8n.base-url",
                () -> "http://" + n8n.getHost() + ":" + n8n.getMappedPort(5678));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    private final HttpClient http = HttpClient.newHttpClient();

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot find a free port", e);
        }
    }

    /** The workflow of the example with its callback URL pointing at this test's application port. */
    private static String workflow() {
        try {
            String json = Files.readString(Path.of(WORKFLOW_FILE), StandardCharsets.UTF_8);
            assertThat(json).contains(WORKFLOW_CALLBACK_HOST);
            return json.replace(WORKFLOW_CALLBACK_HOST, "http://host.testcontainers.internal:" + APP_PORT);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + WORKFLOW_FILE, e);
        }
    }

    private Object historicVariable(String instanceId, String name) {
        var variable = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .variableName(name)
                .singleResult();
        assertThat(variable).as("historic variable %s", name).isNotNull();
        return variable.getValue();
    }

    private HttpResponse<String> unsignedCallback() throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + APP_PORT + "/operaton-n8n/callback"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-001\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void n8nRunsTheWorkflowAndItsSignedCallbackCompletesTheProcess() throws Exception {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "employee-onboarding",
                "emp-001",
                Map.of("workflow", "onboarding", "employee", "Alice Example", "department", "engineering"));

        // n8n answered the webhook with its execution id, which the connector mapped
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("n8nExecutionId")
                        .singleResult()
                        .getValue())
                .asString()
                .matches("[0-9]+");
        // an unsigned callback is refused; whatever n8n does in the meantime, only its signed one counts
        assertThat(unsignedCallback().statusCode()).isEqualTo(401);

        // the workflow signs and posts its callback; n8n retries it until the instance waits for the message
        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("end")
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(historicVariable(instance.getId(), "accountsCreated")).isEqualTo(3L);
        assertThat(historicVariable(instance.getId(), "mailbox")).isEqualTo("alice.example@example.com");
        assertThat(historicVariable(instance.getId(), "idempotencyKey"))
                .isEqualTo(instance.getId() + ":trigger-workflow");
    }

    @Test
    void aWorkflowThatIsNotRegisteredFailsTheStartWithTheHttpStatusAndLeavesNoInstance() {
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey(
                        "employee-onboarding",
                        "emp-404",
                        Map.of("workflow", "broken", "employee", "Bob Example", "department", "sales")))
                .hasStackTraceContaining("n8n trigger failed with HTTP 404")
                .hasStackTraceContaining("not retryable");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("emp-404")
                        .count())
                .isZero();
    }
}
