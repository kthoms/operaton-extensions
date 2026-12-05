/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyClaim;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyStoreException;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The handler against an embedded engine: exact statuses, bodies and engine effects. */
@Deployment(resources = {"bpmn/starters.bpmn", "bpmn/waiter.bpmn", "bpmn/failing.bpmn"})
class CloudEventsHandlerEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static final ObjectMapper JSON = new ObjectMapper();

    private RuntimeService runtime;
    private CloudEventsHandler handler;

    private static CloudEventRoute.Builder placed() {
        return CloudEventRoute.builder("placed")
                .type("com.acme.order.placed")
                .processDefinitionKey("starter")
                .businessKey("$.orderId")
                .variable("customer", "$.customer.name")
                .variable("eventSubject", "subject?")
                .variable("tier", "ext:tier?");
    }

    private static CloudEventRoute.Builder paid() {
        return CloudEventRoute.builder("paid")
                .type("com.acme.order.paid")
                .messageName("order_paid")
                .businessKey("subject")
                .variable("amount", "$.amount");
    }

    @BeforeEach
    void setUp() {
        runtime = engine.getProcessEngine().getRuntimeService();
        handler = handler(new InMemoryIdempotencyStore(), DuplicateResponse.OK, placed().build(), paid().build());
    }

    private CloudEventsHandler handler(
            IdempotencyStore store, DuplicateResponse onDuplicate, CloudEventRoute... routes) {
        return CloudEventsHandler.builder(runtime, engine.getProcessEngine().getRepositoryService())
                .routes(java.util.List.of(routes))
                .idempotencyStore(store)
                .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                .onDuplicate(onDuplicate)
                .build();
    }

    private static JsonNode body(DeliveryResponse response) throws Exception {
        return JSON.readTree(response.body());
    }

    @Test
    void aBinaryEventStartsAProcessWithMappedBusinessKeyAndVariables() throws Exception {
        DeliveryResponse r = handler.handle(Events.binary(Events.event(
                                "e-1",
                                "com.acme.order.placed",
                                "order/7",
                                "{\"orderId\":\"o-7\",\"customer\":{\"name\":\"Ada\"}}")
                        .withExtension("tier", "gold")
                        .build())
                .build());

        assertThat(r.status()).isEqualTo(202);
        JsonNode json = body(r);
        assertThat(json.get("status").asText()).isEqualTo("accepted");
        assertThat(json.get("eventId").asText()).isEqualTo("e-1");
        assertThat(json.get("route").asText()).isEqualTo("placed");
        ProcessInstance pi = runtime.createProcessInstanceQuery()
                .processInstanceBusinessKey("o-7")
                .singleResult();
        assertThat(pi.getId()).isEqualTo(json.get("processInstanceId").asText());
        assertThat(runtime.getVariable(pi.getId(), "customer")).isEqualTo("Ada");
        assertThat(runtime.getVariable(pi.getId(), "eventSubject")).isEqualTo("order/7");
        assertThat(runtime.getVariable(pi.getId(), "tier")).isEqualTo("gold");
    }

    @Test
    void aStructuredEventIsHandledTheSame() throws Exception {
        DeliveryResponse r = handler.handle(Events.structured(Events.event(
                                "e-2",
                                "com.acme.order.placed",
                                null,
                                "{\"orderId\":\"o-8\",\"customer\":{\"name\":\"Bo\"}}")
                        .build())
                .build());

        assertThat(r.status()).isEqualTo(202);
        ProcessInstance pi = runtime.createProcessInstanceQuery()
                .processInstanceBusinessKey("o-8")
                .singleResult();
        assertThat(runtime.getVariable(pi.getId(), "customer")).isEqualTo("Bo");
        assertThat(runtime.getVariable(pi.getId(), "eventSubject")).isNull();
    }

    @Test
    void aHandWrittenBinaryRequestFollowsTheSpecification() {
        DeliveryRequest request = DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("ce-specversion", "1.0")
                .header("ce-id", "raw-1")
                .header("ce-source", "https://shop.example/orders")
                .header("ce-type", "com.acme.order.placed")
                .header("Content-Type", "application/json; charset=utf-8")
                .body("{\"orderId\":\"o-raw\",\"customer\":{\"name\":\"Cy\"}}".getBytes(StandardCharsets.UTF_8))
                .build();

        assertThat(handler.handle(request).status()).isEqualTo(202);
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("o-raw")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aHandWrittenStructuredRequestFollowsTheSpecification() {
        String json = """
                {"specversion":"1.0","id":"raw-2","source":"https://shop.example/orders","type":"com.acme.order.placed",
                 "datacontenttype":"application/json","data":{"orderId":"o-raw2","customer":{"name":"Di"}}}
                """;
        DeliveryRequest request = DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("Content-Type", "application/cloudevents+json; charset=UTF-8")
                .body(json.getBytes(StandardCharsets.UTF_8))
                .build();

        assertThat(handler.handle(request).status()).isEqualTo(202);
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("o-raw2")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aSubjectPatternSelectsTheRoute() {
        CloudEventRoute vip = CloudEventRoute.builder("vip")
                .type("com.acme.order.*")
                .subject("vip/*")
                .processDefinitionKey("starter")
                .businessKey("const:vip-order")
                .build();
        CloudEventsHandler h = handler(new InMemoryIdempotencyStore(), DuplicateResponse.OK, vip, placed().build());

        assertThat(h.handle(Events.binary(Events.event(
                                                "s-1",
                                                "com.acme.order.placed",
                                                "vip/1",
                                                "{\"orderId\":\"o-vip\",\"customer\":{}}")
                                        .build())
                                .build())
                        .routeId())
                .isEqualTo("vip");
        assertThat(h.handle(Events.binary(Events.event(
                                                "s-2",
                                                "com.acme.order.placed",
                                                "regular/1",
                                                "{\"orderId\":\"o-reg\",\"customer\":{\"name\":\"E\"}}")
                                        .build())
                                .build())
                        .routeId())
                .isEqualTo("placed");
    }

    @Test
    void duplicateEventsAreAnsweredButNotProcessedTwice() throws Exception {
        var event = Events.event(
                        "dup-1", "com.acme.order.placed", null, "{\"orderId\":\"o-dup\",\"customer\":{\"name\":\"F\"}}")
                .build();
        assertThat(handler.handle(Events.binary(event).build()).status()).isEqualTo(202);

        DeliveryResponse second = handler.handle(Events.binary(event).build());
        assertThat(second.status()).isEqualTo(200);
        assertThat(body(second).get("status").asText()).isEqualTo("duplicate");
        assertThat(body(second).has("processInstanceId")).isTrue();
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("o-dup")
                        .count())
                .isEqualTo(1);

        // the same id from another source is another event
        var otherSource = io.cloudevents.core.builder.CloudEventBuilder.v1(event)
                .withSource(java.net.URI.create("/other-service"))
                .build();
        assertThat(handler.handle(Events.binary(otherSource).build()).status()).isEqualTo(202);
    }

    @Test
    void conflictCanBeTheAnswerToADuplicate() {
        CloudEventsHandler h = handler(new InMemoryIdempotencyStore(), DuplicateResponse.CONFLICT, placed().build());
        var event = Events.event(
                        "dup-2",
                        "com.acme.order.placed",
                        null,
                        "{\"orderId\":\"o-dup2\",\"customer\":{\"name\":\"G\"}}")
                .build();
        assertThat(h.handle(Events.binary(event).build()).status()).isEqualTo(202);
        assertThat(h.handle(Events.binary(event).build()).status()).isEqualTo(409);
    }

    @Test
    void aMessageEventIsCorrelatedByBusinessKeyFromTheSubject() throws Exception {
        ProcessInstance waiting = runtime.startProcessInstanceByKey("waiter", "order-55");

        DeliveryResponse r =
                handler.handle(Events.binary(Events.event("p-1", "com.acme.order.paid", "order-55", "{\"amount\":4900}")
                                .build())
                        .build());

        assertThat(r.status()).isEqualTo(200);
        assertThat(body(r).get("status").asText()).isEqualTo("correlated");
        assertThat(body(r).get("processInstanceId").asText()).isEqualTo(waiting.getId());
        assertThat(runtime.getVariable(waiting.getId(), "amount")).isEqualTo(4900L);
        assertThat(runtime.createExecutionQuery()
                        .processInstanceId(waiting.getId())
                        .activityId("Wait")
                        .count())
                .isZero();
    }

    @Test
    void aMessageWithoutAWaitingInstanceIs404AndItsClaimIsReleased() {
        var event = Events.event("p-2", "com.acme.order.paid", "order-none", "{\"amount\":1}")
                .build();
        DeliveryResponse first = handler.handle(Events.binary(event).build());
        assertThat(first.status()).isEqualTo(404);
        assertThat(first.code()).isEqualTo("no_correlation_target");

        // the sender retries once the process waits: the event is processed, not dismissed as a duplicate
        runtime.startProcessInstanceByKey("waiter", "order-none");
        assertThat(handler.handle(Events.binary(event).build()).status()).isEqualTo(200);
    }

    @Test
    void aMessageStartEventStartsAProcess() throws Exception {
        CloudEventRoute route = CloudEventRoute.builder("msg")
                .type("com.acme.order.placed")
                .messageName("order_placed_message")
                .variable("orderId", "$.orderId")
                .build();
        CloudEventsHandler h = handler(new InMemoryIdempotencyStore(), DuplicateResponse.OK, route);

        DeliveryResponse r =
                h.handle(Events.binary(Events.event("m-1", "com.acme.order.placed", null, "{\"orderId\":\"o-m\"}")
                                .build())
                        .build());

        assertThat(r.status()).isEqualTo(202);
        ProcessInstance pi = runtime.createProcessInstanceQuery()
                .processInstanceId(body(r).get("processInstanceId").asText())
                .singleResult();
        assertThat(pi.getProcessDefinitionId()).contains("message-starter");
        assertThat(runtime.getVariable(pi.getId(), "orderId")).isEqualTo("o-m");
    }

    @Test
    void withoutVariableMappingTheContextAttributesAndDataAreSet() {
        CloudEventRoute route = CloudEventRoute.builder("plain")
                .type("com.acme.*")
                .processDefinitionKey("starter")
                .build();
        CloudEventsHandler h = handler(new InMemoryIdempotencyStore(), DuplicateResponse.OK, route);

        DeliveryResponse r = h.handle(Events.binary(Events.event("v-1", "com.acme.thing", "thing/1", "{\"a\":1}")
                        .build())
                .build());

        assertThat(r.status()).isEqualTo(202);
        String id = r.processInstanceId();
        assertThat(runtime.getVariable(id, "cloudEventId")).isEqualTo("v-1");
        assertThat(runtime.getVariable(id, "cloudEventType")).isEqualTo("com.acme.thing");
        assertThat(runtime.getVariable(id, "cloudEventSource")).isEqualTo("/orders-service");
        assertThat(runtime.getVariable(id, "cloudEventSubject")).isEqualTo("thing/1");
        assertThat(runtime.getVariable(id, "cloudEventTime")).isEqualTo("2026-03-01T10:00Z");
        assertThat(runtime.getVariable(id, "cloudEventData")).isEqualTo("{\"a\":1}");
    }

    @Test
    void anEventWithoutARouteIs404() {
        DeliveryResponse r = handler.handle(Events.binary(
                        Events.event("n-1", "com.acme.unknown", null, null).build())
                .build());
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.code()).isEqualTo("no_route");
        assertThat(r.message()).contains("com.acme.unknown");
    }

    @Test
    void anEventThatDoesNotFitTheMappingIs422AndStartsNothing() {
        DeliveryResponse missing = handler.handle(
                Events.binary(Events.event("u-1", "com.acme.order.placed", null, "{\"customer\":{\"name\":\"H\"}}")
                                .build())
                        .build());
        assertThat(missing.status()).isEqualTo(422);
        assertThat(missing.message()).contains("$.orderId");

        DeliveryResponse notJson = handler.handle(Events.binary(io.cloudevents.core.builder.CloudEventBuilder.v1()
                        .withId("u-2")
                        .withType("com.acme.order.placed")
                        .withSource(java.net.URI.create("/s"))
                        .withData("text/plain", "plain".getBytes(StandardCharsets.UTF_8))
                        .build())
                .build());
        assertThat(notJson.status()).isEqualTo(422);

        DeliveryResponse noKey =
                handler.handle(Events.binary(Events.event("u-3", "com.acme.order.paid", null, "{\"amount\":1}")
                                .build())
                        .build());
        assertThat(noKey.status()).isEqualTo(422);
        assertThat(noKey.message()).contains("'subject'");

        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .count())
                .isZero();
    }

    @Test
    void tokensAreChecked() {
        var event = Events.event("t-1", "com.acme.order.placed", null, "{\"orderId\":\"x\",\"customer\":{}}")
                .build();
        DeliveryRequest.Builder noAuth = DeliveryRequest.builder().body("{}".getBytes(StandardCharsets.UTF_8));
        DeliveryResponse missing = handler.handle(noAuth.build());
        assertThat(missing.status()).isEqualTo(401);
        assertThat(missing.headers()).containsEntry("WWW-Authenticate", "Bearer");

        DeliveryRequest wrong = Events.binary(event)
                .header("Authorization", "Bearer something-else")
                .build();
        // two Authorization values are joined: this is a wrong token
        assertThat(handler.handle(wrong).status()).isEqualTo(403);
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void malformedAndUnsupportedRequestsAreRefusedWithTheRightStatus() {
        // not a CloudEvent at all
        DeliveryResponse plain = handler.handle(DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("Content-Type", "application/json")
                .body("{\"hello\":\"world\"}".getBytes(StandardCharsets.UTF_8))
                .build());
        assertThat(plain.status()).isEqualTo(415);

        // structured but a required attribute is missing
        DeliveryResponse incomplete = handler.handle(DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("Content-Type", "application/cloudevents+json")
                .body("{\"specversion\":\"1.0\",\"id\":\"x\",\"type\":\"t\"}".getBytes(StandardCharsets.UTF_8))
                .build());
        assertThat(incomplete.status()).isEqualTo(400);
        assertThat(incomplete.code()).isEqualTo("invalid_cloudevent");

        // binary with a missing id
        DeliveryResponse noId = handler.handle(DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("ce-specversion", "1.0")
                .header("ce-type", "t")
                .header("ce-source", "/s")
                .build());
        assertThat(noId.status()).isEqualTo(400);

        // batches
        DeliveryResponse batch = handler.handle(DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("Content-Type", "application/cloudevents-batch+json")
                .body("[]".getBytes(StandardCharsets.UTF_8))
                .build());
        assertThat(batch.status()).isEqualTo(415);
        assertThat(batch.code()).isEqualTo("batch_not_supported");

        // an old specversion
        DeliveryResponse old = handler.handle(DeliveryRequest.builder()
                .header("Authorization", "Bearer " + Events.TOKEN)
                .header("ce-specversion", "0.3")
                .header("ce-id", "x")
                .header("ce-type", "com.acme.order.placed")
                .header("ce-source", "/s")
                .build());
        assertThat(old.status()).isEqualTo(400);

        // an empty POST
        assertThat(handler.handle(DeliveryRequest.builder()
                                .header("Authorization", "Bearer " + Events.TOKEN)
                                .build())
                        .status())
                .isEqualTo(400);
    }

    @Test
    void methodAndSizeLimitsAreEnforcedBeforeAnythingIsRead() {
        DeliveryResponse get =
                handler.handle(DeliveryRequest.builder().method("GET").build());
        assertThat(get.status()).isEqualTo(405);
        assertThat(get.headers()).containsEntry("Allow", "POST, OPTIONS");

        CloudEventsHandler small = CloudEventsHandler.builder(
                        runtime, engine.getProcessEngine().getRepositoryService())
                .route(placed().build())
                .idempotencyStore(new InMemoryIdempotencyStore())
                .allowUnauthenticated(true)
                .maxBodySize(16)
                .build();
        DeliveryResponse big = small.handle(DeliveryRequest.builder()
                .body(new byte[17])
                .header("ce-specversion", "1.0")
                .build());
        assertThat(big.status()).isEqualTo(413);
    }

    @Test
    void theWebhookValidationHandshakeIsAnswered() {
        DeliveryResponse r = handler.handle(DeliveryRequest.builder()
                .method("OPTIONS")
                .header("WebHook-Request-Origin", "eventemitter.example.com")
                .header("WebHook-Request-Rate", "120")
                .build());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.headers())
                .containsEntry("WebHook-Allowed-Origin", "eventemitter.example.com")
                .containsEntry("WebHook-Allowed-Rate", "*")
                .containsEntry("Allow", "POST, OPTIONS");

        CloudEventsHandler restricted = CloudEventsHandler.builder(
                        runtime, engine.getProcessEngine().getRepositoryService())
                .route(placed().build())
                .idempotencyStore(new InMemoryIdempotencyStore())
                .allowUnauthenticated(true)
                .allowedOrigins(java.util.List.of("trusted.example.com"))
                .build();
        assertThat(restricted
                        .handle(DeliveryRequest.builder()
                                .method("OPTIONS")
                                .header("WebHook-Request-Origin", "evil.example.com")
                                .build())
                        .status())
                .isEqualTo(403);
        assertThat(restricted
                        .handle(DeliveryRequest.builder()
                                .method("OPTIONS")
                                .header("WebHook-Request-Origin", "trusted.example.com")
                                .build())
                        .status())
                .isEqualTo(200);
    }

    @Test
    void anEngineFailureIs500WithAnErrorIdAndTheEventCanBeRetried() throws Exception {
        CloudEventRoute failing = CloudEventRoute.builder("failing")
                .type("com.acme.fail")
                .processDefinitionKey("failing")
                .build();
        CloudEventsHandler h = handler(new InMemoryIdempotencyStore(), DuplicateResponse.OK, failing);
        var event = Events.event("f-1", "com.acme.fail", null, null).build();

        DeliveryResponse first = h.handle(Events.binary(event).build());
        assertThat(first.status()).isEqualTo(500);
        assertThat(first.errorId()).isNotBlank();
        assertThat(body(first).get("errorId").asText()).isEqualTo(first.errorId());

        // the claim was released: the retry is processed again (and fails again), not answered as a duplicate
        assertThat(h.handle(Events.binary(event).build()).status()).isEqualTo(500);
    }

    @Test
    void anUndeployedTargetIs500TargetNotFound() {
        CloudEventRoute missing = CloudEventRoute.builder("missing")
                .type("com.acme.missing")
                .processDefinitionKey("not-deployed")
                .build();
        CloudEventsHandler h = handler(new InMemoryIdempotencyStore(), DuplicateResponse.OK, missing);

        DeliveryResponse r = h.handle(Events.binary(
                        Events.event("g-1", "com.acme.missing", null, null).build())
                .build());
        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("target_not_found");
    }

    @Test
    void anUnavailableIdempotencyStoreIs503AndNothingIsStarted() {
        IdempotencyStore broken = new IdempotencyStore() {
            @Override
            public IdempotencyClaim claim(String route, String key, Duration processingTimeout) {
                throw new IdempotencyStoreException("database down");
            }

            @Override
            public void complete(String route, String key, String result, Duration ttl) {}

            @Override
            public void release(String route, String key, String token) {}
        };
        CloudEventsHandler h = handler(broken, DuplicateResponse.OK, placed().build());

        DeliveryResponse r = h.handle(Events.binary(Events.event(
                                "b-1",
                                "com.acme.order.placed",
                                null,
                                "{\"orderId\":\"o-b\",\"customer\":{\"name\":\"I\"}}")
                        .build())
                .build());
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.headers()).containsEntry("Retry-After", "5");
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("o-b")
                        .count())
                .isZero();
    }
}
