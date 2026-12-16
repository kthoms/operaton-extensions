/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.cloudevents.CloudEvent;
import io.cloudevents.SpecVersion;
import io.cloudevents.core.format.EventDeserializationException;
import io.cloudevents.core.message.Encoding;
import io.cloudevents.core.message.MessageReader;
import io.cloudevents.http.HttpMessageFactory;
import io.cloudevents.rw.CloudEventRWException;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyClaim;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyStore;
import io.github.kthoms.operaton.connector.cloudevents.inbound.idempotency.IdempotencyStoreException;
import io.github.kthoms.operaton.connector.cloudevents.internal.JsonErrors;
import io.github.kthoms.operaton.connector.cloudevents.internal.LongText;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.exception.NotFoundException;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.repository.ProcessDefinitionQuery;
import org.operaton.bpm.engine.runtime.ExecutionQuery;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns received CloudEvents into engine calls: the framework-neutral core of the inbound side. Transports (the
 * servlet controller of the Spring Boot starter, the JDK HTTP server) read the HTTP request into a
 * {@link DeliveryRequest} and write the returned {@link DeliveryResponse}.
 *
 * <p>The endpoint implements the CloudEvents 1.0 HTTP protocol binding (the CloudEvents Java SDK reads binary and
 * structured JSON events; batches are not supported) and answers the HTTP webhook validation handshake of the
 * CloudEvents specification ({@code OPTIONS} with {@code WebHook-Request-Origin}). For one event the handler, in this
 * order: accepts only {@code POST} (405), enforces the body limit (413), checks the token (401, 403), reads the event
 * (400, 415; only specversion 1.0), finds the first route that matches type and subject (404), maps it (422; a mapped text longer than the
 * string-variable-limit on an engine without a JSON serializer is a deployment fault, 500 internal_error), claims
 * the idempotency key {@code source + id} (a duplicate whose first delivery has finished: 200 or 409; one whose first
 * delivery is still in flight: 503 with {@code Retry-After}, so that the sender retries), and starts the process (202) or correlates the
 * message (200). Engine failures are 500, or 503 when a retry may succeed (optimistic locking, a transient database
 * failure, an unavailable idempotency store); a failed delivery releases its idempotency claim so that the sender's
 * retry is processed. No failure is swallowed: rejections are logged at WARN and engine failures at ERROR with an
 * {@code errorId} that is also in the response; tokens and event data are never logged.
 *
 * <p>Delivery is at-least-once: a delivery that started a process but whose success could not be recorded can be
 * processed again after the processing timeout. Thread-safe: the handler is immutable and the engine and store are
 * thread-safe.
 */
public final class CloudEventsHandler {

    /** The default limit of a request body: 1 MiB. */
    public static final long DEFAULT_MAX_BODY_SIZE = 1024 * 1024;

    /** The default time a claimed but unfinished delivery blocks its duplicates: five minutes. */
    public static final Duration DEFAULT_PROCESSING_TIMEOUT = Duration.ofMinutes(5);

    /** The default time an event id is remembered after a successful delivery: 24 hours. */
    public static final Duration DEFAULT_IDEMPOTENCY_TTL = Duration.ofHours(24);

    /** The longest business key: the width of the engine's business key column. */
    static final int MAX_BUSINESS_KEY_LENGTH = 255;

    private static final Logger LOG = LoggerFactory.getLogger(CloudEventsHandler.class);
    private static final String ALLOW = "POST, OPTIONS";
    private static final long MAX_BODY_SIZE_LIMIT = 256L * 1024 * 1024;
    private static final String RETRY_AFTER_SECONDS = "5";

    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final List<CloudEventRoute> routes;
    private final IdempotencyStore store;
    private final TokenVerifier verifier;
    private final long maxBodySize;
    private final int stringVariableLimit;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final Duration processingTimeout;
    private final Duration idempotencyTtl;
    private final DuplicateResponse onDuplicate;
    private final Set<String> allowedOrigins;

    private CloudEventsHandler(Builder b) {
        this.runtimeService = Objects.requireNonNull(b.runtimeService, "runtimeService");
        this.repositoryService = Objects.requireNonNull(b.repositoryService, "repositoryService");
        if (b.routes.isEmpty()) {
            throw new IllegalArgumentException("at least one CloudEvents route is required");
        }
        Set<String> ids = new java.util.HashSet<>();
        for (CloudEventRoute route : b.routes) {
            if (!ids.add(route.id())) {
                throw new IllegalArgumentException("CloudEvents route '%s' is defined twice".formatted(route.id()));
            }
        }
        this.routes = List.copyOf(b.routes);
        this.store = Objects.requireNonNull(b.store, "idempotency store");
        if (b.verifier == null && !b.allowUnauthenticated) {
            throw new IllegalArgumentException(
                    "the CloudEvents endpoint has no authentication: configure a token, or declare the endpoint unauthenticated explicitly");
        }
        if (b.verifier != null && b.allowUnauthenticated) {
            throw new IllegalArgumentException(
                    "the CloudEvents endpoint cannot be both unauthenticated and have a token");
        }
        this.verifier = b.verifier;
        if (b.maxBodySize < 1 || b.maxBodySize > MAX_BODY_SIZE_LIMIT) {
            throw new IllegalArgumentException("maxBodySize must be between 1 byte and 256 MiB");
        }
        this.maxBodySize = b.maxBodySize;
        this.stringVariableLimit = LongText.checkLimit(b.stringVariableLimit);
        this.engineConfiguration = b.engineConfiguration;
        this.processingTimeout = positive(b.processingTimeout, "processingTimeout");
        this.idempotencyTtl = positive(b.idempotencyTtl, "idempotencyTtl");
        this.onDuplicate = Objects.requireNonNull(b.onDuplicate, "onDuplicate");
        this.allowedOrigins = Set.copyOf(b.allowedOrigins);
        if (allowedOrigins.isEmpty()) {
            LOG.warn(
                    "CloudEvents inbound endpoint: no allowed origins are configured, so the webhook validation handshake "
                            + "(OPTIONS with WebHook-Request-Origin) is answered for ANY origin without a token; "
                            + "configure the allowed origins of your senders");
        }
    }

    private static Duration positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    /**
     * Starts a handler for an engine. Both services are needed: the runtime service starts and correlates, and the two
     * together tell a missing target from an ambiguous one when the engine refuses.
     */
    public static Builder builder(RuntimeService runtimeService, RepositoryService repositoryService) {
        return new Builder(runtimeService, repositoryService);
    }

    /** The routes, in matching order. */
    public List<CloudEventRoute> routes() {
        return routes;
    }

    /**
     * Reads a request body, at most the limit plus one byte (so that an oversized body is detected without reading it
     * all).
     *
     * @throws IOException when the stream fails
     */
    public byte[] readBody(InputStream in) throws IOException {
        return in.readNBytes((int) Math.min(maxBodySize + 1, Integer.MAX_VALUE - 8));
    }

    /**
     * Handles one request. Never throws: every failure is a {@link DeliveryResponse}.
     *
     * @param request the request
     * @return the response to send
     */
    public DeliveryResponse handle(DeliveryRequest request) {
        RequestRejectedException rejection;
        try {
            return process(request);
        } catch (RequestRejectedException e) {
            rejection = e;
            if (e.status() < 500) {
                LOG.warn("CloudEvents delivery rejected with {} {}: {}", e.status(), e.code(), e.getMessage());
            }
        } catch (RuntimeException e) {
            // anything not anticipated by the checks: still a response, and logged at ERROR with an errorId
            rejection = toRejection(null, null, e);
        }
        return DeliveryResponse.error(
                rejection.status(),
                rejection.code(),
                null,
                rejection.getMessage(),
                rejection.errorId(),
                rejection.headers());
    }

    private DeliveryResponse process(DeliveryRequest request) {
        if ("OPTIONS".equals(request.method())) {
            return handshake(request);
        }
        if (!"POST".equals(request.method())) {
            throw new RequestRejectedException(
                    405, "method_not_allowed", "events are delivered with POST", Map.of("Allow", ALLOW), null, null);
        }
        if (request.body().length > maxBodySize) {
            throw new RequestRejectedException(
                    413, "payload_too_large", "the body is larger than the limit of %d bytes".formatted(maxBodySize));
        }
        if (verifier != null) {
            verifier.verify(request);
        }
        CloudEvent event = read(request);
        CloudEventRoute route = routes.stream()
                .filter(candidate -> candidate.matches(event.getType(), event.getSubject()))
                .findFirst()
                .orElseThrow(() -> new RequestRejectedException(
                        404,
                        "no_route",
                        "no route handles an event of type '%s'%s"
                                .formatted(
                                        sanitize(event.getType()),
                                        event.getSubject() == null
                                                ? ""
                                                : " with subject '" + sanitize(event.getSubject()) + "'")));
        ReceivedEvent received = new ReceivedEvent(event);
        MappedEvent mapped = storable(route, route.map(received));

        String key = idempotencyKey(event);
        IdempotencyClaim claim = claim(route, key);
        if (claim.inFlight()) {
            // The first delivery has not finished and may still fail (and release its claim): acknowledging this one
            // as a duplicate would make the sender stop retrying an event that may never be processed.
            LOG.info("CloudEvents route '{}': a duplicate arrived while the first delivery is in flight", route.id());
            throw new RequestRejectedException(
                    503,
                    "delivery_in_progress",
                    "an event with this source and id is being processed, retry later",
                    Map.of("Retry-After", RETRY_AFTER_SECONDS),
                    null,
                    null);
        }
        if (!claim.acquired()) {
            LOG.info("CloudEvents route '{}': duplicate event ignored", route.id());
            String original = claim.result().isEmpty() ? null : claim.result();
            return DeliveryResponse.duplicate(onDuplicate.status(), route.id(), event.getId(), original);
        }
        DeliveryResponse response;
        try {
            response = dispatch(route, event, mapped);
        } catch (RuntimeException failure) {
            release(route, key, claim.token());
            throw toRejection(route, mapped, failure);
        }
        complete(route, key, response.processInstanceId());
        LOG.debug(
                "CloudEvents route '{}': {} (instance {})", route.id(), response.code(), response.processInstanceId());
        return response;
    }

    /**
     * The engine stores a business key in a column of 255 characters, and a string variable in a column of limited
     * width: a longer business key fails the whole command inside the engine, and the sender would retry it forever, so
     * it is refused here with a 422 that names the lengths (never the value), and so is a correlation key longer than
     * the {@code string-variable-limit} (it would be stored as a JSON object value, which no string equals). A mapped
     * text longer than the limit is turned into a JSON object value (the one chokepoint, {@link LongText}); an engine
     * that cannot store one is a deployment fault, not bad input: the event is answered 500 {@code internal_error} with
     * an errorId (explanation in the log only) and the sender's retry succeeds once Spin JSON is added.
     */
    private MappedEvent storable(CloudEventRoute route, MappedEvent mapped) {
        if (mapped.businessKey() != null && mapped.businessKey().length() > MAX_BUSINESS_KEY_LENGTH) {
            throw RequestRejectedException.unmappable(
                    "the business key is %d characters long, the engine stores at most %d"
                            .formatted(mapped.businessKey().length(), MAX_BUSINESS_KEY_LENGTH));
        }
        mapped.correlationKeys().forEach((name, value) -> {
            if (value instanceof String text && text.length() > stringVariableLimit) {
                // a text that long is stored as a JSON object value, which no string equals, so the correlation could
                // never match (the same refusal as the Azure Service Bus connector); names the lengths, never the value
                throw RequestRejectedException.unmappable(
                        "correlation key '%s' has %d characters, the limit is %d (string-variable-limit)"
                                .formatted(name, text.length(), stringVariableLimit));
            }
        });
        Map<String, Object> variables = new HashMap<>();
        mapped.variables().forEach((name, value) -> {
            try {
                variables.put(name, LongText.value(value, stringVariableLimit, engineConfiguration));
            } catch (IllegalStateException e) {
                // A deployment fault (no Spin JSON), not bad input: answered 500 so the sender retries and the event is
                // processed once Spin is added. The explanation (which names plugins, i.e. engine setup) is only in the
                // log under the errorId, as the webhook connector does.
                String errorId = UUID.randomUUID().toString();
                LOG.error(
                        "CloudEvents route '{}': variable '{}' cannot be stored (errorId {}): {}",
                        route.id(),
                        name,
                        errorId,
                        e.getMessage());
                // no stack trace and no cause: the engine's own cause message quotes the value, which is never logged
                throw new RequestRejectedException(
                        500,
                        "internal_error",
                        "unexpected failure: the event could not be stored (errorId %s)".formatted(errorId),
                        Map.of(),
                        null,
                        errorId);
            }
        });
        return new MappedEvent(mapped.businessKey(), mapped.correlationKeys(), variables);
    }

    private DeliveryResponse handshake(DeliveryRequest request) {
        String origin = request.header("webhook-request-origin");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Allow", ALLOW);
        if (origin != null) {
            if (!allowedOrigins.isEmpty() && !allowedOrigins.contains(origin.trim())) {
                throw new RequestRejectedException(
                        403,
                        "origin_not_allowed",
                        "the origin '%s' is not allowed to deliver events".formatted(sanitize(origin)));
            }
            headers.put("WebHook-Allowed-Origin", origin.trim());
            headers.put("WebHook-Allowed-Rate", "*");
        }
        return DeliveryResponse.handshake(headers);
    }

    private static CloudEvent read(DeliveryRequest request) {
        String mediaType = request.mediaType();
        if (mediaType != null && mediaType.startsWith("application/cloudevents-batch")) {
            throw new RequestRejectedException(
                    415, "batch_not_supported", "batches of events are not supported; send one event per request");
        }
        if (request.body().length == 0 && request.header("ce-specversion") == null) {
            throw new RequestRejectedException(
                    400,
                    "invalid_cloudevent",
                    "the request carries no CloudEvent: no ce-specversion header and no body");
        }
        CloudEvent event;
        try {
            MessageReader reader = HttpMessageFactory.createReaderFromMultimap(request.headers(), request.body());
            if (reader.getEncoding() == Encoding.STRUCTURED || reader.getEncoding() == Encoding.BINARY) {
                event = reader.toEvent();
            } else {
                throw new RequestRejectedException(
                        415,
                        "unsupported_format",
                        "the request is neither a binary CloudEvent (ce-* headers) nor a structured one (application/cloudevents+json)");
            }
        } catch (CloudEventRWException e) {
            if (e.getKind() == CloudEventRWException.CloudEventRWExceptionKind.UNKNOWN_ENCODING) {
                throw new RequestRejectedException(
                        415,
                        "unsupported_format",
                        "the request is neither a binary CloudEvent (ce-* headers) nor a structured one (application/cloudevents+json)");
            }
            throw new RequestRejectedException(400, "invalid_cloudevent", "not a valid CloudEvent: " + describe(e));
        } catch (EventDeserializationException | IllegalArgumentException | IllegalStateException e) {
            throw new RequestRejectedException(400, "invalid_cloudevent", "not a valid CloudEvent: " + describe(e));
        }
        if (event.getSpecVersion() != SpecVersion.V1) {
            throw new RequestRejectedException(
                    400,
                    "unsupported_specversion",
                    "only CloudEvents specversion 1.0 is supported, got " + event.getSpecVersion());
        }
        return event;
    }

    /**
     * Why an event could not be read, safe to return and log: a JSON failure (the structured body) is described by its
     * location only, because Jackson quotes the input; anything else is the SDK's message about the attributes, bounded.
     */
    private static String describe(Exception failure) {
        JsonProcessingException json = JsonErrors.findJsonFailure(failure);
        return json != null ? "malformed JSON, " + JsonErrors.describe(json) : sanitize(failure.getMessage());
    }

    private static String idempotencyKey(CloudEvent event) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((event.getSource() + "\n" + event.getId()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    private IdempotencyClaim claim(CloudEventRoute route, String key) {
        try {
            return store.claim(route.id(), key, processingTimeout);
        } catch (IdempotencyStoreException e) {
            throw unavailable(route, e);
        }
    }

    private void complete(CloudEventRoute route, String key, String instanceId) {
        try {
            store.complete(route.id(), key, instanceId, idempotencyTtl);
        } catch (RuntimeException e) {
            // the engine call succeeded, so the sender must not be told to retry: answer success, but make the
            // problem impossible to miss. Until the claim expires duplicates are held back; after that they run again.
            LOG.error(
                    "CloudEvents route '{}': the event was processed (instance {}) but its idempotency record could not be completed; a redelivery after {} may start the process again",
                    route.id(),
                    instanceId,
                    processingTimeout,
                    e);
        }
    }

    private void release(CloudEventRoute route, String key, String token) {
        try {
            store.release(route.id(), key, token);
        } catch (RuntimeException e) {
            LOG.error(
                    "CloudEvents route '{}': could not release the idempotency claim after a failed delivery; retries are held back for up to {}",
                    route.id(),
                    processingTimeout,
                    e);
        }
    }

    private DeliveryResponse dispatch(CloudEventRoute route, CloudEvent event, MappedEvent mapped) {
        if (route.correlates()) {
            MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(route.messageName());
            if (route.tenantId() != null) {
                builder.tenantId(route.tenantId());
            }
            if (mapped.businessKey() != null) {
                builder.processInstanceBusinessKey(mapped.businessKey());
            }
            mapped.correlationKeys().forEach(builder::processInstanceVariableEquals);
            // A correlating route must only ever reach a waiting instance. Without this the engine falls back to a
            // message
            // START event of the same name when no execution matches, and a route that promises "correlate" would start
            // a process (and answer 200).
            executionsOnly(builder);
            MessageCorrelationResult result =
                    builder.setVariables(mapped.variables()).correlateWithResult();
            return DeliveryResponse.correlated(route.id(), event.getId(), instanceId(result), mapped.businessKey());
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
            return DeliveryResponse.accepted(route.id(), event.getId(), instance.getId(), mapped.businessKey());
        }
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(route.messageName());
        if (route.tenantId() != null) {
            builder.tenantId(route.tenantId());
        }
        ProcessInstance instance = builder.setVariables(mapped.variables()).correlateStartMessage();
        return DeliveryResponse.accepted(route.id(), event.getId(), instance.getId(), null);
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has had it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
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
    private RequestRejectedException toRejection(CloudEventRoute route, MappedEvent mapped, RuntimeException failure) {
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
            // timeout): the failure that stopped the event must still be what is logged, with the query failure
            // attached, and the answer is the one its type alone gives
            failure.addSuppressed(queryFailure);
            return classify(route, mapped, failure, false);
        }
    }

    private RequestRejectedException classify(
            CloudEventRoute route, MappedEvent mapped, RuntimeException failure, boolean askEngineState) {
        String where = route == null ? "CloudEvents endpoint" : "CloudEvents route '" + route.id() + "'";
        if (askEngineState && failure instanceof MismatchingMessageCorrelationException mismatch && route != null) {
            RequestRejectedException classified = mismatch(route, mapped, mismatch);
            if (classified != null) {
                return classified;
            }
        }
        String errorId = UUID.randomUUID().toString();
        if (failure instanceof OptimisticLockingException || hasTransientCause(failure)) {
            LOG.error("{}: engine temporarily unavailable (errorId {})", where, errorId, failure);
            return new RequestRejectedException(
                    503,
                    "engine_unavailable",
                    "the engine could not process the event right now, retry later (errorId %s)".formatted(errorId),
                    Map.of("Retry-After", RETRY_AFTER_SECONDS),
                    failure,
                    errorId);
        }
        StartKey startKey = askEngineState ? startKeyState(route, failure) : StartKey.PRESENT;
        if (startKey == StartKey.AMBIGUOUS) {
            return targetNotFound(
                    where,
                    "the process definition key '%s' is deployed for more than one tenant: set the route's tenantId"
                            .formatted(route.processDefinitionKey()),
                    errorId,
                    failure);
        }
        if (failure instanceof NotFoundException || startKey == StartKey.MISSING) {
            return targetNotFound(where, "the route's process definition or message is not deployed", errorId, failure);
        }
        if (failure instanceof ProcessEngineException) {
            LOG.error("{}: the engine failed the event (errorId {})", where, errorId, failure);
            return new RequestRejectedException(
                    500,
                    "engine_failure",
                    "the engine failed to process the event: %s (errorId %s)"
                            .formatted(failure.getClass().getSimpleName(), errorId),
                    Map.of(),
                    failure,
                    errorId);
        }
        LOG.error("{}: unexpected failure (errorId {})", where, errorId, failure);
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
     * errorId. Missing and ambiguous targets (several tenants) share the code; the log says which.
     */
    private static RequestRejectedException targetNotFound(
            String where, String detail, String errorId, RuntimeException failure) {
        LOG.error("{}: {} (errorId {})", where, detail, errorId, failure);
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
     * What the engine's state says about the key of a failed process start: asked of the engine, never read from
     * the exception's text. A route with a tenant looks at that tenant; a route without one looks across all tenants,
     * as the engine does when it starts by key.
     */
    private StartKey startKeyState(CloudEventRoute route, RuntimeException failure) {
        if (route == null || route.processDefinitionKey() == null || !(failure instanceof ProcessEngineException)) {
            return StartKey.PRESENT;
        }
        ProcessDefinitionQuery query =
                repositoryService.createProcessDefinitionQuery().processDefinitionKey(route.processDefinitionKey());
        if (route.tenantId() != null) {
            return query.tenantIdIn(route.tenantId()).count() == 0 ? StartKey.MISSING : StartKey.PRESENT;
        }
        // the latest version of each tenant: one row per tenant, whatever the number of versions
        long tenants = query.latestVersion().list().stream()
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
            CloudEventRoute route, MappedEvent mapped, MismatchingMessageCorrelationException mismatch) {
        String message = route.messageName();
        if (route.correlates()) {
            long waiting = waitingExecutions(route, mapped);
            if (waiting == 0 || waiting > 1) {
                // the response is generic (the message name, business key and tenant are configuration or data the
                // sender must not learn from an error); the log has them under the errorId
                String errorId = UUID.randomUUID().toString();
                boolean none = waiting == 0;
                LOG.warn(
                        "CloudEvents route '{}': {} process instance(s) wait for message '{}' with business key '{}' and correlation keys {}{} (errorId {})",
                        route.id(),
                        waiting,
                        message,
                        mapped == null ? null : mapped.businessKey(),
                        mapped == null ? null : mapped.correlationKeys().keySet(),
                        route.tenantId() == null ? "" : " in tenant '" + route.tenantId() + "'",
                        errorId);
                return new RequestRejectedException(
                        none ? 404 : 409,
                        none ? "no_correlation_target" : "ambiguous_correlation_target",
                        (none
                                        ? "no process instance is waiting for this event's business key and correlation keys"
                                        : "more than one process instance is waiting for this event's business key and correlation keys")
                                + " (errorId %s)".formatted(errorId),
                        Map.of(),
                        mismatch,
                        errorId);
            }
            return null;
        }
        long starting = startingDefinitions(route);
        String where = "CloudEvents route '" + route.id() + "'";
        String errorId = UUID.randomUUID().toString();
        if (starting == 0) {
            return targetNotFound(
                    where,
                    "no deployed, active process definition starts on message '%s'".formatted(message),
                    errorId,
                    mismatch);
        }
        if (starting > 1) {
            return targetNotFound(
                    where,
                    "%d process definitions start on message '%s' (one per tenant?): set the route's tenantId"
                            .formatted(starting, message),
                    errorId,
                    mismatch);
        }
        return null;
    }

    /** The executions the engine would correlate the route's message to: same criteria as its correlation. */
    private long waitingExecutions(CloudEventRoute route, MappedEvent mapped) {
        ExecutionQuery query = runtimeService
                .createExecutionQuery()
                .messageEventSubscriptionName(route.messageName())
                .active();
        if (route.tenantId() != null) {
            query.tenantIdIn(route.tenantId());
        }
        if (mapped != null) {
            if (mapped.businessKey() != null) {
                query.processInstanceBusinessKey(mapped.businessKey());
            }
            mapped.correlationKeys().forEach(query::processVariableValueEquals);
        }
        return query.count();
    }

    /** The active process definitions with a message start event for the route's message. */
    private long startingDefinitions(CloudEventRoute route) {
        ProcessDefinitionQuery query = repositoryService
                .createProcessDefinitionQuery()
                .messageEventSubscriptionName(route.messageName())
                .active();
        if (route.tenantId() != null) {
            query.tenantIdIn(route.tenantId());
        }
        return query.count();
    }

    private RequestRejectedException unavailable(CloudEventRoute route, IdempotencyStoreException failure) {
        String errorId = UUID.randomUUID().toString();
        LOG.error(
                "CloudEvents route '{}': the idempotency store failed, the event is not processed (errorId {})",
                route == null ? "?" : route.id(),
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

    /** Values come from the sender: keep log lines and responses on one line and bounded. */
    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        String clean = value.replaceAll("[\\p{Cntrl}]", "?");
        return clean.length() > 120 ? clean.substring(0, 120) + "..." : clean;
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final RuntimeService runtimeService;
        private final RepositoryService repositoryService;
        private final List<CloudEventRoute> routes = new ArrayList<>();
        private IdempotencyStore store;
        private TokenVerifier verifier;
        private boolean allowUnauthenticated;
        private long maxBodySize = DEFAULT_MAX_BODY_SIZE;
        private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;
        private ProcessEngineConfigurationImpl engineConfiguration;
        private Duration processingTimeout = DEFAULT_PROCESSING_TIMEOUT;
        private Duration idempotencyTtl = DEFAULT_IDEMPOTENCY_TTL;
        private DuplicateResponse onDuplicate = DuplicateResponse.OK;
        private final Set<String> allowedOrigins = new java.util.LinkedHashSet<>();

        private Builder(RuntimeService runtimeService, RepositoryService repositoryService) {
            this.runtimeService = runtimeService;
            this.repositoryService = repositoryService;
        }

        /** Adds a route; routes are tried in the order they are added. */
        public Builder route(CloudEventRoute route) {
            routes.add(Objects.requireNonNull(route, "route"));
            return this;
        }

        /** Adds routes. */
        public Builder routes(Collection<CloudEventRoute> routes) {
            routes.forEach(this::route);
            return this;
        }

        /** Where event ids are remembered; required. */
        public Builder idempotencyStore(IdempotencyStore store) {
            this.store = store;
            return this;
        }

        /** The token check; required unless {@link #allowUnauthenticated(boolean)}. */
        public Builder verifier(TokenVerifier verifier) {
            this.verifier = verifier;
            return this;
        }

        /** Declares that anyone who knows the URL may post. Without this, an endpoint without a token is invalid. */
        public Builder allowUnauthenticated(boolean allow) {
            this.allowUnauthenticated = allow;
            return this;
        }

        /** The largest accepted body in bytes; default 1 MiB. */
        public Builder maxBodySize(long bytes) {
            this.maxBodySize = bytes;
            return this;
        }

        /**
         * The longest mapped text stored as a string variable, 1 to 4000; default 2000, the text column on Oracle (4000
         * fits the other databases). A longer text becomes a JSON object value, which needs Spin JSON in the engine
         * ({@link #engineConfiguration}); without it the event is a 500 {@code internal_error}. A value outside 1 to 4000 is refused when the
         * handler is built.
         */
        public Builder stringVariableLimit(int characters) {
            this.stringVariableLimit = characters;
            return this;
        }

        /**
         * The configuration of the engine, which says whether it can store a JSON object value. Without it a text over
         * the limit is a 500 {@code internal_error}.
         */
        public Builder engineConfiguration(ProcessEngineConfigurationImpl engineConfiguration) {
            this.engineConfiguration = engineConfiguration;
            return this;
        }

        /** How long a claimed, unfinished delivery blocks its duplicates; default five minutes. */
        public Builder processingTimeout(Duration processingTimeout) {
            this.processingTimeout = processingTimeout;
            return this;
        }

        /** How long an event id is remembered after a successful delivery; default 24 hours. */
        public Builder idempotencyTtl(Duration idempotencyTtl) {
            this.idempotencyTtl = idempotencyTtl;
            return this;
        }

        /** The answer to a duplicate event; default {@link DuplicateResponse#OK}. */
        public Builder onDuplicate(DuplicateResponse onDuplicate) {
            this.onDuplicate = onDuplicate;
            return this;
        }

        /**
         * The origins that may pass the webhook validation handshake ({@code WebHook-Request-Origin}); without any,
         * every origin may.
         */
        public Builder allowedOrigins(Collection<String> origins) {
            this.allowedOrigins.addAll(origins);
            return this;
        }

        /**
         * @throws IllegalArgumentException when the configuration is invalid
         */
        public CloudEventsHandler build() {
            return new CloudEventsHandler(this);
        }
    }
}
