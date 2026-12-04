/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.webhook.auth.HmacVerifier;
import io.github.kthoms.operaton.connector.webhook.auth.SignatureFixtures;
import io.github.kthoms.operaton.connector.webhook.auth.TokenVerifier;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyClaim;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStoreException;
import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The handler against an embedded engine: exact statuses, bodies and engine effects. */
@Deployment(resources = {"bpmn/starters.bpmn", "bpmn/waiter.bpmn", "bpmn/failing.bpmn"})
class WebhookHandlerEngineTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long NOW = 1_700_000_000L;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
    private static final String SECRET = "gh-secret";

    private RuntimeService runtime;
    private WebhookHandler handler;

    private static WebhookRoute.Builder push() {
        return WebhookRoute.builder("push")
                .processDefinitionKey("starter")
                .businessKey("$.after")
                .variable("branch", "$.ref")
                .variable("event", "header:X-GitHub-Event")
                .idempotencyKey("header:X-GitHub-Delivery")
                .verifier(HmacVerifier.builder()
                        .preset(WebhookPreset.GITHUB)
                        .secret(SECRET)
                        .build());
    }

    private static WebhookRoute.Builder payment() {
        return WebhookRoute.builder("payment")
                .messageName("payment_succeeded")
                .businessKey("$.data.commit")
                .variable("paid", "$.data.amount")
                .verifier(TokenVerifier.builder().token("pay-token").build());
    }

    @BeforeEach
    void setUp() {
        runtime = engine.getProcessEngine().getRuntimeService();
        handler = handler(push().build(), payment().build());
    }

    private WebhookHandler handler(WebhookRoute... routes) {
        return new WebhookHandler(
                runtime,
                engine.getProcessEngine().getRepositoryService(),
                List.of(routes),
                new InMemoryIdempotencyStore(),
                Duration.ofMinutes(5),
                CLOCK);
    }

    private static WebhookRequest.Builder signedPush(String body, String delivery) {
        return WebhookRequest.builder("push")
                .header("Content-Type", "application/json")
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", delivery)
                .header("X-Hub-Signature-256", SignatureFixtures.github(SECRET, body))
                .body(body);
    }

    private static JsonNode body(WebhookResponse r) throws Exception {
        return JSON.readTree(r.body());
    }

    @Test
    void pushStartsAProcessWithMappedBusinessKeyAndVariables() throws Exception {
        WebhookResponse r = handler.handle(signedPush("{\"ref\":\"refs/heads/main\",\"after\":\"abc123\"}", "d-1")
                .build());
        assertThat(r.status()).isEqualTo(202);
        assertThat(body(r).get("status").asText()).isEqualTo("accepted");
        ProcessInstance pi = runtime.createProcessInstanceQuery()
                .processInstanceBusinessKey("abc123")
                .singleResult();
        assertThat(pi.getId()).isEqualTo(body(r).get("processInstanceId").asText());
        assertThat(pi.getProcessDefinitionId()).contains("starter");
        assertThat(runtime.getVariable(pi.getId(), "branch")).isEqualTo("refs/heads/main");
        assertThat(runtime.getVariable(pi.getId(), "event")).isEqualTo("push");
    }

    @Test
    void duplicateDeliveryDoesNotStartTwice() throws Exception {
        String b = "{\"ref\":\"r\",\"after\":\"dup\"}";
        assertThat(handler.handle(signedPush(b, "same").build()).status()).isEqualTo(202);
        WebhookResponse second = handler.handle(signedPush(b, "same").build());
        assertThat(second.status()).isEqualTo(409);
        assertThat(body(second).get("status").asText()).isEqualTo("duplicate");
        assertThat(body(second).has("processInstanceId")).isTrue();
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("dup")
                        .count())
                .isEqualTo(1);
        // a different delivery id is a different delivery
        assertThat(handler.handle(signedPush(b, "other").build()).status()).isEqualTo(202);
    }

    @Test
    void duplicateCanBeAcknowledgedWith200() {
        WebhookHandler h = handler(push().onDuplicate(DuplicateResponse.OK).build());
        String b = "{\"ref\":\"r\",\"after\":\"ok\"}";
        h.handle(signedPush(b, "x").build());
        WebhookResponse second = h.handle(signedPush(b, "x").build());
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.code()).isEqualTo("duplicate");
        assertThat(runtime.createProcessInstanceQuery()
                        .processInstanceBusinessKey("ok")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void paymentCorrelatesTheWaitingProcess() throws Exception {
        ProcessInstance waiting = runtime.startProcessInstanceByKey("waiter", "abc123");
        WebhookResponse r = handler.handle(WebhookRequest.builder("payment")
                .header("Authorization", "Bearer pay-token")
                .header("Content-Type", "application/json")
                .body("{\"data\":{\"commit\":\"abc123\",\"amount\":4900}}")
                .build());
        assertThat(r.status()).isEqualTo(200);
        assertThat(body(r).get("processInstanceId").asText()).isEqualTo(waiting.getId());
        assertThat(runtime.getVariable(waiting.getId(), "paid")).isEqualTo(4900L);
        assertThat(engine.getProcessEngine()
                        .getTaskService()
                        .createTaskQuery()
                        .processInstanceId(waiting.getId())
                        .singleResult()
                        .getName())
                .isEqualTo("After payment");
    }

    @Test
    void correlationWithoutTargetIs404AndAmbiguousIs409() {
        WebhookRequest none = WebhookRequest.builder("payment")
                .header("Authorization", "Bearer pay-token")
                .header("Content-Type", "application/json")
                .body("{\"data\":{\"commit\":\"nobody\",\"amount\":1}}")
                .build();
        WebhookResponse r = handler.handle(none);
        assertThat(r.status()).isEqualTo(404);
        assertThat(r.code()).isEqualTo("no_correlation_target");
        runtime.startProcessInstanceByKey("waiter", "twin");
        runtime.startProcessInstanceByKey("waiter", "twin");
        WebhookRequest many = WebhookRequest.builder("payment")
                .header("Authorization", "Bearer pay-token")
                .header("Content-Type", "application/json")
                .body("{\"data\":{\"commit\":\"twin\",\"amount\":1}}")
                .build();
        WebhookResponse ambiguous = handler.handle(many);
        assertThat(ambiguous.status()).isEqualTo(409);
        assertThat(ambiguous.code()).isEqualTo("ambiguous_correlation_target");
    }

    @Test
    void correlationKeysSelectTheInstance() {
        WebhookHandler h = handler(WebhookRoute.builder("payment")
                .messageName("payment_succeeded")
                .correlationKey("invoice", "$.invoice")
                .allowUnauthenticated(true)
                .build());
        runtime.startProcessInstanceByKey("waiter", java.util.Map.of("invoice", "inv-1"));
        ProcessInstance other = runtime.startProcessInstanceByKey("waiter", java.util.Map.of("invoice", "inv-2"));
        WebhookResponse r = h.handle(WebhookRequest.builder("payment")
                .header("Content-Type", "application/json")
                .body("{\"invoice\":\"inv-2\"}")
                .build());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.processInstanceId()).isEqualTo(other.getId());
    }

    @Test
    void messageStartEventStartsAProcess() {
        WebhookHandler h = handler(WebhookRoute.builder("msg")
                .messageName("push_message")
                .allowUnauthenticated(true)
                .build());
        WebhookResponse r = h.handle(WebhookRequest.builder("msg").body("hello").build());
        assertThat(r.status()).isEqualTo(202);
        ProcessInstance pi = runtime.createProcessInstanceQuery()
                .processInstanceId(r.processInstanceId())
                .singleResult();
        assertThat(runtime.getVariable(pi.getId(), "payload")).isEqualTo("hello");
    }

    @Test
    void routeWithMessageAndDefinitionStartsWhenNoKeyIsPresent() {
        WebhookHandler h = handler(WebhookRoute.builder("both")
                .processDefinitionKey("starter")
                .messageName("payment_succeeded")
                .businessKey("$.key?")
                .allowUnauthenticated(true)
                .build());
        runtime.startProcessInstanceByKey("waiter", "k1");
        WebhookRequest withKey = WebhookRequest.builder("both")
                .header("Content-Type", "application/json")
                .body("{\"key\":\"k1\"}")
                .build();
        assertThat(h.handle(withKey).status()).isEqualTo(200);
        WebhookRequest without = WebhookRequest.builder("both")
                .header("Content-Type", "application/json")
                .body("{}")
                .build();
        assertThat(h.handle(without).status()).isEqualTo(202);
    }

    @Test
    void authenticationFailuresAreSpecificAndStartNothing() {
        String b = "{\"ref\":\"r\",\"after\":\"x1\"}";
        WebhookResponse noSig = handler.handle(WebhookRequest.builder("push")
                .header("Content-Type", "application/json")
                .header("X-GitHub-Delivery", "a")
                .body(b)
                .build());
        assertThat(noSig.status()).isEqualTo(401);
        assertThat(noSig.code()).isEqualTo("missing_signature");
        WebhookResponse forged = handler.handle(WebhookRequest.builder("push")
                .header("Content-Type", "application/json")
                .header("X-GitHub-Delivery", "a")
                .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))
                .body(b)
                .build());
        assertThat(forged.status()).isEqualTo(403);
        assertThat(forged.code()).isEqualTo("invalid_signature");
        assertThat(forged.body()).doesNotContain(SECRET);
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        // the rejected deliveries did not consume the idempotency key
        assertThat(handler.handle(signedPush(b, "a").build()).status()).isEqualTo(202);
    }

    @Test
    void protocolErrors() {
        assertThat(handler.handle(WebhookRequest.builder("nope").body("x").build())
                        .status())
                .isEqualTo(404);
        WebhookResponse get =
                handler.handle(WebhookRequest.builder("push").method("GET").build());
        assertThat(get.status()).isEqualTo(405);
        assertThat(get.headers()).containsEntry("Allow", "POST");
        WebhookHandler small = handler(push().maxBodySize(10).build());
        assertThat(small.handle(signedPush("{\"ref\":\"r\",\"after\":\"x\"}", "d")
                                .build())
                        .status())
                .isEqualTo(413);
        WebhookResponse text = handler.handle(WebhookRequest.builder("push")
                .header("Content-Type", "text/plain")
                .header("X-GitHub-Delivery", "t")
                .header("X-Hub-Signature-256", SignatureFixtures.github(SECRET, "hi"))
                .body("hi")
                .build());
        assertThat(text.status()).isEqualTo(415);
        String noAfter = "{\"ref\":\"r\"}";
        WebhookResponse unmappable = handler.handle(signedPush(noAfter, "u").build());
        assertThat(unmappable.status()).isEqualTo(422);
        assertThat(unmappable.code()).isEqualTo("unmappable_payload");
        assertParserWouldQuote("{\"secret\": hunter2}");
        WebhookResponse broken =
                handler.handle(signedPush("{\"secret\": hunter2}", "j").build());
        assertThat(broken.status()).isEqualTo(422);
        assertThat(broken.code()).isEqualTo("invalid_json");
        assertThat(broken.body())
                .contains("the body is not valid JSON: JsonParseException at line 1, column 12")
                .doesNotContain("hunter2");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void engineFailureIs500LogsAnErrorIdAndReleasesTheClaim() throws Exception {
        InMemoryIdempotencyStore store = new InMemoryIdempotencyStore();
        WebhookHandler h = new WebhookHandler(
                runtime,
                engine.getProcessEngine().getRepositoryService(),
                List.of(WebhookRoute.builder("fail")
                        .processDefinitionKey("failing")
                        .idempotencyKey("header:X-Id")
                        .allowUnauthenticated(true)
                        .build()),
                store,
                Duration.ofMinutes(5),
                CLOCK);
        WebhookRequest request =
                WebhookRequest.builder("fail").header("X-Id", "f1").body("x").build();
        WebhookResponse r = h.handle(request);
        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("engine_failure");
        assertThat(r.errorId()).isNotBlank();
        assertThat(body(r).get("errorId").asText()).isEqualTo(r.errorId());
        // released: the sender's retry is processed again (and fails again), not reported as duplicate
        assertThat(h.handle(request).status()).isEqualTo(500);
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void unknownProcessDefinitionIs500() {
        WebhookHandler h = handler(WebhookRoute.builder("ghost")
                .processDefinitionKey("does-not-exist")
                .allowUnauthenticated(true)
                .build());
        WebhookResponse r = h.handle(WebhookRequest.builder("ghost").body("x").build());
        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("target_not_found");
    }

    @Test
    void storeFailureIs503AndNothingIsStarted() {
        IdempotencyStore broken = new IdempotencyStore() {
            @Override
            public IdempotencyClaim claim(String route, String key, Duration t) {
                throw new IdempotencyStoreException("db down");
            }

            @Override
            public void complete(String route, String key, String result, Duration ttl) {}

            @Override
            public void release(String route, String key, String token) {}
        };
        WebhookHandler h = new WebhookHandler(
                runtime,
                engine.getProcessEngine().getRepositoryService(),
                List.of(push().build()),
                broken,
                Duration.ofMinutes(5),
                CLOCK);
        WebhookResponse r =
                h.handle(signedPush("{\"ref\":\"r\",\"after\":\"s\"}", "d").build());
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("idempotency_store_unavailable");
        assertThat(r.headers()).containsKey("Retry-After");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();
    }

    @Test
    void stripeStyleReplayIsRefused() {
        WebhookHandler h = handler(WebhookRoute.builder("stripe")
                .messageName("payment_succeeded")
                .businessKey("$.data.commit")
                .idempotencyKey(WebhookPreset.STRIPE.idempotencyKey())
                .onDuplicate(WebhookPreset.STRIPE.onDuplicate())
                .verifier(HmacVerifier.builder()
                        .preset(WebhookPreset.STRIPE)
                        .secret("whsec_x")
                        .build())
                .build());
        runtime.startProcessInstanceByKey("waiter", "c1");
        String b = "{\"id\":\"evt_9\",\"data\":{\"commit\":\"c1\"}}";
        WebhookRequest fresh = WebhookRequest.builder("stripe")
                .header("Content-Type", "application/json")
                .header("Stripe-Signature", SignatureFixtures.stripe("whsec_x", NOW - 10, b))
                .body(b)
                .build();
        assertThat(h.handle(fresh).status()).isEqualTo(200);
        assertThat(h.handle(fresh).code()).isEqualTo("duplicate");
        WebhookRequest old = WebhookRequest.builder("stripe")
                .header("Content-Type", "application/json")
                .header("Stripe-Signature", SignatureFixtures.stripe("whsec_x", NOW - 3600, b))
                .body(b)
                .build();
        assertThat(h.handle(old).code()).isEqualTo("timestamp_out_of_tolerance");
    }

    @Test
    void constructorRejectsInconsistentSetups() {
        assertThatThrownBy(() -> new WebhookHandler(
                        runtime, engine.getProcessEngine().getRepositoryService(), List.of(push().build()), null))
                .hasMessageContaining("idempotency store");
        assertThatThrownBy(() -> handler(payment().build(), payment().build())).hasMessageContaining("twice");
        assertThatThrownBy(() -> handler()).hasMessageContaining("at least one");
    }

    /** Proves the test can fail: Jackson itself quotes the unquoted token in its message. */
    private static void assertParserWouldQuote(String body) {
        try {
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            throw new AssertionError("expected invalid JSON: " + body);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            assertThat(e.getOriginalMessage()).contains("hunter2");
        }
    }
}
