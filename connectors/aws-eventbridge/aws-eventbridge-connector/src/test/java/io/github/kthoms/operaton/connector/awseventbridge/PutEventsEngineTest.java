/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** {@code eventbridge-put-events}, as connector and as delegate, in a real engine against EventBridge in LocalStack. */
class PutEventsEngineTest {

    static final String PUT = "eventbridge-put-events";
    static final ObjectMapper JSON = new ObjectMapper();
    static final AwsEventbridgePlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static Map<String, Object> order(String bus, String mode) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("eventBus", bus);
        variables.put("source", "com.example.orders");
        variables.put("detailType", "OrderShipped");
        variables.put("detail", Map.of("orderId", "o-1", "carrier", "dhl"));
        variables.put("resources", List.of("arn:aws:s3:::order-documents"));
        variables.put("deliveryMode", mode);
        return EngineSupport.variables(EngineSupport.putEventsInputs(), variables);
    }

    private static ProcessInstance run(boolean connector, Map<String, Object> variables, Map<String, String> outputs) {
        String key = !connector
                ? "put-events-delegate"
                : outputs.isEmpty() ? "put-events-connector" : "put-events-connector-outputs";
        return ProcessSupport.start(
                engine.getProcessEngine(), ProcessSupport.deploy(engine.getProcessEngine(), key), variables);
    }

    @Test
    void connectorPutsTheEventAfterCommitOnTheBusOfTheCall() throws Exception {
        String bus = LocalStackSupport.createBus("orders");
        String sink = LocalStackSupport.routeToQueue(bus);

        run(true, order(bus, "AFTER_COMMIT"), Map.of());

        JsonNode event = JSON.readTree(LocalStackSupport.drain(sink, 1).get(0));
        assertThat(event.get("source").asText()).isEqualTo("com.example.orders");
        assertThat(event.get("detail-type").asText()).isEqualTo("OrderShipped");
        assertThat(event.get("detail").get("orderId").asText()).isEqualTo("o-1");
        assertThat(event.get("detail").get("carrier").asText()).isEqualTo("dhl");
        assertThat(event.get("resources").get(0).asText()).isEqualTo("arn:aws:s3:::order-documents");
    }

    @Test
    void delegatePutsTheEventAfterCommitOnTheBusOfTheCall() throws Exception {
        String bus = LocalStackSupport.createBus("orders-delegate");
        String sink = LocalStackSupport.routeToQueue(bus);

        run(false, order(bus, null), Map.of());

        JsonNode event = JSON.readTree(LocalStackSupport.drain(sink, 1).get(0));
        assertThat(event.get("detail-type").asText()).isEqualTo("OrderShipped");
        assertThat(event.get("detail").get("orderId").asText()).isEqualTo("o-1");
    }

    @Test
    void nothingIsPutWhenTheTransactionRollsBack() {
        String bus = LocalStackSupport.createBus("rollback");
        String sink = LocalStackSupport.routeToQueue(bus);
        String id = ProcessSupport.deploy(engine.getProcessEngine(), "put-events-connector-then-fail");

        assertThatThrownBy(() -> ProcessSupport.start(engine.getProcessEngine(), id, order(bus, "AFTER_COMMIT")))
                .hasMessageContaining("the process step failed after the put");

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey(id)
                        .count())
                .isZero();
        assertThat(LocalStackSupport.countFor(sink, Duration.ofSeconds(2))).isZero();
    }

    @Test
    void immediateConnectorReturnsAnIdPerEvent() throws Exception {
        String bus = LocalStackSupport.createBus("immediate");
        String sink = LocalStackSupport.routeToQueue(bus);
        Map<String, Object> variables = order(bus, "IMMEDIATE");
        variables.put("eventBus", null);
        variables.put("resources", null);
        variables.put("detail", null);
        variables.put("source", null);
        variables.put("detailType", null);
        variables.put(
                "events",
                List.of(
                        Map.of("eventBus", bus, "source", "s1", "detailType", "first", "detail", Map.of("n", 1)),
                        Map.of("eventBus", bus, "source", "s2", "detailType", "second", "detail", "{\"n\":2}")));

        ProcessInstance instance = run(true, variables, Map.of("ids", "${eventIds}", "failed", "${failedEntryCount}"));

        assertThat((List<?>) ProcessSupport.variable(engine.getProcessEngine(), instance, "ids"))
                .hasSize(2)
                .doesNotContainNull();
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "failed"))
                .isEqualTo(0);
        List<String> bodies = LocalStackSupport.drain(sink, 2);
        assertThat(bodies).anyMatch(b -> b.contains("\"first\"")).anyMatch(b -> b.contains("\"second\""));
    }

    @Test
    void immediateDelegateWritesTheIdsAndTheFailedCountUnderTheResultPrefix() throws Exception {
        String bus = LocalStackSupport.createBus("immediate-delegate");
        LocalStackSupport.routeToQueue(bus);
        Map<String, Object> variables = order(bus, "IMMEDIATE");

        ProcessInstance instance = run(false, variables, Map.of());

        String ids = (String) ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeEventIds");
        assertThat(JSON.readTree(ids)).hasSize(1);
        assertThat(JSON.readTree(ids).get(0).asText()).isNotBlank();
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeFailedEntryCount"))
                .isEqualTo(0);
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeFailedEntries"))
                .isNull();
    }

    @Test
    void immediateConnectorPutsTheGivenPastTimeOfTheEvent() throws Exception {
        String bus = LocalStackSupport.createBus("event-time");
        String sink = LocalStackSupport.routeToQueue(bus);
        Map<String, Object> variables = order(bus, "IMMEDIATE");
        variables.put("time", "2026-03-01T10:15:30Z");

        run(true, variables, Map.of());

        JsonNode event = JSON.readTree(LocalStackSupport.drain(sink, 1).get(0));
        assertThat(event.get("time").asText()).startsWith("2026-03-01T10:15:30");
    }

    @Test
    void timeAndTraceHeaderReachTheRequestOfTheService() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {
            stub.entries("id-0");
            Instant time = Instant.parse("2026-03-01T10:15:30Z");

            io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction.execute(
                    registry,
                    new LinkedHashMap<>(Map.of(
                            "source",
                            "s",
                            "detailType",
                            "t",
                            "detail",
                            "{}",
                            "time",
                            time.toString(),
                            "traceHeader",
                            "Root=1-67891233-abcdef012345678912345678",
                            "deliveryMode",
                            "IMMEDIATE")),
                    true);

            JsonNode entry = stub.requests().get(0).get("Entries").get(0);
            assertThat(entry.get("TraceHeader").asText()).isEqualTo("Root=1-67891233-abcdef012345678912345678");
            assertThat(entry.get("Time").asDouble()).isEqualTo((double) time.getEpochSecond());
        }
    }

    @Test
    void immediateDelegateWritesUnderTheConfiguredResultPrefix() throws Exception {
        String bus = LocalStackSupport.createBus("prefix");
        LocalStackSupport.routeToQueue(bus);
        String id = ProcessSupport.deploy(engine.getProcessEngine(), "put-events-delegate-prefix");

        ProcessInstance instance = ProcessSupport.start(engine.getProcessEngine(), id, order(bus, "IMMEDIATE"));

        String ids = (String) ProcessSupport.variable(engine.getProcessEngine(), instance, "shipEventIds");
        assertThat(JSON.readTree(ids)).hasSize(1);
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "shipFailedEntryCount"))
                .isEqualTo(0);
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeEventIds"))
                .isNull();
        assertThat(ProcessSupport.variable(engine.getProcessEngine(), instance, "eventbridgeFailedEntryCount"))
                .isNull();
    }

    @Test
    void theConfiguredDefaultBusIsUsedWhenTheCallNamesNone() throws Exception {
        String bus = LocalStackSupport.createBus("default-bus");
        String sink = LocalStackSupport.routeToQueue(bus);
        AwsEventbridgePlugin plugin = EngineSupport.plugin();
        plugin.setDefaultEventBus(bus);
        try (AwsEventbridgeRegistry registry = plugin.getRegistry()) {
            var outcome = io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction.execute(
                    registry,
                    new LinkedHashMap<>(Map.of(
                            "source", "s", "detailType", "t", "detail", Map.of("a", 1), "deliveryMode", "IMMEDIATE")),
                    true);
            assertThat(outcome.result().failures()).isEmpty();
        }
        assertThat(JSON.readTree(LocalStackSupport.drain(sink, 1).get(0))
                        .get("source")
                        .asText())
                .isEqualTo("s");
    }

    @Test
    void aDetailThatIsNotJsonFailsBeforeTheCommitWithoutQuotingIt() {
        String bus = LocalStackSupport.createBus("bad-detail");
        Map<String, Object> variables = order(bus, "AFTER_COMMIT");
        variables.put("detail", "{not json secret-value-123");

        assertThatThrownBy(() -> run(true, variables, Map.of()))
                .hasMessageContaining("the detail of event 0 is not valid JSON")
                .hasMessageNotContaining("secret-value-123");
    }
}
