/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.EngineSupport;
import io.github.kthoms.operaton.connector.cloudevents.connector.CloudEventsConnector;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Sending CloudEvents from BPMN: a real engine, a real HTTP receiver (WireMock), exact headers and bodies. */
@Deployment(resources = "bpmn/emit.bpmn")
class OutboundEngineTest {

    static final WireMockServer RECEIVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    static final List<String> FAILED_DELIVERIES = new CopyOnWriteArrayList<>();
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        RECEIVER.start();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(() -> {
        String base = "http://localhost:" + RECEIVER.port();
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setTargets(List.of(
                CloudEventTarget.builder("main")
                        .url(base + "/events")
                        .defaultSource("/operaton/orders")
                        .initialBackoff(Duration.ofMillis(20))
                        .build(),
                CloudEventTarget.builder("secured")
                        .url(base + "/secured")
                        .bearerToken("s3cret-token")
                        .header("X-Tenant", "acme")
                        .defaultSource("/operaton/orders")
                        .build(),
                CloudEventTarget.builder("flaky")
                        .url(base + "/flaky")
                        .defaultSource("/operaton/orders")
                        .maxAttempts(3)
                        .initialBackoff(Duration.ofMillis(20))
                        .build(),
                CloudEventTarget.builder("slow")
                        .url(base + "/slow")
                        .defaultSource("/operaton/orders")
                        .requestTimeout(Duration.ofMillis(300))
                        .maxAttempts(2)
                        .initialBackoff(Duration.ofMillis(10))
                        .build()));
        plugin.setDefaultTarget("main");
        plugin.setDeliveryFailureHandler((description, failure) -> FAILED_DELIVERIES.add(description));
        return plugin;
    });

    private RuntimeService runtime;

    @AfterAll
    static void stopReceiver() {
        RECEIVER.stop();
    }

    @BeforeEach
    void reset() {
        runtime = engine.getProcessEngine().getRuntimeService();
        RECEIVER.resetAll();
        FAILED_DELIVERIES.clear();
        RECEIVER.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(202)));
    }

    private static Map<String, Object> variables(Object... pairs) {
        Map<String, Object> variables = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            variables.put((String) pairs[i], pairs[i + 1]);
        }
        return variables;
    }

    /** After-commit events are sent by the sender threads: wait until the expected number of requests arrived. */
    private static List<com.github.tomakehurst.wiremock.verification.LoggedRequest> requests(String url, int count) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo(url))))
                        .hasSizeGreaterThanOrEqualTo(count));
        return RECEIVER.findAll(postRequestedFor(urlEqualTo(url)));
    }

    private static com.github.tomakehurst.wiremock.verification.LoggedRequest only(String url) {
        List<com.github.tomakehurst.wiremock.verification.LoggedRequest> requests = requests(url, 1);
        assertThat(requests).hasSize(1);
        return requests.get(0);
    }

    @Test
    void binaryEventIsSentAfterTheTransactionCommitted() throws Exception {
        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "emit-delegate",
                "order-1",
                variables(
                        "type",
                        "com.acme.order.shipped",
                        "subject",
                        "order/1",
                        "data",
                        Map.of("orderId", "o-1", "total", 42),
                        "extensions",
                        Map.of("tenant", "acme", "priority", 3),
                        "processContext",
                        true));

        var request = only("/events");
        assertThat(request.getHeader("ce-specversion")).isEqualTo("1.0");
        assertThat(request.getHeader("ce-type")).isEqualTo("com.acme.order.shipped");
        assertThat(request.getHeader("ce-source")).isEqualTo("/operaton/orders");
        assertThat(request.getHeader("ce-subject")).isEqualTo("order/1");
        assertThat(request.getHeader("ce-tenant")).isEqualTo("acme");
        assertThat(request.getHeader("ce-priority")).isEqualTo("3");
        assertThat(request.getHeader("ce-processinstanceid")).isEqualTo(instance.getId());
        assertThat(request.getHeader("ce-processdefinitionkey")).isEqualTo("emit-delegate");
        assertThat(request.getHeader("ce-businesskey")).isEqualTo("order-1");
        assertThat(request.getHeader("ce-activityid")).isEqualTo("Emit");
        assertThat(request.getHeader("ce-time")).isNotBlank();
        assertThat(request.getHeader("Content-Type")).isEqualTo("application/json");
        JsonNode data = JSON.readTree(request.getBodyAsString());
        assertThat(data.get("orderId").asText()).isEqualTo("o-1");
        assertThat(data.get("total").asInt()).isEqualTo(42);

        // the output of the delegate is the id that was sent, and the instance went on to its wait state
        String eventId = (String) runtime.getVariable(instance.getId(), "eventId");
        assertThat(request.getHeader("ce-id")).isEqualTo(eventId);
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .active()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void structuredEventIsOneJsonDocument() throws Exception {
        runtime.startProcessInstanceByKey(
                "emit-delegate",
                variables(
                        "type", "com.acme.order.shipped",
                        "id", "evt-42",
                        "subject", "order/2",
                        "time", "2026-03-01T10:15:30+01:00",
                        "dataSchema", "https://schemas.acme.example/shipment/v1",
                        "data", Map.of("orderId", "o-2"),
                        "mode", "STRUCTURED"));

        var request = only("/events");
        assertThat(request.getHeader("Content-Type")).startsWith("application/cloudevents+json");
        assertThat(request.getHeader("ce-type")).isNull();
        JsonNode event = JSON.readTree(request.getBodyAsString());
        assertThat(event.get("specversion").asText()).isEqualTo("1.0");
        assertThat(event.get("id").asText()).isEqualTo("evt-42");
        assertThat(event.get("type").asText()).isEqualTo("com.acme.order.shipped");
        assertThat(event.get("source").asText()).isEqualTo("/operaton/orders");
        assertThat(event.get("subject").asText()).isEqualTo("order/2");
        assertThat(event.get("time").asText()).isEqualTo("2026-03-01T10:15:30+01:00");
        assertThat(event.get("dataschema").asText()).isEqualTo("https://schemas.acme.example/shipment/v1");
        assertThat(event.get("datacontenttype").asText()).isEqualTo("application/json");
        assertThat(event.get("data").get("orderId").asText()).isEqualTo("o-2");
    }

    @Test
    void textDataIsSentAsIsWithItsContentType() {
        runtime.startProcessInstanceByKey(
                "emit-delegate",
                variables(
                        "type", "com.acme.note",
                        "data", "hello, world",
                        "dataContentType", "text/plain"));

        var request = only("/events");
        assertThat(request.getHeader("Content-Type")).isEqualTo("text/plain");
        assertThat(request.getBodyAsString()).isEqualTo("hello, world");
    }

    @Test
    void aRolledBackTransactionSendsNothing() {
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("emit-then-fail"))
                .isInstanceOf(ProcessEngineException.class);

        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))).isEmpty();
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("emit-then-fail")
                        .count())
                .isZero();
    }

    @Test
    void immediateDeliveryReturnsTheReceiversStatusAndIsNotRecalledByARollback() {
        RECEIVER.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(201)));
        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "emit-delegate", variables("type", "com.acme.audit", "deliveryMode", "IMMEDIATE"));

        assertThat(runtime.getVariable(instance.getId(), "eventStatus")).isEqualTo(201);
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))).hasSize(1);
    }

    @Test
    void theConnectorSendsTheSameEvent() throws Exception {
        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "emit-connector",
                variables(
                        "type", "com.acme.order.shipped",
                        "id", "evt-connector",
                        "data", "{\"orderId\":\"o-3\"}",
                        "mode", "structured"));

        var request = only("/events");
        JsonNode event = JSON.readTree(request.getBodyAsString());
        assertThat(event.get("id").asText()).isEqualTo("evt-connector");
        assertThat(event.get("data").get("orderId").asText()).isEqualTo("o-3");
        assertThat(runtime.getVariable(instance.getId(), "eventId")).isEqualTo("evt-connector");
    }

    @Test
    void theConnectorTakesAnInlineMapAsData() throws Exception {
        runtime.startProcessInstanceByKey("emit-connector-map", variables("orderId", "o-9", "carrier", "DHL"));

        var request = only("/events");
        assertThat(request.getHeader("ce-subject")).isEqualTo("o-9");
        JsonNode data = JSON.readTree(request.getBodyAsString());
        assertThat(data.get("orderId").asText()).isEqualTo("o-9");
        assertThat(data.get("carrier").asText()).isEqualTo("DHL");
    }

    @Test
    void theConnectorApiReturnsTheStatusOfAnImmediateDelivery() {
        RECEIVER.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(202)));
        var connector = org.operaton.connect.Connectors.getConnector(CloudEventsConnector.ID);

        var response = ((CloudEventsConnector) connector)
                .createRequest()
                .type("com.acme.audit")
                .with("deliveryMode", "IMMEDIATE")
                .data(Map.of("a", 1))
                .execute();

        Object status = response.getResponseParameter("status");
        Object target = response.getResponseParameter("target");
        Object id = response.getResponseParameter("id");
        assertThat(status).isEqualTo(202);
        assertThat(target).isEqualTo("main");
        assertThat(id).isNotNull();
        assertThat(only("/events").getHeader("ce-source")).isEqualTo("/operaton/orders");
    }

    @Test
    void theBearerTokenAndConfiguredHeadersAreSent() {
        RECEIVER.stubFor(post(urlEqualTo("/secured")).willReturn(aResponse().withStatus(200)));
        runtime.startProcessInstanceByKey("emit-delegate", variables("type", "com.acme.secure", "target", "secured"));

        var request = only("/secured");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer s3cret-token");
        assertThat(request.getHeader("X-Tenant")).isEqualTo("acme");
    }

    @Test
    void aTransientFailureIsRetriedWithTheSameEventId() {
        RECEIVER.stubFor(post(urlEqualTo("/flaky"))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("second"));
        RECEIVER.stubFor(post(urlEqualTo("/flaky"))
                .inScenario("flaky")
                .whenScenarioStateIs("second")
                .willReturn(aResponse().withStatus(429))
                .willSetStateTo("third"));
        RECEIVER.stubFor(post(urlEqualTo("/flaky"))
                .inScenario("flaky")
                .whenScenarioStateIs("third")
                .willReturn(aResponse().withStatus(202)));

        runtime.startProcessInstanceByKey("emit-delegate", variables("type", "com.acme.flaky", "target", "flaky"));

        var requests = requests("/flaky", 3);
        assertThat(requests).hasSize(3);
        assertThat(requests.stream().map(r -> r.getHeader("ce-id")).distinct()).hasSize(1);
        assertThat(FAILED_DELIVERIES).isEmpty();
    }

    @Test
    void aRefusalIsNotRetriedAndFailsAnImmediateTask() {
        RECEIVER.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(400)));

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "emit-delegate", variables("type", "com.acme.audit", "deliveryMode", "IMMEDIATE")))
                .hasStackTraceContaining("refused CloudEvent")
                .hasStackTraceContaining("HTTP 400");

        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))).hasSize(1);
    }

    @Test
    void anAfterCommitFailureGoesToTheFailureHandlerAndTheProcessStaysCommitted() {
        RECEIVER.stubFor(post(urlEqualTo("/events")).willReturn(aResponse().withStatus(500)));

        ProcessInstance instance = runtime.startProcessInstanceByKey(
                "emit-delegate", variables("type", "com.acme.order.shipped", "id", "lost-1"));

        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).until(() -> !FAILED_DELIVERIES.isEmpty());
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))).hasSize(3);
        assertThat(FAILED_DELIVERIES)
                .singleElement()
                .asString()
                .contains("com.acme.order.shipped")
                .contains("lost-1")
                .contains("'main'");
    }

    @Test
    void aReceiverThatDoesNotAnswerInTimeFailsAfterTheConfiguredAttempts() {
        RECEIVER.stubFor(
                post(urlEqualTo("/slow")).willReturn(aResponse().withStatus(202).withFixedDelay(1500)));

        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "emit-delegate",
                        variables(
                                "type", "com.acme.audit",
                                "target", "slow",
                                "deliveryMode", "IMMEDIATE")))
                .hasStackTraceContaining("after 2 attempts")
                .hasStackTraceContaining("no answer");
    }

    @Test
    void anInvalidParameterFailsTheTaskAndNamesIt() {
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "emit-delegate", variables("type", "com.acme.x", "extensions", Map.of("Bad-Name", "x"))))
                .hasStackTraceContaining("extension name 'Bad-Name' is invalid");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey("emit-delegate", variables("target", "main")))
                .hasStackTraceContaining("parameter 'type' is required");
        assertThatThrownBy(() -> runtime.startProcessInstanceByKey(
                        "emit-delegate", variables("type", "com.acme.x", "target", "nowhere")))
                .hasStackTraceContaining("unknown CloudEvents target 'nowhere'");
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/events")))).isEmpty();
    }
}
