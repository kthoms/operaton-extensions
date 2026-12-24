/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import com.azure.storage.queue.models.PeekedMessageItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The claim process end to end: a queue message starts it, the assessment request is sent after the commit, the answer
 * on the results queue is correlated with the waiting claim, and the notice goes out. Azurite is the same stand-in, with
 * the same command and image as {@code compose.yaml}, and the same well-known development account as
 * {@code application.yaml}: throwaway credentials.
 */
@SpringBootTest
@Testcontainers
@DirtiesContext
class ClaimProcessIT {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String ACCOUNT = "devstoreaccount1";
    static final String KEY =
            "Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(java.util.Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> azurite = new GenericContainer<>("mcr.microsoft.com/azure-storage/azurite:3.38.0")
            .withCommand("azurite-queue", "--queueHost", "0.0.0.0", "--location", "/data", "--skipApiVersionCheck")
            .withTmpFs(java.util.Map.of("/data", "rw"))
            .withExposedPorts(10001)
            .waitingFor(Wait.forLogMessage(".*Azurite Queue service successfully listens on.*", 1));

    @DynamicPropertySource
    static void azuriteProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.azure-storage-queue.connections.azurite.";
        registry.add(prefix + "endpoint", ClaimProcessIT::endpoint);
    }

    static String endpoint() {
        return "http://" + azurite.getHost() + ":" + azurite.getMappedPort(10001) + "/" + ACCOUNT;
    }

    static QueueClient queue(String name) {
        return new QueueClientBuilder()
                .connectionString("DefaultEndpointsProtocol=http;AccountName=" + ACCOUNT + ";AccountKey=" + KEY
                        + ";QueueEndpoint=" + endpoint() + ";")
                .queueName(name)
                .buildClient();
    }

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    /** Peeks (nothing is hidden from other tests) until a message of the claim is on the queue and returns it. */
    private static JsonNode awaitMessage(String queue, String claimId) {
        return await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(300))
                .until(
                        () -> {
                            try {
                                for (PeekedMessageItem item : queue(queue).peekMessages(32, null, null)) {
                                    JsonNode node = JSON.readTree(item.getMessageText());
                                    if (claimId.equals(node.path("claimId").asText())) {
                                        return node;
                                    }
                                }
                            } catch (RuntimeException e) {
                                // the application creates its queues when it starts: not there yet
                            }
                            return null;
                        },
                        java.util.Objects::nonNull);
    }

    private boolean waiting(String claimId) {
        return runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(claimId)
                        .count()
                == 1;
    }

    @Test
    void anApprovedClaimIsAssessedAndNotified() throws Exception {
        String claimId = "c-" + UUID.randomUUID();
        queue("claim-filed")
                .sendMessage("{\"claimId\":\"%s\",\"amount\":420.50,\"customer\":\"alice\"}".formatted(claimId));

        // the process started from the message and sent the request to the worker after its transaction committed
        await().atMost(Duration.ofSeconds(30)).until(() -> waiting(claimId));
        JsonNode request = awaitMessage("assessment-requests", claimId);
        assertThat(request.get("claimId").asText()).isEqualTo(claimId);
        assertThat(request.get("amount").decimalValue()).isEqualByComparingTo("420.50");

        // the worker answers; the answer is correlated with the waiting claim by the business key
        queue("assessment-results")
                .sendMessage("{\"claimId\":\"%s\",\"verdict\":\"approved\",\"payout\":400}".formatted(claimId));
        await().atMost(Duration.ofSeconds(30)).until(() -> !waiting(claimId));
        String instanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(claimId)
                .singleResult()
                .getId();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instanceId)
                        .variableName("verdict")
                        .singleResult()
                        .getValue())
                .isEqualTo("approved");

        JsonNode notice = awaitMessage("claim-notifications", claimId);
        assertThat(notice.get("outcome").asText()).isEqualTo("approved");
        assertThat(notice.get("payout").asLong()).isEqualTo(400);
    }

    @Test
    void aRejectedClaimNeedsNoPayout() throws Exception {
        String claimId = "c-" + UUID.randomUUID();
        queue("claim-filed").sendMessage("{\"claimId\":\"%s\",\"amount\":99,\"customer\":\"bob\"}".formatted(claimId));
        await().atMost(Duration.ofSeconds(30)).until(() -> waiting(claimId));
        queue("assessment-results").sendMessage("{\"claimId\":\"%s\",\"verdict\":\"rejected\"}".formatted(claimId));
        await().atMost(Duration.ofSeconds(30)).until(() -> !waiting(claimId));

        JsonNode notice = awaitMessage("claim-notifications", claimId);
        assertThat(notice.get("outcome").asText()).isEqualTo("rejected");
        assertThat(notice.has("payout")).isFalse();
    }

    @Test
    void aMessageThatIsNoClaimEndsInThePoisonQueue() {
        queue("claim-filed").sendMessage("this is not json");
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            try {
                return queue("claim-filed-poison").peekMessages(32, null, null).stream()
                        .anyMatch(m -> m.getMessageText().equals("this is not json"));
            } catch (RuntimeException e) {
                return false;
            }
        });
    }

    @Test
    void anAnswerThatArrivesBeforeItsClaimIsCorrelatedWhenTheClaimWaits() throws Exception {
        String claimId = "c-" + UUID.randomUUID();
        // the answer first: no claim waits, the engine call fails and the message is received again after 3 seconds
        queue("assessment-results")
                .sendMessage("{\"claimId\":\"%s\",\"verdict\":\"approved\",\"payout\":1}".formatted(claimId));
        // the failed delivery shows: the message is visible again with its dequeue count raised
        await().atMost(Duration.ofSeconds(30))
                .until(() -> queue("assessment-results").peekMessages(32, null, null).stream()
                        .anyMatch(m -> m.getDequeueCount() >= 1));
        queue("claim-filed")
                .sendMessage("{\"claimId\":\"%s\",\"amount\":10,\"customer\":\"carol\"}".formatted(claimId));
        await().atMost(Duration.ofSeconds(40))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(claimId)
                                .finished()
                                .count()
                        == 1);
        String instanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(claimId)
                .singleResult()
                .getId();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instanceId)
                        .variableName("verdict")
                        .singleResult()
                        .getValue())
                .isEqualTo("approved");
    }
}
