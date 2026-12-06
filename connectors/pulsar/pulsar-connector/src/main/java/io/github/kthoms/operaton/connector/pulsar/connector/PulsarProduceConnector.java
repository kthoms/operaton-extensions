/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.connector;

import io.github.kthoms.operaton.connector.pulsar.internal.Values;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code pulsar-produce} connector. Registered through {@code META-INF/services} (see
 * {@link PulsarProduceConnectorProvider}); the engine's connect plugin creates one shared instance, so this class is
 * thread-safe.
 *
 * <p>The sender is the one set with {@link #setSender(PulsarMessageSender)}, which the
 * {@code PulsarConnectorPlugin} and the Spring Boot starter do. A request must not name a broker of its own then:
 * {@code serviceUrl} and {@code clientProperties} are refused while a sender is configured, because the operator's
 * choice of broker (and credentials) must not be overridable from process data. Only without a configured sender do
 * they select a client that is created on first use and cached (at most {@value #MAX_AD_HOC_CLIENTS} distinct ones),
 * for which the client properties are limited to {@link #AD_HOC_CLIENT_PROPERTIES}: no authentication, no TLS
 * settings. Without a sender and without {@code serviceUrl} the request fails.
 */
public class PulsarProduceConnector extends AbstractConnector<PulsarProduceRequest, PulsarProduceResponse>
        implements AutoCloseable {

    /** The connector id used in BPMN: {@code <operaton:connectorId>pulsar-produce</operaton:connectorId>}. */
    public static final String ID = "pulsar-produce";

    public static final String SERVICE_URL = "serviceUrl";
    public static final String CLIENT_PROPERTIES = "clientProperties";

    /** The most distinct clients requests with their own {@code serviceUrl} may create. */
    public static final int MAX_AD_HOC_CLIENTS = 8;

    /** The client properties a request may set for its own client. */
    public static final Set<String> AD_HOC_CLIENT_PROPERTIES =
            Set.of("operationTimeoutMs", "connectionTimeoutMs", "requestTimeoutMs");

    private static final Set<String> KNOWN_PARAMETERS = knownParameters();

    private volatile PulsarMessageSender sender;
    /** Latch: once an engine plugin wired a sender, per-request clients stay refused for good. */
    private volatile boolean engineManaged;

    private final Object lock = new Object();
    private final Map<String, CompletableFuture<PulsarMessageSender>> adHocSenders = new HashMap<>();
    private boolean closed;

    public PulsarProduceConnector() {
        super(ID);
    }

    private static Set<String> knownParameters() {
        Set<String> names = new HashSet<>(ProduceAction.PARAMETERS);
        names.add(SERVICE_URL);
        names.add(CLIENT_PROPERTIES);
        return Set.copyOf(names);
    }

    /** Sets the sender used when a request does not select its own. The connector does not close it. */
    public void setSender(PulsarMessageSender sender) {
        if (sender != null) {
            engineManaged = true;
        }
        this.sender = sender;
    }

    /** Detaches {@code expected} if it is the current sender; a later request then fails with "no client configured". */
    public synchronized void clearSender(PulsarMessageSender expected) {
        if (sender == expected) {
            sender = null;
        }
    }

    @Override
    public PulsarProduceRequest createRequest() {
        return new PulsarProduceRequest(this);
    }

    @Override
    public PulsarProduceResponse execute(PulsarProduceRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        for (String name : parameters.keySet()) {
            if (!KNOWN_PARAMETERS.contains(name)) {
                throw new ConnectorRequestException(
                        "Unknown parameter '%s' for connector '%s'; known: %s".formatted(name, ID, KNOWN_PARAMETERS));
            }
        }
        PulsarMessageSender producer = resolveSender(parameters);
        Invocation invocation = new Invocation(producer, parameters, request, requestInterceptors);
        try {
            return new PulsarProduceResponse((ProduceAction.Outcome) invocation.proceed());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(ID, e.getMessage()), e);
        }
    }

    private PulsarMessageSender resolveSender(Map<String, Object> parameters) {
        PulsarMessageSender configured = sender;
        Object serviceUrl = parameters.get(SERVICE_URL);
        if (configured != null) {
            if (serviceUrl != null || parameters.get(CLIENT_PROPERTIES) != null) {
                throw new ConnectorRequestException(
                        "Connector '%s': the parameters '%s' and '%s' are refused because the engine has a configured Pulsar client"
                                .formatted(ID, SERVICE_URL, CLIENT_PROPERTIES));
            }
            return configured;
        }
        if (serviceUrl != null) {
            Map<String, Object> properties = new TreeMap<>();
            Object extra = parameters.get(CLIENT_PROPERTIES);
            if (extra != null) {
                if (!(extra instanceof Map<?, ?> map)) {
                    throw new ConnectorRequestException(
                            "Parameter '%s' of connector '%s' must be a map".formatted(CLIENT_PROPERTIES, ID));
                }
                map.forEach((k, v) -> properties.put(String.valueOf(k), v));
                Set<String> refused = new java.util.TreeSet<>(properties.keySet());
                refused.removeAll(AD_HOC_CLIENT_PROPERTIES);
                if (!refused.isEmpty()) {
                    throw new ConnectorRequestException(
                            "Connector '%s': client properties %s are not allowed per request; allowed: %s"
                                    .formatted(ID, refused, new java.util.TreeSet<>(AD_HOC_CLIENT_PROPERTIES)));
                }
            }
            if (engineManaged) {
                throw closedException();
            }
            return adHocSender(Values.toText(serviceUrl), properties);
        }
        if (engineManaged) {
            throw closedException();
        }
        if (configured == null) {
            throw new ConnectorRequestException(
                    "No Pulsar client configured for connector '%s': register the PulsarConnectorPlugin (or the Spring"
                                    .formatted(ID)
                            + " Boot starter with operaton.extensions.connector.pulsar.service-url) or pass the '"
                            + SERVICE_URL
                            + "' parameter");
        }
        return configured;
    }

    private ConnectorRequestException closedException() {
        return new ConnectorRequestException(
                "Connector '%s' is closed: the engine's Pulsar plugin was closed, per-request clients are not available"
                        .formatted(ID));
    }

    /** The cached client for the URL; a free slot is reserved under the lock and the client is built outside it. */
    private PulsarMessageSender adHocSender(String url, Map<String, Object> properties) {
        String cacheKey = url + properties;
        CompletableFuture<PulsarMessageSender> mine = null;
        CompletableFuture<PulsarMessageSender> future;
        synchronized (lock) {
            if (closed) {
                throw closedException();
            }
            future = adHocSenders.get(cacheKey);
            if (future == null) {
                if (adHocSenders.size() >= MAX_AD_HOC_CLIENTS) {
                    throw new ConnectorRequestException(
                            "Connector '%s': more than %d distinct per-request clients; configure the Pulsar client on the engine instead"
                                    .formatted(ID, MAX_AD_HOC_CLIENTS));
                }
                mine = new CompletableFuture<>();
                future = mine;
                adHocSenders.put(cacheKey, mine);
            }
        }
        if (mine != null) {
            PulsarMessageSender created = null;
            try {
                created = PulsarMessageSender.create(
                        url,
                        null,
                        properties,
                        Map.of(),
                        PulsarMessageSender.DEFAULT_TIMEOUT,
                        DeliveryFailureHandler.logging());
                synchronized (lock) {
                    if (closed) {
                        throw closedException();
                    }
                    mine.complete(created);
                }
            } catch (RuntimeException e) {
                if (created != null) {
                    created.close();
                }
                synchronized (lock) {
                    adHocSenders.remove(cacheKey, mine);
                }
                mine.completeExceptionally(e);
                throw e;
            }
        }
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConnectorRequestException("Interrupted while waiting for the per-request client", e);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new ConnectorRequestException("Cannot create the per-request client", e.getCause());
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    /** Closes the clients created for requests that carried their own {@code serviceUrl}. */
    @Override
    public void close() {
        List<CompletableFuture<PulsarMessageSender>> pending;
        synchronized (lock) {
            closed = true;
            pending = List.copyOf(adHocSenders.values());
            adHocSenders.clear();
        }
        // a client still being built closes itself when it finishes and finds the connector closed
        pending.forEach(future -> {
            if (future.isDone() && !future.isCompletedExceptionally()) {
                future.join().close();
            }
        });
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final PulsarMessageSender producer;

        Invocation(
                PulsarMessageSender producer,
                Map<String, Object> parameters,
                ConnectorRequest<?> request,
                List<ConnectorRequestInterceptor> interceptors) {
            super(parameters, request, interceptors);
            this.producer = producer;
        }

        @Override
        public Object invokeTarget() {
            return ProduceAction.execute(producer, target, currentExecution());
        }
    }
}
