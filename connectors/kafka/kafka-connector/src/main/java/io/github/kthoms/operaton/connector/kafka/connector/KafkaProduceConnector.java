/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.connector;

import io.github.kthoms.operaton.connector.kafka.internal.Values;
import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.kafka.producer.KafkaRecordSender;
import io.github.kthoms.operaton.connector.kafka.producer.ProduceAction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.connect.ConnectorRequestException;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/**
 * The {@code kafka-produce} connector. Registered through {@code META-INF/services} (see
 * {@link KafkaProduceConnectorProvider}); the engine's connect plugin creates one shared instance, so this class is
 * thread-safe.
 *
 * <p>The producer is the sender set with {@link #setSender(KafkaRecordSender)}, which the
 * {@code KafkaConnectorPlugin} and the Spring Boot starter do. While one is set, a request carrying
 * {@code bootstrapServers} or {@code producerProperties} fails. Only when none is set, those parameters select a
 * producer that is created on first use and cached, at most {@value #MAX_AD_HOC_PRODUCERS} distinct property combinations (a
 * further one fails), and {@code producerProperties} may only set {@link #ALLOWED_PRODUCER_PROPERTIES}. Once an engine
 * producer was registered, the parameters stay refused even after it is released; after {@link #close()} every
 * request fails. {@link #close()} closes the ad-hoc producers. Without either the request fails.
 */
public class KafkaProduceConnector extends AbstractConnector<KafkaProduceRequest, KafkaProduceResponse>
        implements AutoCloseable {

    /** The connector id used in BPMN: {@code <operaton:connectorId>kafka-produce</operaton:connectorId>}. */
    public static final String ID = "kafka-produce";

    public static final String BOOTSTRAP_SERVERS = "bootstrapServers";
    public static final String PRODUCER_PROPERTIES = "producerProperties";

    private static final Set<String> KNOWN_PARAMETERS = knownParameters();

    private volatile KafkaRecordSender sender;
    /** The most producers created from request parameters that are kept at once; a further distinct one fails. */
    public static final int MAX_AD_HOC_PRODUCERS = 8;

    /**
     * The producer properties a request may set; everything else (security, SASL, SSL, class-loading keys, ...) is
     * refused by key name.
     */
    public static final Set<String> ALLOWED_PRODUCER_PROPERTIES = Set.of(
            "acks",
            "linger.ms",
            "batch.size",
            "compression.type",
            "client.id",
            "request.timeout.ms",
            "delivery.timeout.ms",
            "max.block.ms",
            "retries",
            "enable.idempotence",
            "max.in.flight.requests.per.connection");

    private final Map<String, KafkaRecordSender> adHocSenders = new HashMap<>();
    /** Slots reserved by producers being built outside the lock; guarded by {@code adHocSenders}. */
    private int pendingAdHoc;
    /** Set once an engine producer was registered; ad-hoc mode stays refused afterwards. */
    private volatile boolean engineManaged;
    /** Set by {@link #close()}; cleared when an engine producer is registered again. */
    private volatile boolean closed;

    public KafkaProduceConnector() {
        super(ID);
    }

    private static Set<String> knownParameters() {
        Set<String> names = new HashSet<>(ProduceAction.PARAMETERS);
        names.add(BOOTSTRAP_SERVERS);
        names.add(PRODUCER_PROPERTIES);
        return Set.copyOf(names);
    }

    /**
     * Sets the producer of the engine; {@code null} removes it. While one is set, requests must not carry their own
     * connection parameters, and once one was set they stay refused for good (also while none is set). The connector
     * does not close it.
     */
    public void setSender(KafkaRecordSender sender) {
        if (sender != null) {
            engineManaged = true;
            closed = false;
        }
        this.sender = sender;
    }

    @Override
    public KafkaProduceRequest createRequest() {
        return new KafkaProduceRequest(this);
    }

    @Override
    public KafkaProduceResponse execute(KafkaProduceRequest request) {
        Map<String, Object> parameters = new HashMap<>(request.getRequestParameters());
        for (String name : parameters.keySet()) {
            if (!KNOWN_PARAMETERS.contains(name)) {
                throw new ConnectorRequestException(
                        "Unknown parameter '%s' for connector '%s'; known: %s".formatted(name, ID, KNOWN_PARAMETERS));
            }
        }
        KafkaRecordSender producer = resolveSender(parameters);
        Invocation invocation = new Invocation(producer, parameters, request, requestInterceptors);
        try {
            return new KafkaProduceResponse((ProduceAction.Outcome) invocation.proceed());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ConnectorRequestException("Connector '%s' failed: %s".formatted(ID, e.getMessage()), e);
        }
    }

    KafkaRecordSender resolveSender(Map<String, Object> parameters) {
        Object bootstrap = parameters.get(BOOTSTRAP_SERVERS);
        Object extra = parameters.get(PRODUCER_PROPERTIES);
        if (closed) {
            throw new ConnectorRequestException("Connector '%s' is closed".formatted(ID));
        }
        KafkaRecordSender configured = sender;
        if (configured != null) {
            if (bootstrap != null || extra != null) {
                throw new ConnectorRequestException(
                        ("The request sets %s, but a Kafka producer is configured on the engine: connection parameters"
                                        + " are accepted only when none is configured (connector '%s')")
                                .formatted(presentNames(bootstrap, extra), ID));
            }
            return configured;
        }
        if (engineManaged && (bootstrap != null || extra != null)) {
            throw new ConnectorRequestException(
                    ("The request sets %s, but the engine's Kafka producer is not available: connection parameters"
                                    + " are accepted only when none was ever configured (connector '%s')")
                            .formatted(presentNames(bootstrap, extra), ID));
        }
        if (bootstrap == null) {
            if (extra != null) {
                throw new ConnectorRequestException("Parameter '%s' of connector '%s' needs the '%s' parameter"
                        .formatted(PRODUCER_PROPERTIES, ID, BOOTSTRAP_SERVERS));
            }
            throw new ConnectorRequestException(
                    "No Kafka producer configured for connector '%s': register the KafkaConnectorPlugin (or the Spring"
                                    .formatted(ID)
                            + " Boot starter with operaton.extensions.connector.kafka.bootstrap-servers) or pass the '"
                            + BOOTSTRAP_SERVERS
                            + "' parameter");
        }
        Map<String, Object> properties = new TreeMap<>();
        if (extra != null) {
            if (!(extra instanceof Map<?, ?> map)) {
                throw new ConnectorRequestException(
                        "Parameter '%s' of connector '%s' must be a map".formatted(PRODUCER_PROPERTIES, ID));
            }
            map.forEach((k, v) -> {
                String name = String.valueOf(k);
                if (!ALLOWED_PRODUCER_PROPERTIES.contains(name)) {
                    throw new ConnectorRequestException(
                            "Producer property '%s' is not allowed in parameter '%s' of connector '%s'; allowed: %s"
                                    .formatted(
                                            name, PRODUCER_PROPERTIES, ID, new TreeSet<>(ALLOWED_PRODUCER_PROPERTIES)));
                }
                properties.put(name, v);
            });
        }
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, Values.toText(bootstrap));
        String key = properties.toString();
        synchronized (adHocSenders) {
            KafkaRecordSender existing = adHocSenders.get(key);
            if (existing != null) {
                return existing;
            }
            if (adHocSenders.size() + pendingAdHoc >= MAX_AD_HOC_PRODUCERS) {
                throw new ConnectorRequestException(
                        ("Connector '%s' already holds %d producers created from request parameters (the maximum);"
                                        + " configure a producer on the engine instead of passing '%s'")
                                .formatted(ID, MAX_AD_HOC_PRODUCERS, BOOTSTRAP_SERVERS));
            }
            pendingAdHoc++;
        }
        KafkaRecordSender created;
        try {
            // outside the lock: building a producer resolves the bootstrap host and can stall
            created = new KafkaRecordSender(
                    properties, KafkaRecordSender.DEFAULT_TIMEOUT, DeliveryFailureHandler.logging());
        } catch (RuntimeException e) {
            synchronized (adHocSenders) {
                pendingAdHoc--;
            }
            throw e;
        }
        synchronized (adHocSenders) {
            pendingAdHoc--;
            if (closed) {
                created.close();
                throw new ConnectorRequestException("Connector '%s' is closed".formatted(ID));
            }
            KafkaRecordSender existing = adHocSenders.putIfAbsent(key, created);
            if (existing != null) {
                created.close();
                return existing;
            }
            return created;
        }
    }

    private static String presentNames(Object bootstrap, Object extra) {
        if (bootstrap != null && extra != null) {
            return "'%s' and '%s'".formatted(BOOTSTRAP_SERVERS, PRODUCER_PROPERTIES);
        }
        return "'%s'".formatted(bootstrap != null ? BOOTSTRAP_SERVERS : PRODUCER_PROPERTIES);
    }

    /** When {@code expected} is the engine's producer: removes it and closes the connector (see {@link #close()}). */
    public void release(KafkaRecordSender expected) {
        if (sender == expected) {
            sender = null;
            close();
        }
    }

    private static DelegateExecution currentExecution() {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        return context == null ? null : context.getExecution();
    }

    /** Closes the producers created for requests that carried their own {@code bootstrapServers}. */
    @Override
    public void close() {
        closed = true;
        synchronized (adHocSenders) {
            List.copyOf(adHocSenders.values()).forEach(KafkaRecordSender::close);
            adHocSenders.clear();
        }
    }

    private static final class Invocation extends AbstractRequestInvocation<Map<String, Object>> {
        private final KafkaRecordSender producer;

        Invocation(
                KafkaRecordSender producer,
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
