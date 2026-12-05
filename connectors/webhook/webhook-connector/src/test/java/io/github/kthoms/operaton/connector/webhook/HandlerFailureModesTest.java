/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyClaim;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStoreException;
import io.github.kthoms.operaton.connector.webhook.idempotency.InMemoryIdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.JdbcIdempotencyStore;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.slf4j.LoggerFactory;

/**
 * Failure modes of the handler against a real embedded engine: an in-flight duplicate, a correlating route next to a
 * message start event of the same message, and the status of a start message that no definition (or several) starts on.
 */
@Deployment(resources = {"bpmn/starters.bpmn", "bpmn/both.bpmn", "bpmn/waiter.bpmn", "bpmn/failing.bpmn"})
class HandlerFailureModesTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    private static final ObjectMapper JSON = new ObjectMapper();

    private RuntimeService runtime;

    @BeforeEach
    void setUp() {
        runtime = engine.getProcessEngine().getRuntimeService();
        runtime.createProcessInstanceQuery().list().forEach(pi -> runtime.deleteProcessInstance(pi.getId(), "test"));
    }

    private WebhookHandler handler(IdempotencyStore store, WebhookRoute... routes) {
        return new WebhookHandler(
                runtime,
                engine.getProcessEngine().getRepositoryService(),
                List.of(routes),
                store,
                Duration.ofMinutes(5),
                Clock.systemUTC());
    }

    private static WebhookRequest request(String route, String businessKey, String idempotencyKey) {
        WebhookRequest.Builder b = WebhookRequest.builder(route).body("{}");
        if (businessKey != null) {
            b.header("X-Key", businessKey);
        }
        if (idempotencyKey != null) {
            b.header("X-Id", idempotencyKey);
        }
        return b.build();
    }

    @Test
    void aDuplicateOfAnInFlightDeliveryIsNotAcknowledgedAndTheRetryIsProcessedOnceTheFirstFailed() throws Exception {
        InMemoryIdempotencyStore store = new InMemoryIdempotencyStore();
        WebhookRoute route = WebhookRoute.builder("placed")
                .processDefinitionKey("starter")
                .idempotencyKey("header:X-Id")
                .allowUnauthenticated(true)
                .build();
        WebhookHandler h = handler(store, route);
        // another node holds the claim and has not finished
        IdempotencyClaim first = store.claim("placed", "if-1", Duration.ofMinutes(5));
        assertThat(first.acquired()).isTrue();

        WebhookResponse r = h.handle(request("placed", null, "if-1"));

        // a 409/200 would make the sender stop retrying a delivery whose first attempt may still fail
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("delivery_in_progress");
        assertThat(r.headers()).containsEntry("Retry-After", "5");
        JsonNode body = JSON.readTree(r.body());
        assertThat(body.get("status").asText()).isEqualTo("error");
        assertThat(body.has("processInstanceId")).isFalse();
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();

        // the first delivery fails and releases its claim: the sender's retry is processed
        store.release("placed", "if-1", first.token());
        assertThat(h.handle(request("placed", null, "if-1")).status()).isEqualTo(202);
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);

        // a completed delivery is a real duplicate: the configured answer, carrying the instance
        WebhookResponse duplicate = h.handle(request("placed", null, "if-1"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.code()).isEqualTo("duplicate");
        assertThat(JSON.readTree(duplicate.body()).get("processInstanceId").asText())
                .isNotBlank();
    }

    private static WebhookRoute.Builder both() {
        return WebhookRoute.builder("both")
                .messageName("start_or_continue")
                .businessKey("header:X-Key")
                .allowUnauthenticated(true);
    }

    @Test
    void aCorrelatingRouteNeverStartsAnInstanceEvenWhenTheMessageAlsoStartsOne() {
        WebhookHandler h = handler(new InMemoryIdempotencyStore(), both().build());

        // nobody waits for order-9: the engine would fall back to the message START event and start an instance
        WebhookResponse unknown = h.handle(request("both", "order-9", null));
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.code()).isEqualTo("no_correlation_target");
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starts-on-both")
                        .count())
                .isZero();

        // somebody waits for order-1: it is continued, still nothing is started
        runtime.startProcessInstanceByKey("waits-on-both", "order-1");
        WebhookResponse known = h.handle(request("both", "order-1", null));
        assertThat(known.status()).isEqualTo(200);
        assertThat(known.code()).isEqualTo("correlated");
        assertThat(runtime.createExecutionQuery().activityId("BothWait").count())
                .isZero();
        assertThat(runtime.createProcessInstanceQuery()
                        .processDefinitionKey("starts-on-both")
                        .count())
                .isZero();
    }

    @Test
    void severalWaitingInstancesAreAmbiguousAndNoneIsNotAmbiguous() {
        // classified by counting the waiting executions, not by what the engine's message says
        WebhookHandler h = handler(new InMemoryIdempotencyStore(), both().build());
        WebhookResponse none = h.handle(request("both", "nobody", null));
        assertThat(none.status()).isEqualTo(404);
        // the message name is configuration: in the log under the errorId, not in the response
        assertGenericBody(none, "start_or_continue");
        runtime.startProcessInstanceByKey("waits-on-both", "twice");
        runtime.startProcessInstanceByKey("waits-on-both", "twice");
        WebhookResponse two = h.handle(request("both", "twice", null));
        assertThat(two.status()).isEqualTo(409);
        assertThat(two.code()).isEqualTo("ambiguous_correlation_target");
        assertGenericBody(two, "start_or_continue");
        assertThat(runtime.createExecutionQuery().activityId("BothWait").count())
                .isEqualTo(2);
    }

    @Test
    void aMessageStartRouteWithoutADeployedStartEventIsATargetErrorNotAmbiguous() {
        WebhookHandler h = handler(
                new InMemoryIdempotencyStore(),
                WebhookRoute.builder("nostart")
                        .messageName("no_such_start_message")
                        .allowUnauthenticated(true)
                        .build());

        WebhookResponse r = h.handle(request("nostart", null, null));

        // the engine's "No process definition matches the parameters" is a configuration problem, not a 409
        assertThat(r.status()).isEqualTo(500);
        assertThat(r.code()).isEqualTo("target_not_found");
        assertThat(r.errorId()).isNotBlank();
    }

    @Test
    void aStartMessageWithOnlyASuspendedDefinitionIsATargetError() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        repository.suspendProcessDefinitionByKey("message-starter");
        try {
            WebhookHandler h = handler(
                    new InMemoryIdempotencyStore(),
                    WebhookRoute.builder("suspended")
                            .messageName("push_message")
                            .allowUnauthenticated(true)
                            .build());
            WebhookResponse r = h.handle(request("suspended", null, null));
            assertThat(r.status()).isEqualTo(500);
            assertThat(r.code()).isEqualTo("target_not_found");
        } finally {
            repository.activateProcessDefinitionByKey("message-starter");
        }
    }

    @Test
    void severalDefinitionsSharingTheStartMessageAreAConfigurationErrorNamedAsSuch() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String a = deployForTenant(repository, "tenant-a");
        String b = deployForTenant(repository, "tenant-b");
        try {
            WebhookRoute.Builder route = WebhookRoute.builder("tenants")
                    .messageName("tenant_start_message")
                    .allowUnauthenticated(true);

            // without a tenant the message is ambiguous: 2 definitions start on it
            WebhookResponse ambiguous =
                    handler(new InMemoryIdempotencyStore(), route.build()).handle(request("tenants", null, null));
            assertThat(ambiguous.status()).isEqualTo(500);
            assertThat(ambiguous.code()).isEqualTo("target_not_found");
            assertThat(ambiguous.errorId()).isNotBlank();
            assertGenericBody(ambiguous, "tenant_start_message");
            assertThat(runtime.createProcessInstanceQuery().count()).isZero();

            // naming the tenant resolves it
            WebhookResponse resolved = handler(
                            new InMemoryIdempotencyStore(),
                            route.tenantId("tenant-b").build())
                    .handle(request("tenants", null, null));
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

    @Test
    void aProcessKeyDeployedForTwoTenantsIsAmbiguousForARouteWithoutATenant() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String a = deployForTenant(repository, "tenant-a");
        String b = deployForTenant(repository, "tenant-b");
        try {
            // the engine refuses to choose between two tenants' definitions of one key: that is the route's
            // configuration, named as such, and nothing is started
            WebhookResponse r = handler(
                            new InMemoryIdempotencyStore(),
                            WebhookRoute.builder("tk")
                                    .processDefinitionKey("tenant-starter")
                                    .allowUnauthenticated(true)
                                    .build())
                    .handle(request("tk", null, null));
            assertThat(r.status()).isEqualTo(500);
            assertThat(r.code()).isEqualTo("target_not_found");
            assertGenericBody(r, "tenant-starter");
            assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        } finally {
            repository.deleteDeployment(a, true);
            repository.deleteDeployment(b, true);
        }
    }

    /** The 500 body names neither the process key, message name nor tenant layout; the log has them under the errorId. */
    private static void assertGenericBody(WebhookResponse r, String secretName) {
        assertThat(r.body()).doesNotContain(secretName).doesNotContain("tenantId");
        assertThat(r.errorId()).isNotBlank();
        ListAppender<ILoggingEvent> log = LOG_CAPTURE.get();
        assertThat(log.list)
                .anySatisfy(e -> assertThat(e.getFormattedMessage())
                        .contains(r.errorId())
                        .contains(secretName));
    }

    private static final ThreadLocal<ListAppender<ILoggingEvent>> LOG_CAPTURE = new ThreadLocal<>();

    @org.junit.jupiter.api.BeforeEach
    void captureHandlerLog() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(WebhookHandler.class)).addAppender(appender);
        LOG_CAPTURE.set(appender);
    }

    @org.junit.jupiter.api.AfterEach
    void releaseHandlerLog() {
        ((Logger) LoggerFactory.getLogger(WebhookHandler.class)).detachAppender(LOG_CAPTURE.get());
        LOG_CAPTURE.remove();
    }

    @Test
    void aSuspendedProcessKeyIsAnEngineFailureNotATargetError() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        repository.suspendProcessDefinitionByKey("starter");
        try {
            WebhookResponse r = handler(
                            new InMemoryIdempotencyStore(),
                            WebhookRoute.builder("suspended-key")
                                    .processDefinitionKey("starter")
                                    .allowUnauthenticated(true)
                                    .build())
                    .handle(request("suspended-key", null, null));
            // the definition exists (suspended): the engine refuses the start, which is its own failure
            assertThat(r.status()).isEqualTo(500);
            assertThat(r.code()).isEqualTo("engine_failure");
        } finally {
            repository.activateProcessDefinitionByKey("starter");
        }
    }

    @Test
    void aTenantBoundKeyRouteWithoutADefinitionInThatTenantIsATargetError() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String a = deployForTenant(repository, "tenant-a");
        try {
            WebhookResponse r = handler(
                            new InMemoryIdempotencyStore(),
                            WebhookRoute.builder("tenant-c")
                                    .processDefinitionKey("tenant-starter")
                                    .tenantId("tenant-c")
                                    .allowUnauthenticated(true)
                                    .build())
                    .handle(request("tenant-c", null, null));
            assertThat(r.status()).isEqualTo(500);
            assertThat(r.code()).isEqualTo("target_not_found");
            assertThat(runtime.createProcessInstanceQuery().count()).isZero();
        } finally {
            repository.deleteDeployment(a, true);
        }
    }

    @Test
    void aTenantBoundCorrelatingRouteDoesNotSeeAnInstanceWaitingInAnotherTenant() {
        RepositoryService repository = engine.getProcessEngine().getRepositoryService();
        String b = repository
                .createDeployment()
                .tenantId("tenant-b")
                .addClasspathResource("bpmn/both.bpmn")
                .deploy()
                .getId();
        try {
            runtime.createProcessInstanceByKey("waits-on-both")
                    .processDefinitionTenantId("tenant-b")
                    .businessKey("tb")
                    .execute();
            WebhookResponse r = handler(
                            new InMemoryIdempotencyStore(),
                            both().tenantId("tenant-a").build())
                    .handle(request("both", "tb", null));
            assertThat(r.status()).isEqualTo(404);
            assertThat(r.code()).isEqualTo("no_correlation_target");
            assertThat(runtime.createExecutionQuery().activityId("BothWait").count())
                    .isEqualTo(1);
        } finally {
            repository.deleteDeployment(b, true);
        }
    }

    @Test
    void correlationKeysClassifyNoMatchAndSeveralMatchesLikeABusinessKey() {
        WebhookHandler h = handler(
                new InMemoryIdempotencyStore(),
                WebhookRoute.builder("pay")
                        .messageName("payment_succeeded")
                        .correlationKey("invoice", "$.invoice")
                        .correlationKey("qty", "$.qty")
                        .allowUnauthenticated(true)
                        .build());
        WebhookRequest.Builder base = WebhookRequest.builder("pay").header("Content-Type", "application/json");

        assertThat(h.handle(base.body("{\"invoice\":\"none\",\"qty\":5}").build())
                        .code())
                .isEqualTo("no_correlation_target");

        // a typed long is compared as a long
        runtime.startProcessInstanceByKey("waiter", Map.of("invoice", "inv-1", "qty", 5L));
        runtime.startProcessInstanceByKey("waiter", Map.of("invoice", "inv-1", "qty", 5L));
        WebhookResponse two =
                h.handle(base.body("{\"invoice\":\"inv-1\",\"qty\":5}").build());
        assertThat(two.status()).isEqualTo(409);
        assertThat(two.code()).isEqualTo("ambiguous_correlation_target");
        // one criterion differing leaves no match
        assertThat(h.handle(base.body("{\"invoice\":\"inv-1\",\"qty\":6}").build())
                        .status())
                .isEqualTo(404);
        assertThat(runtime.createExecutionQuery().activityId("Wait").count()).isEqualTo(2);
    }

    @Test
    void aStoreThatCannotRecordTheSuccessAnswersSuccessAndHoldsDuplicatesBack() {
        InMemoryIdempotencyStore inner = new InMemoryIdempotencyStore();
        IdempotencyStore noRecord = new IdempotencyStore() {
            @Override
            public IdempotencyClaim claim(String route, String key, Duration processingTimeout) {
                return inner.claim(route, key, processingTimeout);
            }

            @Override
            public void complete(String route, String key, String result, Duration ttl) {
                throw new IdempotencyStoreException("store lost");
            }

            @Override
            public void release(String route, String key, String token) {
                throw new AssertionError("a processed delivery must not release its claim");
            }
        };
        WebhookHandler h = handler(
                noRecord,
                WebhookRoute.builder("placed")
                        .processDefinitionKey("starter")
                        .idempotencyKey("header:X-Id")
                        .allowUnauthenticated(true)
                        .build());

        assertThat(h.handle(request("placed", null, "nr-1")).status()).isEqualTo(202);
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);
        // the claim stays: the retry is held back (not processed twice) until it expires
        WebhookResponse retry = h.handle(request("placed", null, "nr-1"));
        assertThat(retry.status()).isEqualTo(503);
        assertThat(retry.code()).isEqualTo("delivery_in_progress");
        assertThat(runtime.createProcessInstanceQuery().count()).isEqualTo(1);
    }

    private static DataSource h2(String name) {
        String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        return (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                HandlerFailureModesTest.class.getClassLoader(), new Class<?>[] {DataSource.class}, (p, m, a) -> {
                    if (m.getName().equals("getConnection")) {
                        Connection c = DriverManager.getConnection(url);
                        c.setAutoCommit(false);
                        return c;
                    }
                    throw new UnsupportedOperationException(m.getName());
                });
    }

    @Test
    void theHandlerAndTheJdbcStoreAgreeOnInFlightDuplicatesAndClaimOwnership() throws Exception {
        JdbcIdempotencyStore store = new JdbcIdempotencyStore(
                h2("t" + UUID.randomUUID().toString().replace("-", "")),
                JdbcIdempotencyStore.DEFAULT_TABLE,
                true,
                java.time.Clock.systemUTC());
        WebhookRoute placed = WebhookRoute.builder("placed")
                .processDefinitionKey("starter")
                .idempotencyKey("header:X-Id")
                .allowUnauthenticated(true)
                .build();
        WebhookRoute failing = WebhookRoute.builder("failing")
                .processDefinitionKey("failing")
                .idempotencyKey("header:X-Id")
                .allowUnauthenticated(true)
                .build();
        WebhookHandler h = handler(store, placed, failing);

        // another node holds a JDBC claim that has not finished
        IdempotencyClaim first = store.claim("placed", "j-1", Duration.ofMinutes(5));
        assertThat(first.acquired()).isTrue();
        WebhookResponse inFlight = h.handle(request("placed", null, "j-1"));
        assertThat(inFlight.status()).isEqualTo(503);
        assertThat(inFlight.code()).isEqualTo("delivery_in_progress");
        assertThat(runtime.createProcessInstanceQuery().count()).isZero();

        // the other node fails and releases with its token: the retry is processed, then it is a duplicate
        store.release("placed", "j-1", first.token());
        assertThat(h.handle(request("placed", null, "j-1")).status()).isEqualTo(202);
        WebhookResponse duplicate = h.handle(request("placed", null, "j-1"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(JSON.readTree(duplicate.body()).get("processInstanceId").asText())
                .isNotBlank();

        // a delivery that fails through the handler releases its own token: the retry runs again, not "duplicate"
        assertThat(h.handle(request("failing", null, "j-2")).code()).isEqualTo("engine_failure");
        assertThat(h.handle(request("failing", null, "j-2")).code()).isEqualTo("engine_failure");
    }

    private static String deployForTenant(RepositoryService repository, String tenant) {
        return repository
                .createDeployment()
                .tenantId(tenant)
                .addClasspathResource("bpmn/tenant-starter.bpmn")
                .deploy()
                .getId();
    }
}
