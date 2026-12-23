/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureeventhubs.EmulatorSupport.Received;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.AzureDeliveryException;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.OutboundMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The outbound side against the Event Hubs emulator: rounds 1 (happy path) and 3 (failure, retry, rollback). */
class SendTest {

    static final List<OutboundMessage> FAILED = new CopyOnWriteArrayList<>();
    static final List<AzureDeliveryException> FAILURES = new CopyOnWriteArrayList<>();
    static final AzureEventHubsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AzureEventHubsConnectorPlugin plugin() {
        AzureEventHubsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setDeliveryFailureHandler((message, failure) -> {
            FAILED.add(message);
            FAILURES.add(failure);
        });
        return plugin;
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @BeforeEach
    void clearFailures() {
        FAILED.clear();
        FAILURES.clear();
    }

    private static String token() {
        return "tok-" + UUID.randomUUID();
    }

    private Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance found = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return found == null ? null : found.getValue();
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void connectorSendsOneEventAfterCommitWithKeyPropertiesAndEventFields() {
        String token = token();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        "order-9",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("message", Map.of("token", token, "status", "confirmed"))
                                .putValue("properties", Map.of("status", "confirmed", "amount", 12))
                                .putValue("partitionKey", "device-7")
                                .putValue("messageId", "business-id-" + token)
                                .putValue("contentType", "application/json")
                                .putValue("correlationId", "corr-1"));

        Received received =
                EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1).get(0);
        assertThat(received.body()).contains("\"status\":\"confirmed\"");
        assertThat(received.data().getMessageId()).isEqualTo("business-id-" + token);
        assertThat(received.data().getPartitionKey()).isEqualTo("device-7");
        assertThat(received.data().getContentType()).isEqualTo("application/json");
        assertThat(received.data().getCorrelationId()).isEqualTo("corr-1");
        assertThat(received.data().getProperties())
                .containsEntry("status", "confirmed")
                .containsEntry("amount", "12")
                .containsEntry("operaton-business-key", "order-9")
                .containsEntry("operaton-activity-id", "send")
                .containsKeys("operaton-process-instance-id", "operaton-process-definition-id");
        assertThat(historic(instance, "confirmed")).isEqualTo(false);
        assertThat(historic(instance, "count")).isEqualTo(1);
        assertThat(FAILURES).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void aBatchIsSentInOrderAndEventsWithOneKeyLandInOnePartition() {
        String token = token();
        List<String> events = IntStream.range(0, 60)
                .mapToObj(i -> "{\"token\":\"%s\",\"n\":%03d}".formatted(token, i))
                .toList();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("messages", new ArrayList<>(events))
                                .putValue("partitionKey", "one-key"));

        List<Received> received = EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 60);
        assertThat(received).hasSize(60);
        assertThat(received)
                .extracting(Received::partitionId)
                .containsOnly(received.get(0).partitionId());
        assertThat(received).extracting(Received::body).containsExactlyElementsOf(events);
        assertThat(received).extracting(r -> r.data().getMessageId()).doesNotHaveDuplicates();
        assertThat(historic(instance, "count")).isEqualTo(60);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void aBatchTooBigForOneEventHubsBatchIsSplitAndStillArrivesCompleteAndInOrder() {
        String token = token();
        String padding = "p".repeat(5000);
        // 400 events of 5 KB: 2 MB, over the 1 MB batch limit of the emulator (the SDK sizes batches by the link)
        List<String> events = IntStream.range(0, 400)
                .mapToObj(i -> "%s|%04d|%s".formatted(token, i, padding))
                .toList();

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("messages", new ArrayList<>(events))
                                .putValue("partitionKey", "big-key"));

        List<Received> received = EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 400);
        assertThat(received).extracting(Received::body).containsExactlyElementsOf(events);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send-delegate.bpmn")
    void theDelegateSendsAndWritesTheMessageIdVariable() {
        String token = token();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send-delegate",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("message", "delegate-" + token)
                                .putValue("messageId", "d-" + token));

        Received received =
                EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1).get(0);
        assertThat(received.data().getMessageId()).isEqualTo("d-" + token);
        assertThat(historic(instance, "eventHubsMessageId")).isEqualTo("d-" + token);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send-delegate.bpmn")
    void theDelegateWritesTheCountOfABatch() {
        String token = token();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send-delegate",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("messages", new ArrayList<>(List.of("a-" + token, "b-" + token))));

        EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 2);
        assertThat(historic(instance, "eventHubsCount")).isEqualTo(2L);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void immediateDeliveryIsConfirmedWhenTheTaskReturns() {
        String token = token();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("message", "now-" + token)
                                .putValue("deliveryMode", "IMMEDIATE"));

        assertThat(historic(instance, "confirmed")).isEqualTo(true);
        assertThat(EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1)).hasSize(1);
    }

    // ------------------------------------------------------------------------------------------ round 3: failures

    @Test
    @Deployment(resources = "bpmn/eventhubs-send-then-fail.bpmn")
    void aRolledBackTransactionSendsNothing() {
        String token = token();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send-then-fail",
                                Variables.putValue("eventHub", EmulatorSupport.OUT)
                                        .putValue("message", "rolled-back-" + token)))
                .hasMessageContaining("boom");

        assertThat(EmulatorSupport.read(EmulatorSupport.OUT, token, Duration.ofSeconds(4)))
                .isEmpty();
        assertThat(FAILURES).isEmpty();
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send-then-flaky.bpmn")
    void aRetriedJobSendsTheEventExactlyOnce() {
        String token = token();
        FlakyDelegate.reset(1);
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send-then-flaky",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("message", "once-" + token)
                                .putValue("messageId", "once-" + token));
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        // first attempt: the send task ran, the next task failed, the transaction rolled back
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("not yet");
        assertThat(EmulatorSupport.read(EmulatorSupport.OUT, token, Duration.ofSeconds(3)))
                .isEmpty();
        // second attempt succeeds
        engine.getManagementService().executeJob(job.getId());

        List<Received> received = EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1);
        assertThat(received).hasSize(1);
        // and nothing more arrives for the retried attempt
        assertThat(EmulatorSupport.read(EmulatorSupport.OUT, token, Duration.ofSeconds(3)))
                .hasSize(1);
        assertThat(FlakyDelegate.CALLS).hasValue(2);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void anEventHubThatDoesNotExistIsReportedToTheFailureHandlerWithoutThePayloadAndItsProducerIsClosed() {
        FAILED.clear();
        FAILURES.clear();
        String token = token();
        String missing = "no-such-hub-" + token.substring(4, 12);

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        Variables.putValue("eventHub", missing).putValue("message", "PAYLOAD-" + token));

        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(90)).until(() -> !FAILURES.isEmpty());
        assertThat(FAILED)
                .singleElement()
                .satisfies(m -> assertThat(m.toString()).doesNotContain("PAYLOAD"));
        assertThat(FAILURES.get(0).getMessage()).doesNotContain("PAYLOAD").contains("no-such-hub");
        // the producer of the missing hub was closed and left the cache: it holds no connection and no place
        AzureConnection connection = PLUGIN.getRegistry().connection("azure");
        assertThat(connection.producerEventHubs()).doesNotContain(missing);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void anImmediateSendToAnEventHubThatDoesNotExistFailsTheStep() {
        String token = token();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send",
                                Variables.putValue("eventHub", "no-such-hub-" + token.substring(4, 12))
                                        .putValue("message", "PAYLOAD-" + token)
                                        .putValue("deliveryMode", "IMMEDIATE")))
                .satisfies(e -> {
                    Throwable cause = e;
                    boolean found = false;
                    while (cause != null) {
                        found |= cause instanceof AzureDeliveryException;
                        assertThat(String.valueOf(cause.getMessage())).doesNotContain("PAYLOAD");
                        cause = cause.getCause();
                    }
                    assertThat(found)
                            .as("an AzureDeliveryException in the cause chain")
                            .isTrue();
                });
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(PLUGIN.getRegistry().connection("azure").producerEventHubs())
                .noneMatch(hub -> hub.startsWith("no-such-hub-" + token.substring(4, 12)));
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void moreEventHubsThanMaxEventHubsFailTheStepAndAnInvalidNameIsRefusedBeforeAProducerExists() {
        AzureConnection connection = PLUGIN.getRegistry().connection("azure");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send",
                                Variables.putValue("eventHub", "bad name/" + token())
                                        .putValue("message", "x")))
                .hasStackTraceContaining("naming rule");
        int free = AzureConnectionConfig.DEFAULT_MAX_EVENT_HUBS
                - connection.producerEventHubs().size();
        // fill the cache with producers for hubs that exist only by name: building a producer opens no connection
        for (int i = 0; i < free; i++) {
            connection.producer("filler-" + i);
        }
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "eventhubs-send",
                                    Variables.putValue("eventHub", "one-too-many")
                                            .putValue("message", "x")))
                    .hasStackTraceContaining("max-event-hubs");
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        } finally {
            for (int i = 0; i < free; i++) {
                connection.discardProducer("filler-" + i, connection.producer("filler-" + i));
            }
        }
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void anEventOneByteOverTheBodyLimitFailsTheStepAndTheOneAtTheLimitIsSent() {
        String token = token();
        int limit = AzureConnectionConfig.DEFAULT_MAX_BODY_BYTES;
        String atLimit = token + "x".repeat(limit - token.length());

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send",
                                Variables.putValue("eventHub", EmulatorSupport.OUT)
                                        .putValue("message", Variables.stringValue(atLimit + "y", true))))
                .hasStackTraceContaining("max-body-bytes");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();

        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "eventhubs-send",
                        Variables.putValue("eventHub", EmulatorSupport.OUT)
                                .putValue("message", Variables.stringValue(atLimit, true)));
        assertThat(EmulatorSupport.awaitEvents(EmulatorSupport.OUT, token, 1)).hasSize(1);
    }

    @Test
    @Deployment(resources = "bpmn/eventhubs-send.bpmn")
    void missingParametersFailTheStepBeforeAnythingIsSent() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send", Variables.putValue("message", "no event hub given")))
                .hasStackTraceContaining("'eventHub' is required");
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "eventhubs-send", Variables.putValue("eventHub", EmulatorSupport.OUT)))
                .hasStackTraceContaining("exactly one of");
    }
}
