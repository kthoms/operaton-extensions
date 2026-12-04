/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import io.github.kthoms.operaton.connector.webhook.auth.RequestVerifier;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyClaim;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.webhook.idempotency.IdempotencyStoreException;
import java.io.IOException;
import java.io.InputStream;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.exception.NotFoundException;
import org.operaton.bpm.engine.exception.NullValueException;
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

    private final RuntimeService runtimeService;
    private final Map<String, WebhookRoute> routes;
    private final IdempotencyStore store;
    private final Duration processingTimeout;
    private final Clock clock;

    /** Creates a handler with the system clock and {@link #DEFAULT_PROCESSING_TIMEOUT}. */
    public WebhookHandler(RuntimeService runtimeService, Collection<WebhookRoute> routes, IdempotencyStore store) {
        this(runtimeService, routes, store, DEFAULT_PROCESSING_TIMEOUT, Clock.systemUTC());
    }

    /**
     * @param runtimeService the engine's runtime service
     * @param routes the routes; ids must be unique
     * @param store the idempotency store; may be {@code null} when no route has an idempotency key
     * @param processingTimeout how long a claimed, unfinished delivery blocks its duplicates
     * @param clock the time source (replay protection, receipt time)
     * @throws IllegalArgumentException for duplicate route ids, or a route with an idempotency key and no store
     */
    public WebhookHandler(
            RuntimeService runtimeService,
            Collection<WebhookRoute> routes,
            IdempotencyStore store,
            Duration processingTimeout,
            Clock clock) {
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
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
            rejection = toRejection(route, e);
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
        MappedRequest mapped = route.map(parsed);

        boolean claimed = false;
        if (mapped.idempotencyKey() != null) {
            IdempotencyClaim claim = claim(route, mapped.idempotencyKey());
            if (!claim.acquired()) {
                LOG.info("Webhook route '{}': duplicate delivery ignored", route.id());
                String original = claim.result() == null || claim.result().isEmpty() ? null : claim.result();
                return WebhookResponse.duplicate(route.onDuplicate().status(), route.id(), original);
            }
            claimed = true;
        }
        WebhookResponse response;
        try {
            response = dispatch(route, mapped);
        } catch (RuntimeException failure) {
            if (claimed) {
                release(route, mapped.idempotencyKey());
            }
            throw toRejection(route, failure);
        }
        if (claimed) {
            complete(route, mapped.idempotencyKey(), response.processInstanceId());
        }
        LOG.debug("Webhook route '{}': {} (instance {})", route.id(), response.code(), response.processInstanceId());
        return response;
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

    private void release(WebhookRoute route, String key) {
        try {
            store.release(route.id(), key);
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

    private static String instanceId(MessageCorrelationResult result) {
        if (result.getExecution() != null) {
            return result.getExecution().getProcessInstanceId();
        }
        return result.getProcessInstance() == null
                ? null
                : result.getProcessInstance().getId();
    }

    private RequestRejectedException toRejection(WebhookRoute route, RuntimeException failure) {
        if (failure instanceof RequestRejectedException rejected) {
            return rejected;
        }
        if (failure instanceof IdempotencyStoreException store) {
            return unavailable(route, store);
        }
        if (failure instanceof MismatchingMessageCorrelationException mismatch) {
            return mismatch(route, mismatch);
        }
        String errorId = UUID.randomUUID().toString();
        if (failure instanceof OptimisticLockingException || hasTransientCause(failure)) {
            LOG.error("Webhook route '{}': engine temporarily unavailable (errorId {})", route.id(), errorId, failure);
            return new RequestRejectedException(
                    503,
                    "engine_unavailable",
                    "the engine could not process the delivery right now, retry later (errorId %s)".formatted(errorId),
                    Map.of("Retry-After", "5"),
                    failure,
                    errorId);
        }
        if (failure instanceof NotFoundException || isUndeployed(failure)) {
            LOG.error(
                    "Webhook route '{}': the engine does not know what the route targets (errorId {})",
                    route.id(),
                    errorId,
                    failure);
            return new RequestRejectedException(
                    500,
                    "target_not_found",
                    "the route's process definition or message is not deployed (errorId %s)".formatted(errorId),
                    Map.of(),
                    failure,
                    errorId);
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

    /** Starting an unknown definition key is a NullValueException saying "no processes deployed with key". */
    private static boolean isUndeployed(RuntimeException failure) {
        return failure instanceof NullValueException
                && failure.getMessage() != null
                && failure.getMessage().contains("deployed");
    }

    private static RequestRejectedException mismatch(
            WebhookRoute route, MismatchingMessageCorrelationException mismatch) {
        String detail = mismatch.getMessage() == null ? "" : mismatch.getMessage();
        if (detail.contains("No process definition or execution matches")) {
            return new RequestRejectedException(
                    404,
                    "no_correlation_target",
                    "no process instance is waiting for message '%s' with the delivery's business key and correlation keys"
                            .formatted(route.messageName()),
                    Map.of(),
                    mismatch);
        }
        return new RequestRejectedException(
                409,
                "ambiguous_correlation_target",
                "more than one process instance is waiting for message '%s' with the delivery's business key and correlation keys"
                        .formatted(route.messageName()),
                Map.of(),
                mismatch);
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
                Map.of("Retry-After", "5"),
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
