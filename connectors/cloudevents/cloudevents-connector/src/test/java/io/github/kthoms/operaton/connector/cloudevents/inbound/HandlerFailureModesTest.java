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
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.InMemoryIdempotencyStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Failure modes and correlation edges of the handler against a real embedded engine: ambiguous and keyed
 * correlation, tenant isolation, retryable engine failures (503), an in-flight duplicate and a store that cannot
 * record the success.
 */
@Deployment(resources = {"bpmn/starters.bpmn", "bpmn/waiter.bpmn", "bpmn/flaky.bpmn", "bpmn/both.bpmn"})
class HandlerFailureModesTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static final ObjectMapper JSON = new ObjectMapper();

    private RuntimeService runtime;

    private io.github.kthoms.operaton.connector.cloudevents.LogCapture log;

    @org.junit.jupiter.api.AfterEach
    void closeLog() {
        log.close();
    }

    /** A 500 target error names neither the key, message name nor tenant layout; the log has them under the errorId. */
    private void assertGenericBody(DeliveryResponse r, String... details) {
        assertThat(r.code()).isEqualTo("target_not_found");
        assertThat(r.errorId()).isNotBlank();
        assertThat(r.body()).contains(r.errorId()).doesNotContain("tenantId").doesNotContain("tenant-");
        for (String detail : details) {
            assertThat(r.body()).as("body must not contain " + detail).doesNotContain(detail);
        }
        assertThat(log.events())
                .anySatisfy(e -> assertThat(e.getFormattedMessage())
                        .contains(r.errorId())
                        .contains(details));
    }

    /** A correlation refusal names neither the message nor the keys nor the tenant; the log has them under the errorId. */
    private void assertGenericCorrelation(DeliveryResponse r, String messageName, String... keys) {
        assertThat(r.errorId()).isNotBlank();
        assertThat(r.body()).contains(r.errorId()).doesNotContain(messageName).doesNotContain("tenant");
        for (String key : keys) {
            assertThat(r.body()).as("body must not contain " + key).doesNotContain(key);
        }
        assertThat(log.events())
                .anySatisfy(e -> assertThat(e.getFormattedMessage())
                        .contains(r.errorId())
                        .contains(messageName)
                        .contains(keys));
    }

    @BeforeEach
    void setUp() {
        log = new io.github.kthoms.operaton.connector.cloudevents.LogCapture();
        runtime = engine.getProcessEngine().getRuntimeService();
        runtime.createProcessInstanceQuery().list().forEach(pi -> runtime.deleteProcessInstance(pi.getId(), "test"));
    }

    private CloudEventsHandler handler(IdempotencyStore store, CloudEventRoute... routes) {
        return CloudEventsHandler.builder(runtime, engine.getProcessEngine().getRepositoryService())
                .routes(List.of(routes))
                .idempotencyStore(store)
                .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                .build();
    }

    private static DeliveryRequest paidEvent(String id, String subject, String json) {
        return Events.binary(
                        Events.event(id, "com.acme.order.paid", subject, json).build())
                .build();
    }

    private static CloudEventRoute.Builder paid() {
        return CloudEventRoute.builder("paid").type("com.acme.order.paid").messageName("order_paid");
    }

    @Test
    void twoWaitingInstancesWithTheSameBusinessKeyAreAmbiguousAndNeitherIsCorrelated() throws Exception {
        runtime.startProcessInstanceByKey("waiter", "order-dup");
        runtime.startProcessInstanceByKey("waiter", "order-dup");
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(), paid().businessKey("subject").build());

        DeliveryResponse r = h.handle(paidEvent("amb-1", "order-dup", "{}"));

        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("ambiguous_correlation_target");
        assertGenericCorrelation(r, "order_paid", "order-dup");
        assertThat(runtime.createExecutionQuery().activityId("Wait").count()).isEqualTo(2);
        // the claim was released: after one instance is gone the same event is processed, not a duplicate
        runtime.deleteProcessInstance(
                runtime.createProcessInstanceQuery().list().get(0).getId(), "test");
        assertThat(h.handle(paidEvent("amb-1", "order-dup", "{}")).status()).isEqualTo(200);
    }

    @Test
    void correlationKeysSelectTheInstanceAndAMissingKeyNeverWidensTheCorrelation() throws Exception {
        var a = runtime.startProcessInstanceByKey("waiter", java.util.Map.of("customer", "ada"));
        var b = runtime.startProcessInstanceByKey("waiter", java.util.Map.of("customer", "bob"));
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                paid().correlationKey("customer", "$.customer").build());

        DeliveryResponse ok = h.handle(paidEvent("ck-1", null, "{\"customer\":\"bob\"}"));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(JSON.readTree(ok.body()).get("processInstanceId").asText()).isEqualTo(b.getId());
        assertThat(runtime.createExecutionQuery()
                        .processInstanceId(a.getId())
                        .activityId("Wait")
                        .count())
                .isEqualTo(1);

        DeliveryResponse missing = h.handle(paidEvent("ck-2", null, "{\"other\":1}"));
        assertThat(missing.status()).isEqualTo(422);
        assertThat(runtime.createExecutionQuery()
                        .processInstanceId(a.getId())
                        .activityId("Wait")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aTenantRouteNeverReachesTheDefinitionOrInstancesOfNoTenant() {
        runtime.startProcessInstanceByKey("waiter", "order-t");
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("paid-t")
                        .type("com.acme.order.paid")
                        .messageName("order_paid")
                        .tenantId("acme")
                        .businessKey("subject")
                        .build(),
                CloudEventRoute.builder("start-t")
                        .type("com.acme.order.placed")
                        .processDefinitionKey("starter")
                        .tenantId("acme")
                        .build());

        DeliveryResponse message = h.handle(paidEvent("t-1", "order-t", "{}"));
        assertThat(message.status()).isEqualTo(404);
        assertThat(message.code()).isEqualTo("no_correlation_target");
        assertGenericCorrelation(message, "order_paid", "order-t", "acme");
        assertThat(runtime.createExecutionQuery().activityId("Wait").count()).isEqualTo(1);

        DeliveryResponse start = h.handle(Events.binary(
                        Events.event("t-2", "com.acme.order.placed", null, "{}").build())
                .build());
        assertThat(start.status()).isEqualTo(500);
        assertThat(start.code()).isEqualTo("target_not_found");
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starter")
                        .count())
                .isZero();
    }

    @Test
    void anOptimisticLockingFailureIs503WithRetryAfterAndTheRetryIsProcessed() {
        LockingDelegate.failures.set(1);
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("lock")
                        .type("com.acme.lock")
                        .processDefinitionKey("locking")
                        .build());
        DeliveryRequest request = Events.binary(
                        Events.event("l-1", "com.acme.lock", null, null).build())
                .build();

        DeliveryResponse first = h.handle(request);
        assertThat(first.status()).isEqualTo(503);
        assertThat(first.code()).isEqualTo("engine_unavailable");
        assertThat(first.headers()).containsEntry("Retry-After", "5");
        assertThat(first.errorId()).isNotBlank();

        DeliveryResponse retry = h.handle(request);
        assertThat(retry.status()).isEqualTo(202);
    }

    @Test
    void aTransientDatabaseFailureInTheEngineIs503NotAnInternalError() {
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("transient")
                        .type("com.acme.transient")
                        .processDefinitionKey("transient")
                        .build());

        DeliveryResponse r = h.handle(Events.binary(
                        Events.event("tr-1", "com.acme.transient", null, null).build())
                .build());

        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("engine_unavailable");
    }

    @Test
    void aDuplicateOfAnInFlightDeliveryIsNotAcknowledgedAndTheRetryIsProcessedOnceTheFirstFailed() throws Exception {
        InMemoryIdempotencyStore store = new InMemoryIdempotencyStore();
        CloudEventRoute route = CloudEventRoute.builder("placed")
                .type("com.acme.order.placed")
                .processDefinitionKey("starter")
                .build();
        CloudEventsHandler h = handler(store, route);
        var event = Events.event("if-1", "com.acme.order.placed", null, "{}").build();
        // another node holds the claim and has not finished
        byte[] digest =
                MessageDigest.getInstance("SHA-256").digest(("/orders-service\nif-1").getBytes(StandardCharsets.UTF_8));
        String key = HexFormat.of().formatHex(digest);
        IdempotencyClaim first = store.claim("placed", key, Duration.ofMinutes(5));
        assertThat(first.acquired()).isTrue();

        DeliveryResponse r = h.handle(Events.binary(event).build());

        // a 200 would make the sender stop retrying an event whose first delivery may still fail
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("delivery_in_progress");
        assertThat(r.headers()).containsEntry("Retry-After", "5");
        JsonNode body = JSON.readTree(r.body());
        assertThat(body.get("status").asText()).isEqualTo("error");
        assertThat(body.has("processInstanceId")).isFalse();
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();

        // the first delivery fails and releases its claim: the sender's retry is processed
        store.release("placed", key, first.token());
        assertThat(h.handle(Events.binary(event).build()).status()).isEqualTo(202);
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);

        // a completed delivery is a real duplicate: the configured answer, carrying the instance
        DeliveryResponse duplicate = h.handle(Events.binary(event).build());
        assertThat(duplicate.status()).isEqualTo(200);
        assertThat(duplicate.code()).isEqualTo("duplicate");
        assertThat(JSON.readTree(duplicate.body()).get("processInstanceId").asText())
                .isNotBlank();
    }

    @Test
    void aStoreThatCannotRecordTheSuccessStillAnswersSuccessBecauseTheEventWasProcessed() {
        IdempotencyStore noRecord = new IdempotencyStore() {
            @Override
            public IdempotencyClaim claim(String route, String key, Duration processingTimeout) {
                return IdempotencyClaim.won("t");
            }

            @Override
            public void complete(String route, String key, String result, Duration ttl) {
                throw new IllegalStateException("store lost");
            }

            @Override
            public void release(String route, String key, String token) {
                throw new AssertionError("a processed event must not release its claim");
            }
        };
        CloudEventsHandler h = handler(
                noRecord,
                CloudEventRoute.builder("placed")
                        .type("com.acme.order.placed")
                        .processDefinitionKey("starter")
                        .build());

        DeliveryResponse r = h.handle(Events.binary(Events.event("nr-1", "com.acme.order.placed", null, "{}")
                        .build())
                .build());

        assertThat(r.status()).isEqualTo(202);
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);
    }

    @Test
    void aMessageStartRouteWithoutADeployedStartEventIsATargetErrorNotAmbiguous() {
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("nostart")
                        .type("com.acme.nostart")
                        .messageName("no_such_start_message")
                        .build());

        DeliveryResponse r = h.handle(Events.binary(
                        Events.event("ns-1", "com.acme.nostart", null, "{}").build())
                .build());

        assertThat(r.status()).isEqualTo(500);
        assertGenericBody(r, "no_such_start_message");
    }

    @Test
    void invalidJsonDataNeverEchoesPayloadFragmentsInTheResponse() {
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("p")
                        .type("com.acme.order.placed")
                        .processDefinitionKey("starter")
                        .businessKey("$.orderId")
                        .build());

        DeliveryResponse r = h.handle(
                Events.binary(Events.event("leak-1", "com.acme.order.placed", null, "{\"orderId\": SECRETVALUE-12345}")
                                .build())
                        .build());

        assertThat(r.status()).isEqualTo(422);
        assertThat(r.body()).doesNotContain("SECRETVALUE");
    }

    @Test
    void aCorrelatingRouteNeverStartsAnInstanceEvenWhenTheMessageAlsoStartsOne() {
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("both")
                        .type("com.acme.both")
                        .messageName("start_or_continue")
                        .businessKey("subject")
                        .build());

        // nobody waits for order-9: the engine would fall back to the message START event and start an instance
        DeliveryResponse unknown = h.handle(bothEvent("b-1", "order-9"));
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.code()).isEqualTo("no_correlation_target");
        assertGenericCorrelation(unknown, "start_or_continue", "order-9");
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starts-on-both")
                        .count())
                .isZero();

        // somebody waits for order-1: it is continued, still nothing is started
        runtime.startProcessInstanceByKey("waits-on-both", "order-1");
        DeliveryResponse known = h.handle(bothEvent("b-2", "order-1"));
        assertThat(known.status()).isEqualTo(200);
        assertThat(known.code()).isEqualTo("correlated");
        assertThat(runtime.createExecutionQuery().activityId("BothWait").count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starts-on-both")
                        .count())
                .isZero();
    }

    private static DeliveryRequest bothEvent(String id, String subject) {
        return Events.binary(Events.event(id, "com.acme.both", subject, "{}").build())
                .build();
    }

    @Test
    void severalWaitingInstancesAreAmbiguousAndNoneIsNotAmbiguous() {
        // classified by counting the waiting executions, not by what the engine's message says
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("both")
                        .type("com.acme.both")
                        .messageName("start_or_continue")
                        .businessKey("subject")
                        .build());
        assertThat(h.handle(bothEvent("n-0", "nobody")).status()).isEqualTo(404);
        runtime.startProcessInstanceByKey("waits-on-both", "twice");
        runtime.startProcessInstanceByKey("waits-on-both", "twice");
        DeliveryResponse two = h.handle(bothEvent("n-1", "twice"));
        assertThat(two.status()).isEqualTo(409);
        assertThat(two.code()).isEqualTo("ambiguous_correlation_target");
        assertGenericCorrelation(two, "start_or_continue", "twice");
        assertThat(runtime.createExecutionQuery().activityId("BothWait").count())
                .isEqualTo(2);
    }

    @Test
    void severalDefinitionsSharingTheStartMessageAreAConfigurationErrorNamedAsSuch() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String a = deployForTenant(repository, "tenant-a");
        String b = deployForTenant(repository, "tenant-b");
        try {
            CloudEventRoute.Builder route =
                    CloudEventRoute.builder("tenants").type("com.acme.tenant").messageName("tenant_start_message");
            DeliveryRequest request = Events.binary(
                            Events.event("ts-1", "com.acme.tenant", null, "{}").build())
                    .build();

            // without a tenant the message is ambiguous: 2 definitions start on it
            DeliveryResponse ambiguous =
                    handler(new InMemoryIdempotencyStore(), route.build()).handle(request);
            assertThat(ambiguous.status()).isEqualTo(500);
            assertGenericBody(ambiguous, "tenant_start_message");
            assertThat(runtime.createProcessInstanceQuery().count()).isZero();

            // naming the tenant resolves it
            DeliveryResponse resolved = handler(
                            new InMemoryIdempotencyStore(),
                            route.tenantId("tenant-b").build())
                    .handle(request);
            assertThat(resolved.status()).isEqualTo(202);
            assertThat(runtime.createProcessInstanceQuery()
                            .tenantIdIn("tenant-b")
                            .count())
                    .isEqualTo(1);
        } finally {
            repository.deleteDeployment(a, true);
            repository.deleteDeployment(b, true);
        }
    }

    private static String deployForTenant(RepositoryService repository, String tenant) {
        return deployForTenant(repository, tenant, "bpmn/tenant-starter.bpmn");
    }

    private static String deployForTenant(RepositoryService repository, String tenant, String resource) {
        return repository
                .createDeployment()
                .tenantId(tenant)
                .addClasspathResource(resource)
                .deploy()
                .getId();
    }

    @Test
    void aKeyDeployedOnlyForATenantIsNotUndeployedWhenItsStartFailsForAnotherReason() {
        // the engine starts by key from any tenant: a tenant-less route reaches it, and its failure is its own
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String a = deployForTenant(repository, "tenant-a", "bpmn/tenant-failing.bpmn");
        try {
            DeliveryResponse r = tenantFailing(null);
            assertThat(r.status()).isEqualTo(500);
            assertThat(r.code()).isEqualTo("engine_failure");
            // a route naming the wrong tenant really has no definition
            DeliveryResponse wrong = tenantFailing("tenant-z");
            assertThat(wrong.code()).isEqualTo("target_not_found");
        } finally {
            repository.deleteDeployment(a, true);
        }
    }

    @Test
    void aKeyDeployedForTwoTenantsIsAmbiguousForARouteWithoutATenant() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String a = deployForTenant(repository, "tenant-a", "bpmn/tenant-failing.bpmn");
        String b = deployForTenant(repository, "tenant-b", "bpmn/tenant-failing.bpmn");
        try {
            DeliveryResponse r = tenantFailing(null);
            assertThat(r.status()).isEqualTo(500);
            assertGenericBody(r, "tenant-failing");
            // naming the tenant resolves the ambiguity: the start is attempted and fails on its own
            assertThat(tenantFailing("tenant-b").code()).isEqualTo("engine_failure");
        } finally {
            repository.deleteDeployment(a, true);
            repository.deleteDeployment(b, true);
        }
    }

    @Test
    void manyVersionsOfOneTenantAreNotAmbiguousAndManyVersionsAcrossTenantsAre() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        List<String> deployments = new java.util.ArrayList<>();
        try {
            for (int version = 0; version < 3; version++) {
                deployments.add(deployForTenant(repository, "tenant-a", "bpmn/tenant-failing.bpmn"));
            }
            // three versions, one tenant: its own failure
            assertThat(tenantFailing(null).code()).isEqualTo("engine_failure");
            deployments.add(deployForTenant(repository, "tenant-b", "bpmn/tenant-failing.bpmn"));
            assertThat(tenantFailing(null).code()).isEqualTo("target_not_found");
        } finally {
            deployments.forEach(id -> repository.deleteDeployment(id, true));
        }
    }

    /** A service whose queries throw, like a database that fails right after the failed dispatch. */
    @SuppressWarnings("unchecked")
    private static <T> T queriesThrow(T real, Class<T> type) {
        return (T) java.lang.reflect.Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
                    if (method.getName().endsWith("Query")) {
                        throw new ProcessEngineException("query broke");
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    void aFailingClassificationQueryNeverHidesTheFailureThatStoppedTheEvent() {
        RepositoryService repository =
                queriesThrow(engine.getProcessEngine().getRepositoryService(), RepositoryService.class);
        RuntimeService runtimeService = queriesThrow(runtime, RuntimeService.class);
        CloudEventsHandler h = CloudEventsHandler.builder(runtimeService, repository)
                .routes(List.of(
                        CloudEventRoute.builder("wording")
                                .type("com.acme.wording")
                                .processDefinitionKey("deployedtext")
                                .build(),
                        CloudEventRoute.builder("both")
                                .type("com.acme.both")
                                .messageName("start_or_continue")
                                .businessKey("subject")
                                .build()))
                .idempotencyStore(new InMemoryIdempotencyStore())
                .verifier(TokenVerifier.builder().token(Events.TOKEN).build())
                .allowedOrigins(List.of("o"))
                .build();

        try (io.github.kthoms.operaton.connector.cloudevents.LogCapture log =
                new io.github.kthoms.operaton.connector.cloudevents.LogCapture()) {
            DeliveryResponse start = h.handle(Events.binary(
                            Events.event("qf-1", "com.acme.wording", null, null).build())
                    .build());
            assertThat(start.status()).isEqualTo(500);
            assertThat(start.code()).isEqualTo("engine_failure");
            assertThat(log.text())
                    .contains("errorId " + start.errorId())
                    .contains("no processes deployed with key 'wording'") // the original failure
                    .contains("query broke"); // attached to it as suppressed

            DeliveryResponse correlate = h.handle(bothEvent("qf-2", "nobody"));
            assertThat(correlate.status()).isEqualTo(500);
            assertThat(correlate.code()).isEqualTo("engine_failure");
            assertThat(log.text())
                    .contains("errorId " + correlate.errorId())
                    .contains("No process definition or execution matches");
        }
    }

    private DeliveryResponse tenantFailing(String tenant) {
        CloudEventRoute.Builder route =
                CloudEventRoute.builder("tf").type("com.acme.tf").processDefinitionKey("tenant-failing");
        if (tenant != null) {
            route.tenantId(tenant);
        }
        return handler(new InMemoryIdempotencyStore(), route.build())
                .handle(Events.binary(Events.event("tf-" + tenant, "com.acme.tf", null, "{}")
                                .build())
                        .build());
    }

    @Test
    void aStartMessageWithOnlyASuspendedDefinitionIsATargetError() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        repository.suspendProcessDefinitionByKey("message-starter");
        try {
            CloudEventsHandler h = handler(
                    new InMemoryIdempotencyStore(),
                    CloudEventRoute.builder("suspended")
                            .type("com.acme.suspended")
                            .messageName("order_placed_message")
                            .build());
            DeliveryResponse r = h.handle(Events.binary(Events.event("su-1", "com.acme.suspended", null, "{}")
                            .build())
                    .build());
            assertThat(r.status()).isEqualTo(500);
            assertThat(r.code()).isEqualTo("target_not_found");
        } finally {
            repository.activateProcessDefinitionByKey("message-starter");
        }
    }

    @Test
    void theStatusOfAFailedStartIsDecidedByTheEngineStateNotByTheWordingOfItsMessage() {
        // the definition exists, and its failure's text happens to talk about "deployed": still an engine failure
        CloudEventsHandler h = handler(
                new InMemoryIdempotencyStore(),
                CloudEventRoute.builder("wording")
                        .type("com.acme.wording")
                        .processDefinitionKey("deployedtext")
                        .build());

        DeliveryResponse r = h.handle(Events.binary(
                        Events.event("w-1", "com.acme.wording", null, null).build())
                .build());

        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("engine_failure");
    }

    /** Fails with an optimistic locking failure for the configured number of calls, then succeeds. */
    public static class LockingDelegate implements JavaDelegate {
        static final AtomicInteger failures = new AtomicInteger();

        @Override
        public void execute(DelegateExecution execution) {
            if (failures.getAndDecrement() > 0) {
                throw new OptimisticLockingException("simulated concurrent update");
            }
        }
    }

    /** Fails with a message that mentions "deployed", although the definition is deployed. */
    public static class DeployedTextDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            throw new ProcessEngineException("no processes deployed with key 'wording' (but this one is)");
        }
    }

    /** Fails like a database that dropped the connection. */
    public static class TransientDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            throw new ProcessEngineException("db down", new SQLTransientConnectionException("connection lost"));
        }
    }
}
