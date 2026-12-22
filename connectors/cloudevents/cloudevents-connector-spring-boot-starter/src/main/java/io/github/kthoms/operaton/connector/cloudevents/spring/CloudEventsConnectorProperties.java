/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.spring;

import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventRoute;
import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventsHandler;
import io.github.kthoms.operaton.connector.cloudevents.inbound.DuplicateResponse;
import io.github.kthoms.operaton.connector.cloudevents.internal.LongText;
import io.github.kthoms.operaton.connector.cloudevents.outbound.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTarget;
import io.github.kthoms.operaton.connector.cloudevents.outbound.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.cloudevents.outbound.EncodingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties {@code operaton.extensions.connector.cloudevents.*}; mapped onto the core, no logic beyond that. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.cloudevents")
public class CloudEventsConnectorProperties {

    /** The endpoints events are sent to, by name (the {@code target} parameter in BPMN). */
    private Map<String, Target> targets = new LinkedHashMap<>();

    /** The target used when a task names none; optional when there is exactly one target. */
    private String defaultTarget;

    /**
     * The longest text stored as a string variable, 1 to 4000 (default 2000, the text column on Oracle; 4000 fits the
     * other databases). A longer text (a mapped inbound value, the id, type or source the delegate writes) is stored as
     * a JSON object value, which needs Spin JSON.
     */
    private int stringVariableLimit = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Delivery delivery = new Delivery();
    private final Inbound inbound = new Inbound();

    public Map<String, Target> getTargets() {
        return targets;
    }

    public void setTargets(Map<String, Target> targets) {
        this.targets = targets;
    }

    public String getDefaultTarget() {
        return defaultTarget;
    }

    public void setDefaultTarget(String defaultTarget) {
        this.defaultTarget = defaultTarget;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Delivery getDelivery() {
        return delivery;
    }

    public Inbound getInbound() {
        return inbound;
    }

    /** Failure handling of after-commit deliveries. */
    public static class Delivery {
        /** {@code LOG} or {@code THROW} for an event that cannot be delivered after the commit. */
        private DeliveryFailureMode failureMode = DeliveryFailureMode.LOG;
        /** Threads that send {@code AFTER_COMMIT} events (1-256); the committing engine thread only hands over. */
        private int threads = AfterCommitDispatcher.DEFAULT_THREADS;
        /** Events that may wait for a free sender thread (1-1,000,000); a full queue goes to the failure handler. */
        private int queueCapacity = AfterCommitDispatcher.DEFAULT_QUEUE_CAPACITY;
        /** How long shutdown waits for queued and running sends (at most 5 minutes); the rest is logged and dropped. */
        private Duration shutdownTimeout = AfterCommitDispatcher.DEFAULT_SHUTDOWN_TIMEOUT;

        public DeliveryFailureMode getFailureMode() {
            return failureMode;
        }

        public void setFailureMode(DeliveryFailureMode failureMode) {
            this.failureMode = failureMode;
        }

        public int getThreads() {
            return threads;
        }

        public void setThreads(int threads) {
            this.threads = threads;
        }

        public int getQueueCapacity() {
            return queueCapacity;
        }

        public void setQueueCapacity(int queueCapacity) {
            this.queueCapacity = queueCapacity;
        }

        public Duration getShutdownTimeout() {
            return shutdownTimeout;
        }

        public void setShutdownTimeout(Duration shutdownTimeout) {
            this.shutdownTimeout = shutdownTimeout;
        }
    }

    /** One endpoint that receives CloudEvents. */
    public static class Target {
        /** The URL events are POSTed to (absolute, http or https). */
        private String url;
        /** Sends {@code Authorization: Bearer <token>}. A secret, never logged. */
        private String bearerToken;
        /** Extra request headers (secrets possible). */
        private Map<String, String> headers = new LinkedHashMap<>();

        private Duration connectTimeout = CloudEventTarget.DEFAULT_CONNECT_TIMEOUT;
        private Duration requestTimeout = CloudEventTarget.DEFAULT_REQUEST_TIMEOUT;
        /** {@code source} (URI reference) of events that name none. */
        private String defaultSource;
        /** {@code BINARY} or {@code STRUCTURED}: the mode of events that name none. */
        private EncodingMode mode = EncodingMode.BINARY;

        private int maxAttempts = CloudEventTarget.DEFAULT_MAX_ATTEMPTS;
        private Duration initialBackoff = Duration.ofMillis(500);
        private double backoffMultiplier = 2.0;
        private Duration maxBackoff = Duration.ofSeconds(10);
        /** Allow credentials over plain http to a host that is not a loopback address. */
        private boolean allowInsecureHttp;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getBearerToken() {
            return bearerToken;
        }

        public void setBearerToken(String bearerToken) {
            this.bearerToken = bearerToken;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }

        public String getDefaultSource() {
            return defaultSource;
        }

        public void setDefaultSource(String defaultSource) {
            this.defaultSource = defaultSource;
        }

        public EncodingMode getMode() {
            return mode;
        }

        public void setMode(EncodingMode mode) {
            this.mode = mode;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getInitialBackoff() {
            return initialBackoff;
        }

        public void setInitialBackoff(Duration initialBackoff) {
            this.initialBackoff = initialBackoff;
        }

        public double getBackoffMultiplier() {
            return backoffMultiplier;
        }

        public void setBackoffMultiplier(double backoffMultiplier) {
            this.backoffMultiplier = backoffMultiplier;
        }

        public Duration getMaxBackoff() {
            return maxBackoff;
        }

        public void setMaxBackoff(Duration maxBackoff) {
            this.maxBackoff = maxBackoff;
        }

        public boolean isAllowInsecureHttp() {
            return allowInsecureHttp;
        }

        public void setAllowInsecureHttp(boolean allowInsecureHttp) {
            this.allowInsecureHttp = allowInsecureHttp;
        }

        CloudEventTarget toTarget(String name) {
            return CloudEventTarget.builder(name)
                    .url(url)
                    .bearerToken(bearerToken)
                    .headers(headers)
                    .connectTimeout(connectTimeout)
                    .requestTimeout(requestTimeout)
                    .defaultSource(defaultSource)
                    .defaultMode(mode)
                    .maxAttempts(maxAttempts)
                    .initialBackoff(initialBackoff)
                    .backoffMultiplier(backoffMultiplier)
                    .maxBackoff(maxBackoff)
                    .allowInsecureHttp(allowInsecureHttp)
                    .build();
        }
    }

    /** The endpoint that receives CloudEvents. */
    public static class Inbound {
        /** Whether the endpoint is exposed; off by default because it is a public endpoint. */
        private boolean enabled;
        /** The path events are accepted at: starts with '/', no trailing '/'. */
        private String path = "/operaton-cloudevents";
        /** The bearer token senders must present; setting it enables the check. Never logged. */
        private String token;
        /** Previous token, still accepted (rotation). */
        private String previousToken;
        /** Explicitly allows deliveries without a token. */
        private boolean allowUnauthenticated;

        private DataSize maxBodySize = DataSize.ofBytes(CloudEventsHandler.DEFAULT_MAX_BODY_SIZE);
        /** The answer to a duplicate event: {@code OK} (200) or {@code CONFLICT} (409). */
        private DuplicateResponse onDuplicate = DuplicateResponse.OK;
        /** Origins that may pass the webhook validation handshake; empty: every origin. */
        private List<String> allowedOrigins = new ArrayList<>();

        private final Idempotency idempotency = new Idempotency();

        /** The routes by id, tried in the order of declaration. */
        private Map<String, Route> routes = new LinkedHashMap<>();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public String getPreviousToken() {
            return previousToken;
        }

        public void setPreviousToken(String previousToken) {
            this.previousToken = previousToken;
        }

        public boolean isAllowUnauthenticated() {
            return allowUnauthenticated;
        }

        public void setAllowUnauthenticated(boolean allowUnauthenticated) {
            this.allowUnauthenticated = allowUnauthenticated;
        }

        /**
         * Retired: a mapped text over the limit is no longer a 422 but stored as a JSON object value. Refuses the old
         * property so that it is not ignored silently.
         *
         * @throws IllegalArgumentException always
         */
        public void setMaxVariableLength(int maxVariableLength) {
            throw new IllegalArgumentException("inbound.max-variable-length was replaced by the setting"
                    + " operaton.extensions.connector.cloudevents.string-variable-limit (1 to 4000, default 2000): a"
                    + " longer text is no longer a 422 but stored as a JSON object value, which needs Spin JSON;"
                    + " remove inbound.max-variable-length");
        }

        public DataSize getMaxBodySize() {
            return maxBodySize;
        }

        public void setMaxBodySize(DataSize maxBodySize) {
            this.maxBodySize = maxBodySize;
        }

        public DuplicateResponse getOnDuplicate() {
            return onDuplicate;
        }

        public void setOnDuplicate(DuplicateResponse onDuplicate) {
            this.onDuplicate = onDuplicate;
        }

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }

        public Idempotency getIdempotency() {
            return idempotency;
        }

        public Map<String, Route> getRoutes() {
            return routes;
        }

        public void setRoutes(Map<String, Route> routes) {
            this.routes = routes;
        }
    }

    /** Where event ids are kept. */
    public static class Idempotency {
        /** {@code memory} or {@code jdbc} (the engine's data source). */
        private String store = "memory";
        /** How long an event id is remembered after a successful delivery. */
        private Duration ttl = CloudEventsHandler.DEFAULT_IDEMPOTENCY_TTL;
        /** How long a claimed, unfinished delivery blocks its duplicates. */
        private Duration processingTimeout = CloudEventsHandler.DEFAULT_PROCESSING_TIMEOUT;
        /** JDBC store: the table. */
        private String tableName = "OPERATON_CLOUDEVENTS_IDEMPOTENCY";
        /** JDBC store: create the table when missing. */
        private boolean initializeSchema;

        public String getStore() {
            return store;
        }

        public void setStore(String store) {
            this.store = store;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public Duration getProcessingTimeout() {
            return processingTimeout;
        }

        public void setProcessingTimeout(Duration processingTimeout) {
            this.processingTimeout = processingTimeout;
        }

        public String getTableName() {
            return tableName;
        }

        public void setTableName(String tableName) {
            this.tableName = tableName;
        }

        public boolean isInitializeSchema() {
            return initializeSchema;
        }

        public void setInitializeSchema(boolean initializeSchema) {
            this.initializeSchema = initializeSchema;
        }
    }

    /** One route: which events, and what they do. */
    public static class Route {
        /** The event type: exact, or a glob with {@code *}. */
        private String type;
        /** Optional subject pattern (exact or glob). */
        private String subject;

        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private Map<String, String> correlationKeys = new LinkedHashMap<>();
        private Map<String, String> variables = new LinkedHashMap<>();

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public String getSubject() {
            return subject;
        }

        public void setSubject(String subject) {
            this.subject = subject;
        }

        public String getProcessDefinitionKey() {
            return processDefinitionKey;
        }

        public void setProcessDefinitionKey(String processDefinitionKey) {
            this.processDefinitionKey = processDefinitionKey;
        }

        public String getMessageName() {
            return messageName;
        }

        public void setMessageName(String messageName) {
            this.messageName = messageName;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getBusinessKey() {
            return businessKey;
        }

        public void setBusinessKey(String businessKey) {
            this.businessKey = businessKey;
        }

        public Map<String, String> getCorrelationKeys() {
            return correlationKeys;
        }

        public void setCorrelationKeys(Map<String, String> correlationKeys) {
            this.correlationKeys = correlationKeys;
        }

        public Map<String, String> getVariables() {
            return variables;
        }

        public void setVariables(Map<String, String> variables) {
            this.variables = variables;
        }

        CloudEventRoute toRoute(String id) {
            return CloudEventRoute.builder(id)
                    .type(type)
                    .subject(subject)
                    .processDefinitionKey(processDefinitionKey)
                    .messageName(messageName)
                    .tenantId(tenantId)
                    .businessKey(businessKey)
                    .correlationKeys(correlationKeys)
                    .variables(variables)
                    .build();
        }
    }
}
