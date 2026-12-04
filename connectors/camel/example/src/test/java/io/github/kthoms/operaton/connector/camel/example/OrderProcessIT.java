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
package io.github.kthoms.operaton.connector.camel.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The order process end to end: order files in, process on PostgreSQL, shipping labels out. */
@SpringBootTest
@Testcontainers
class OrderProcessIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    static final Path DATA = createDataFolder();
    static final Path INBOX = DATA.resolve("inbox");
    static final Path OUTBOX = DATA.resolve("outbox");

    private static Path createDataFolder() {
        try {
            return Files.createTempDirectory("camel-example");
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create the folder for the test files", e);
        }
    }

    @DynamicPropertySource
    static void folders(DynamicPropertyRegistry registry) {
        registry.add("order.inbox", INBOX::toString);
        registry.add("order.outbox", OUTBOX::toString);
    }

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Test
    void aSmallOrderIsShippedWithoutApproval() throws Exception {
        String orderId = orderId();
        dropOrder(orderId, order(orderId, "acme", 250, "1 Main Street, Springfield"));

        assertThat(endedAt(orderId)).isEqualTo("End_OrderShipped");
        assertThat(Files.readString(OUTBOX.resolve(orderId + ".label")))
                .contains("Tracking: TRK-" + orderId.toUpperCase())
                .contains("Ship to: 1 Main Street, Springfield");
        assertThat(historicVariable(orderId, "trackingNumber")).isEqualTo("TRK-" + orderId.toUpperCase());
        assertThat(historicVariable(orderId, "approvalNeeded")).isEqualTo(false);
        // the processed file is moved out of the inbox
        assertThat(INBOX.resolve(".done").resolve(orderId + ".json")).exists();
    }

    @Test
    void aLargeOrderWaitsForAliceAndIsShippedWhenSheApproves() throws Exception {
        String orderId = orderId();
        dropOrder(orderId, order(orderId, "acme", 4500, "2 Side Street, Shelbyville"));

        Task approval = awaitTask(orderId, "approvers");
        assertThat(approval.getName()).isEqualTo("Approve order");
        // nothing is shipped before the approval
        assertThat(OUTBOX.resolve(orderId + ".label")).doesNotExist();

        taskService.complete(approval.getId(), Map.of("approved", true));

        assertThat(endedAt(orderId)).isEqualTo("End_OrderShipped");
        assertThat(OUTBOX.resolve(orderId + ".label")).exists();
    }

    @Test
    void aRejectedOrderIsNeverShipped() throws Exception {
        String orderId = orderId();
        dropOrder(orderId, order(orderId, "acme", 9000, "3 Long Road, Capital City"));

        taskService.complete(awaitTask(orderId, "approvers").getId(), Map.of("approved", false));

        assertThat(endedAt(orderId)).isEqualTo("End_OrderRejected");
        assertThat(OUTBOX.resolve(orderId + ".label")).doesNotExist();
    }

    @Test
    void aBlockedCustomerIsRefusedByTheCreditCheckThroughABpmnError() throws Exception {
        String orderId = orderId();
        dropOrder(orderId, order(orderId, "blocked-corp", 50, "4 Back Alley, Ogdenville"));

        assertThat(endedAt(orderId)).isEqualTo("End_CreditRefused");
        assertThat(OUTBOX.resolve(orderId + ".label")).doesNotExist();
    }

    @Test
    void anOrderWithoutAnAddressGoesToBobWhoCorrectsItAndTheOrderIsShipped() throws Exception {
        String orderId = orderId();
        dropOrder(orderId, order(orderId, "acme", 80, " "));

        Task correction = awaitTask(orderId, "support");
        assertThat(correction.getName()).isEqualTo("Correct address");
        assertThat(OUTBOX.resolve(orderId + ".label")).doesNotExist();

        taskService.complete(correction.getId(), Map.of("address", "5 New Street, North Haverbrook"));

        assertThat(endedAt(orderId)).isEqualTo("End_OrderShipped");
        assertThat(Files.readString(OUTBOX.resolve(orderId + ".label")))
                .contains("Ship to: 5 New Street, North Haverbrook");
    }

    @Test
    void aFileThatIsNotAnOrderIsMovedToFailedAndNoProcessIsStarted() throws Exception {
        long before = runtimeService.createProcessInstanceQuery().count();
        String name = "broken-" + UUID.randomUUID();
        dropFile(name + ".json", "this is not json");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> Files.exists(INBOX.resolve(".failed").resolve(name + ".json")));
        assertThat(INBOX.resolve(name + ".json")).doesNotExist();
        assertThat(runtimeService.createProcessInstanceQuery().count()).isEqualTo(before);
    }

    @Test
    void anOrderWithoutATotalIsMovedToFailed() throws Exception {
        String name = "incomplete-" + UUID.randomUUID();
        dropFile(name + ".json", "{\"orderId\":\"" + name + "\",\"customer\":\"acme\",\"address\":\"x\"}");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> Files.exists(INBOX.resolve(".failed").resolve(name + ".json")));
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceBusinessKey(name)
                        .count())
                .isZero();
    }

    private static String orderId() {
        return "o-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String order(String orderId, String customer, int total, String address) {
        return "{\"orderId\":\"%s\",\"customer\":\"%s\",\"total\":%d,\"address\":\"%s\"}"
                .formatted(orderId, customer, total, address);
    }

    /** Written under another name and moved, so the route never reads a half written file. */
    private static void dropFile(String name, String content) throws IOException {
        Files.createDirectories(INBOX);
        Path partial = INBOX.resolve(name + ".part");
        Files.writeString(partial, content);
        Files.move(partial, INBOX.resolve(name), StandardCopyOption.ATOMIC_MOVE);
    }

    private static void dropOrder(String orderId, String json) throws IOException {
        dropFile(orderId + ".json", json);
    }

    private Task awaitTask(String businessKey, String candidateGroup) {
        return await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceBusinessKey(businessKey)
                                .taskCandidateGroup(candidateGroup)
                                .singleResult(),
                        task -> task != null);
    }

    private String endedAt(String businessKey) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .finished()
                                .count()
                        == 1);
        String instanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .singleResult()
                .getId();
        return historyService.createHistoricActivityInstanceQuery().processInstanceId(instanceId).list().stream()
                .filter(activity -> "noneEndEvent".equals(activity.getActivityType()))
                .map(HistoricActivityInstance::getActivityId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("The process " + businessKey + " ended without an end event"));
    }

    private Object historicVariable(String businessKey, String name) {
        String instanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .singleResult()
                .getId();
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId)
                .variableName(name)
                .singleResult()
                .getValue();
    }
}
