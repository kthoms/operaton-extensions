/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import io.github.kthoms.operaton.connector.webhook.auth.RequestVerifier;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyClaim;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStoreException;
import io.github.kthoms.operaton.connector.webhook.internal.LongText;
import java.io.IOException;
import java.io.InputStream;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.exception.NotFoundException;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.ServiceImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.repository.ProcessDefinitionQuery;
import org.operaton.bpm.engine.runtime.ExecutionQuery;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns deliveries into engine calls: the framework-neutral core of the connector. Transports (the servlet controller of
 * the Spring Boot starter, the JDK HTTP server) read the HTTP request into a {@link WebhookRequest} and write the
 * returned {@link WebhookResponse}.
 *
 * <p>For one delivery the handler, in this order: finds the route (404), accepts only POST (405), enforces the body
 * limit (413), runs the route's verifiers (401, 403), interprets the body (415, 422) and maps it (422), claims the
 * idempotency key (duplicate: 409 or 200), and starts the process (202) or correlates the message (200). Engine
 * failures are 500, or 503 when a retry may succeed (optimistic locking, a transient database failure, an unavailable
 * idempotency store); a failed delivery releases its idempotency claim so that the sender's retry is processed. No
 * failure is swallowed: rejections are logged at WARN and engine failures at ERROR with an {@code errorId} that is
 * also in the response; secrets and payloads are never logged.
 *
 * <p>Delivery is at-least-once: a delivery that started a process but whose success could not be recorded can be
 * processed again after the processing timeout. Thread-safe: the handler is immutable and the engine and store are
 * thread-safe.
 */
public final class WebhookHandler {

    /** The default time a claimed but unfinished delivery blocks its duplicates: five minutes. */
    public static final Duration DEFAULT_PROCESSING_TIMEOUT = Duration.ofMinutes(5);

    private static final Logger LOG = LoggerFactory.getLogger(WebhookHandler.class);

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private static final String RETRY_AFTER_SECONDS = "5";

    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final Map<String, WebhookRoute> routes;
    private final IdempotencyStore store;
    private final Duration processingTimeout;
    private final Clock clock;
    private final int stringVariableLimit;

    /** Creates a handler with the system clock and {@link #DEFAULT_PROCESSING_TIMEOUT}. */
    public WebhookHandler(
            RuntimeService runtimeService,
            RepositoryService repositoryService,
            Collection<WebhookRoute> routes,
            IdempotencyStore store) {
        this(runtimeService, repositoryService, routes, store, DEFAULT_PROCESSING_TIMEOUT, Clock.systemUTC());
    }

    /**
     * A handler with the default {@code string-variable-limit} of {@value #DEFAULT_STRING_VARIABLE_LIMIT}
     * characters.
     *
     * @see #WebhookHandler(RuntimeService, RepositoryService, Collection, IdempotencyStore, Duration, Clock, int)
     */
    public WebhookHandler(
            RuntimeService runtimeService,
            RepositoryService repositoryService,
            Collection<WebhookRoute> routes,
            IdempotencyStore store,
            Duration processingTimeout,
            Clock clock) {
        this(runtimeService, repositoryService, routes, store, processingTimeout, clock, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param runtimeService the engine's runtime service
     * @param repositoryService the engine's repository service (classifies failed deliveries by what is deployed)
     * @param routes the routes; ids must be unique
     * @param store the idempotency store; may be {@code null} when no route has an idempotency key
     * @param processingTimeout how long a claimed, unfinished delivery blocks its duplicates
     * @param clock the time source (replay protection, receipt time)
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000: 2000 is the width of the
     *     engine's text column on Oracle, 4000 on the other databases; a longer value is stored as a JSON object
     *     value (needs Spin JSON in the engine) and never refuses the delivery
     * @throws IllegalArgumentException for duplicate route ids, a route with an idempotency key and no store, or a
     *     limit outside 1 to 4000
     */
    public WebhookHandler(
            RuntimeService runtimeService,
            RepositoryService repositoryService,
            Collection<WebhookRoute> routes,
            IdempotencyStore store,
            Duration processingTimeout,
            Clock clock,
            int stringVariableLimit) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
        this.repositoryService = Objects.requireNonNull(repositoryService, "repositoryService");
        Map<String, WebhookRoute> byId = new LinkedHashMap<>();
        for (WebhookRoute route : routes) {
            if (byId.put(route.id(), route) != null) {
                throw new IllegalArgumentException("Webhook route '%s' is defined twice".formatted(route.id()));
            }
            if (route.idempotencyKey() != null && store == null) {
                throw new IllegalArgumentException(
                        "Webhook route '%s' has an idempotency key, but no idempotency store is configured"
                                .formatted(route.id()));
            }
        }
        if (byId.isEmpty()) {
            throw new IllegalArgumentException("at least one webhook route is required");
        }
        this.routes = Map.copyOf(byId);
        this.store = store;
        if (processingTimeout.isZero() || processingTimeout.isNegative()) {
            throw new IllegalArgumentException("processingTimeout must be positive");
        }
        this.processingTimeout = processingTimeout;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** The longest text this handler stores as a string variable; a longer value becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The ids of the routes. */
    public Set<String> routeIds() {
        return routes.keySet();
    }

    /** The route with this id, {@code null} when there is none. */
    public WebhookRoute route(String routeId) {
        return routes.get(routeId);
    }

    /**
     * How many body bytes a transport should read for a route at most: the route's limit plus one (so that an oversized
     * body is detected without reading it all), and nothing for an unknown route.
     */
    public OptionalLong readLimit(String routeId) {
        WebhookRoute route = routes.get(routeId);
        return route == null ? OptionalLong.empty() : OptionalLong.of(route.maxBodySize() + 1);
    }

    /**
     * Reads a request body for a route, at most the route's limit plus one byte.
     *
     * @throws IOException when the stream fails
     */
    public byte[] readBody(String routeId, InputStream in) throws IOException {
        OptionalLong limit = readLimit(routeId);
        if (limit.isEmpty()) {
            return new byte[0];
        }
        return in.readNBytes((int) Math.min(limit.getAsLong(), Integer.MAX_VALUE - 8));
    }

    /**
     * Handles one delivery. Never throws: every failure is a {@link WebhookResponse}.
     *
     * @param request the delivery
     * @return the response to send
     */
    public WebhookResponse handle(WebhookRequest request) {
        WebhookRoute route = routes.get(request.routeId());
        if (route == null) {
            LOG.warn("Webhook delivery for unknown route '{}'", sanitize(request.routeId()));
            return WebhookResponse.error(
                    404,
                    "unknown_route",
                    null,
                    "no webhook route '%s'".formatted(sanitize(request.routeId())),
                    null,
                    Map.of());
        }
        RequestRejectedException rejection;
        try {
            return process(route, request);
        } catch (RequestRejectedException e) {
            rejection = e;
            if (e.status() < 500) {
                LOG.warn(
                        "Webhook route '{}': delivery rejected with {} {}: {}",
                        route.id(),
                        e.status(),
                        e.code(),
                        e.getMessage());
            }
        } catch (RuntimeException e) {
            // anything not anticipated by the checks above: still a response, and logged at ERROR with an errorId
            rejection = toRejection(route, null, e);
        }
        return WebhookResponse.error(
                rejection.status(),
                rejection.code(),
                route.id(),
                rejection.getMessage(),
                rejection.errorId(),
                rejection.headers());
    }

    private WebhookResponse process(WebhookRoute route, WebhookRequest request) {
        if (!"POST".equals(request.method())) {
            throw new RequestRejectedException(
                    405, "method_not_allowed", "webhooks are delivered with POST", Map.of("Allow", "POST"), null);
        }
        if (request.body().length > route.maxBodySize()) {
            throw new RequestRejectedException(
                    413,
                    "payload_too_large",
                    "the body is larger than the limit of %d bytes".formatted(route.maxBodySize()));
        }
        Instant received = clock.instant();
        for (RequestVerifier verifier : route.verifiers()) {
            verifier.verify(request, received);
        }
        ParsedRequest parsed = ParsedRequest.parse(request, route.bodyFormat(), route.needsJson(), received);
        MappedRequest mapped = storable(route.map(parsed));

        IdempotencyClaim claim = null;
        if (mapped.idempotencyKey() != null) {
            claim = claim(route, mapped.idempotencyKey());
            if (claim.inFlight()) {
                // The first delivery has not finished and may still fail (and release its claim): acknowledging this
                // one as a duplicate would make the sender stop retrying a delivery that may never be processed.
                LOG.info("Webhook route '{}': a duplicate arrived while the first delivery is in flight", route.id());
                throw new RequestRejectedException(
                        503,
                        "delivery_in_progress",
                        "a delivery with this idempotency key is being processed, retry later",
                        Map.of("Retry-After", RETRY_AFTER_SECONDS),
                        null);
            }
            if (!claim.acquired()) {
                LOG.info("Webhook route '{}': duplicate delivery ignored", route.id());
                String original = claim.result() == null || claim.result().isEmpty() ? null : claim.result();
                return WebhookResponse.duplicate(route.onDuplicate().status(), route.id(), original);
            }
        }
        WebhookResponse response;
        try {
            response = dispatch(route, mapped);
        } catch (RuntimeException failure) {
            if (claim != null) {
                release(route, mapped.idempotencyKey(), claim.token());
            }
            throw toRejection(route, mapped, failure);
        }
        if (claim != null) {
            complete(route, mapped.idempotencyKey(), response.processInstanceId());
        }
        LOG.debug("Webhook route '{}': {} (instance {})", route.id(), response.code(), response.processInstanceId());
        return response;
    }

    /**
     * The mapped request with every text variable that is longer than the string-variable-limit turned into a JSON
     * object value: the engine stores a string variable in at most 2000 (Oracle) or 4000 characters, and a longer value
     * would fail the whole delivery at the database. A delivery is never refused for the length of a value; an engine
     * without a JSON serializer fails it with an explanation (500, logged with an errorId) before anything is claimed
     * or started.
     */
    private MappedRequest storable(MappedRequest mapped) {
        Map<String, Object> variables = new HashMap<>();
        mapped.variables().forEach((name, value) -> variables.put(name, storable(value)));
        return new MappedRequest(mapped.businessKey(), mapped.correlationKeys(), variables, mapped.idempotencyKey());
    }

    private Object storable(Object value) {
        if (value instanceof String text && text.length() > stringVariableLimit) {
            return LongText.value(value, stringVariableLimit, engineConfiguration());
        }
        return value;
    }

    /**
     * The configuration of the engine behind the runtime service. A delivery is handled on a transport thread, outside
     * any engine command, so the configuration is read by a command, and only for a value over the limit; it is needed
     * to tell whether the engine can store a JSON object value.
     */
    private ProcessEngineConfigurationImpl engineConfiguration() {
        if (!(runtimeService instanceof ServiceImpl service)) {
            throw new IllegalStateException(
                    "The runtime service is a " + runtimeService.getClass().getName()
                            + ", not an engine service: cannot find the engine's configuration to store a long value as a JSON"
                            + " object value");
        }
        return service.getCommandExecutor().execute(commandContext -> Context.getProcessEngineConfiguration());
    }

    private IdempotencyClaim claim(WebhookRoute route, String key) {
        try {
            return store.claim(route.id(), key, processingTimeout);
        } catch (IdempotencyStoreException e) {
            throw unavailable(route, e);
        }
    }

    private void complete(WebhookRoute route, String key, String instanceId) {
        try {
            store.complete(route.id(), key, instanceId, route.idempotencyTtl());
        } catch (RuntimeException e) {
            // the engine call succeeded, so the sender must not be told to retry: answer success, but make the
            // problem impossible to miss. Until the claim expires duplicates are held back; after that they run again.
            LOG.error(
                    "Webhook route '{}': the delivery was processed (instance {}) but its idempotency record could not be completed; a redelivery after {} may start the process again",
                    route.id(),
                    instanceId,
                    processingTimeout,
                    e);
        }
    }

    private void release(WebhookRoute route, String key, String token) {
        try {
            store.release(route.id(), key, token);
        } catch (RuntimeException e) {
            LOG.error(
                    "Webhook route '{}': could not release the idempotency claim after a failed delivery; retries are held back for up to {}",
                    route.id(),
                    processingTimeout,
                    e);
        }
    }

    private WebhookResponse dispatch(WebhookRoute route, MappedRequest mapped) {
        if (route.correlates(mapped)) {
            MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(route.messageName());
            if (route.tenantId() != null) {
                builder.tenantId(route.tenantId());
            }
            if (mapped.businessKey() != null) {
                builder.processInstanceBusinessKey(mapped.businessKey());
            }
            mapped.correlationKeys().forEach(builder::processInstanceVariableEquals);
            // A correlating route must only ever reach a waiting instance. Without this the engine falls back to a
            // message START event of the same name when no execution matches, and a route that promises "correlate"
            // would start a process (and answer 200).
            executionsOnly(builder);
            MessageCorrelationResult result =
                    builder.setVariables(mapped.variables()).correlateWithResult();
            return WebhookResponse.correlated(route.id(), instanceId(result), mapped.businessKey());
        }
        if (route.processDefinitionKey() != null) {
            ProcessInstantiationBuilder builder =
                    runtimeService.createProcessInstanceByKey(route.processDefinitionKey());
            if (route.tenantId() != null) {
                builder.processDefinitionTenantId(route.tenantId());
            }
            if (mapped.businessKey() != null) {
                builder.businessKey(mapped.businessKey());
            }
            ProcessInstance instance = builder.setVariables(mapped.variables()).execute();
            return WebhookResponse.accepted(route.id(), instance.getId(), mapped.businessKey());
        }
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(route.messageName());
        if (route.tenantId() != null) {
            builder.tenantId(route.tenantId());
        }
        ProcessInstance instance = builder.setVariables(mapped.variables()).correlateStartMessage();
        return WebhookResponse.accepted(route.id(), instance.getId(), null);
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which correlating routes need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }

    private static String instanceId(MessageCorrelationResult result) {
        if (result.getExecution() != null) {
            return result.getExecution().getProcessInstanceId();
        }
        return result.getProcessInstance() == null
                ? null
                : result.getProcessInstance().getId();
    }

    /**
     * Turns a failure into the response. The status is decided by the failure's type and by the state of the engine
     * (queries), never by the wording of an engine message.
     */
    private RequestRejectedException toRejection(WebhookRoute route, MappedRequest mapped, RuntimeException failure) {
        if (failure instanceof RequestRejectedException rejected) {
            return rejected;
        }
        if (failure instanceof IdempotencyStoreException store) {
            return unavailable(route, store);
        }
        try {
            return classify(route, mapped, failure, true);
        } catch (RuntimeException queryFailure) {
            // the engine state could not be asked (the database failing right after the failed dispatch, a pool
            // timeout): the failure that stopped the delivery must still be what is logged, with the query failure
            // attached, and the answer is the one its type alone gives
            failure.addSuppressed(queryFailure);
            return classify(route, mapped, failure, false);
        }
    }

    private RequestRejectedException classify(
            WebhookRoute route, MappedRequest mapped, RuntimeException failure, boolean askEngineState) {
        if (askEngineState && failure instanceof MismatchingMessageCorrelationException mismatch) {
            RequestRejectedException classified = mismatch(route, mapped, mismatch);
            if (classified != null) {
                return classified;
            }
        }
        String errorId = UUID.randomUUID().toString();
        if (failure instanceof OptimisticLockingException || hasTransientCause(failure)) {
            LOG.error("Webhook route '{}': engine temporarily unavailable (errorId {})", route.id(), errorId, failure);
            return new RequestRejectedException(
                    503,
                    "engine_unavailable",
                    "the engine could not process the delivery right now, retry later (errorId %s)".formatted(errorId),
                    Map.of("Retry-After", RETRY_AFTER_SECONDS),
                    failure,
                    errorId);
        }
        StartKey startKey = askEngineState ? startKeyState(route, failure) : StartKey.PRESENT;
        if (startKey == StartKey.AMBIGUOUS) {
            return targetNotFound(
                    route,
                    "the process definition key '%s' is deployed for more than one tenant: set the route's tenantId"
                            .formatted(route.processDefinitionKey()),
                    errorId,
                    failure);
        }
        if (failure instanceof NotFoundException || startKey == StartKey.MISSING) {
            return targetNotFound(route, "the route's process definition or message is not deployed", errorId, failure);
        }
        if (failure instanceof ProcessEngineException) {
            LOG.error("Webhook route '{}': the engine failed the delivery (errorId {})", route.id(), errorId, failure);
            return new RequestRejectedException(
                    500,
                    "engine_failure",
                    "the engine failed to process the delivery: %s (errorId %s)"
                            .formatted(failure.getClass().getSimpleName(), errorId),
                    Map.of(),
                    failure,
                    errorId);
        }
        LOG.error("Webhook route '{}': unexpected failure (errorId {})", route.id(), errorId, failure);
        return new RequestRejectedException(
                500,
                "internal_error",
                "unexpected failure: %s (errorId %s)"
                        .formatted(failure.getClass().getSimpleName(), errorId),
                Map.of(),
                failure,
                errorId);
    }

    /**
     * The route's target cannot be reached. The response is generic (code and errorId): the process definition key,
     * message name and tenant layout are configuration the sender must not learn; they are in the log under the
     * errorId.
     */
    private static RequestRejectedException targetNotFound(
            WebhookRoute route, String detail, String errorId, RuntimeException failure) {
        LOG.error("Webhook route '{}': {} (errorId {})", route.id(), detail, errorId, failure);
        return new RequestRejectedException(
                500,
                "target_not_found",
                "the route's target cannot be started or reached, see the log under errorId %s".formatted(errorId),
                Map.of(),
                failure,
                errorId);
    }

    private enum StartKey {
        /** Not a failed start of a definition key, or the definition is there and the failure is another one. */
        PRESENT,
        MISSING,
        /** Deployed for several tenants and the route names none: the engine refuses to choose. */
        AMBIGUOUS
    }

    /**
     * What the engine's state says about the key of a failed process start: asked of the engine, never read from the
     * exception's text. A route with a tenant looks at that tenant; a route without one looks across all tenants, as
     * the engine does when it starts by key.
     */
    private StartKey startKeyState(WebhookRoute route, RuntimeException failure) {
        if (route.processDefinitionKey() == null || !(failure instanceof ProcessEngineException)) {
            return StartKey.PRESENT;
        }
        ProcessDefinitionQuery query =
                repositoryService.createProcessDefinitionQuery().processDefinitionKey(route.processDefinitionKey());
        if (route.tenantId() != null) {
            return query.tenantIdIn(route.tenantId()).count() == 0 ? StartKey.MISSING : StartKey.PRESENT;
        }
        long tenants = query.list().stream()
                .map(definition -> String.valueOf(definition.getTenantId()))
                .distinct()
                .count();
        if (tenants == 0) {
            return StartKey.MISSING;
        }
        return tenants > 1 ? StartKey.AMBIGUOUS : StartKey.PRESENT;
    }

    /**
     * Classifies a refused correlation by the engine's state: how many executions wait for the message (correlating
     * route), or how many active process definitions start on it (message start route).
     *
     * @return the rejection, {@code null} when the state does not explain the failure (the caller reports an engine
     *     failure then)
     */
    private RequestRejectedException mismatch(
            WebhookRoute route, MappedRequest mapped, MismatchingMessageCorrelationException mismatch) {
        String message = route.messageName();
        if (mapped != null && route.correlates(mapped)) {
            long waiting = waitingExecutions(route, mapped);
            if (waiting == 0 || waiting > 1) {
                // the response is generic (the message name is configuration the sender must not learn); the log has it
                String errorId = UUID.randomUUID().toString();
                boolean none = waiting == 0;
                LOG.warn(
                        "Webhook route '{}': {} process instance(s) wait for message '{}' with the delivery's business key and correlation keys (errorId {})",
                        route.id(),
                        waiting,
                        message,
                        errorId);
                return new RequestRejectedException(
                        none ? 404 : 409,
                        none ? "no_correlation_target" : "ambiguous_correlation_target",
                        none
                                ? "no process instance is waiting for this delivery's business key and correlation keys (errorId %s)"
                                        .formatted(errorId)
                                : "more than one process instance is waiting for this delivery's business key and correlation keys (errorId %s)"
                                        .formatted(errorId),
                        Map.of(),
                        mismatch,
                        errorId);
            }
            return null;
        }
        long starting = startingDefinitions(route);
        String errorId = UUID.randomUUID().toString();
        if (starting == 0) {
            return targetNotFound(
                    route,
                    "no deployed, active process definition starts on message '%s'".formatted(message),
                    errorId,
                    mismatch);
        }
        if (starting > 1) {
            return targetNotFound(
                    route,
                    "%d process definitions start on message '%s' (one per tenant?): set the route's tenantId"
                            .formatted(starting, message),
                    errorId,
                    mismatch);
        }
        return null;
    }

    /** The executions the engine would correlate the route's message to: same criteria as its correlation. */
    private long waitingExecutions(WebhookRoute route, MappedRequest mapped) {
        ExecutionQuery query = runtimeService
                .createExecutionQuery()
                .messageEventSubscriptionName(route.messageName())
                .active();
        if (route.tenantId() != null) {
            query.tenantIdIn(route.tenantId());
        }
        if (mapped.businessKey() != null) {
            query.processInstanceBusinessKey(mapped.businessKey());
        }
        mapped.correlationKeys().forEach(query::processVariableValueEquals);
        return query.count();
    }

    /** The active process definitions with a message start event for the route's message. */
    private long startingDefinitions(WebhookRoute route) {
        ProcessDefinitionQuery query = repositoryService
                .createProcessDefinitionQuery()
                .messageEventSubscriptionName(route.messageName())
                .active();
        if (route.tenantId() != null) {
            query.tenantIdIn(route.tenantId());
        }
        return query.count();
    }

    private RequestRejectedException unavailable(WebhookRoute route, IdempotencyStoreException failure) {
        String errorId = UUID.randomUUID().toString();
        LOG.error(
                "Webhook route '{}': the idempotency store failed, the delivery is not processed (errorId {})",
                route.id(),
                errorId,
                failure);
        return new RequestRejectedException(
                503,
                "idempotency_store_unavailable",
                "duplicates cannot be detected right now, retry later (errorId %s)".formatted(errorId),
                Map.of("Retry-After", RETRY_AFTER_SECONDS),
                failure,
                errorId);
    }

    private static boolean hasTransientCause(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTransientException
                    || cause instanceof SQLRecoverableException
                    || cause instanceof SQLNonTransientConnectionException) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    /** Route ids come from the URL: keep log lines on one line and bounded. */
    private static String sanitize(String routeId) {
        String clean = routeId.replaceAll("[\\p{Cntrl}]", "?");
        return clean.length() > 64 ? clean.substring(0, 64) + "..." : clean;
    }
}
