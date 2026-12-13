/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.spring;

import io.github.kthoms.operaton.connector.webhook.BodyFormat;
import io.github.kthoms.operaton.connector.webhook.DuplicateResponse;
import io.github.kthoms.operaton.connector.webhook.WebhookHandler;
import io.github.kthoms.operaton.connector.webhook.WebhookPreset;
import io.github.kthoms.operaton.connector.webhook.WebhookRoute;
import io.github.kthoms.operaton.connector.webhook.auth.HmacAlgorithm;
import io.github.kthoms.operaton.connector.webhook.auth.HmacVerifier;
import io.github.kthoms.operaton.connector.webhook.auth.SignatureEncoding;
import io.github.kthoms.operaton.connector.webhook.auth.SignatureScheme;
import io.github.kthoms.operaton.connector.webhook.auth.TokenVerifier;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties {@code operaton.extensions.connector.webhook.*}; mapped onto the core, no logic beyond that. */
@ConfigurationProperties(prefix = "operaton.extensions.connector.webhook")
public class WebhookConnectorProperties {

    /** Whether the webhook endpoints are exposed; off by default because they are public endpoints. */
    private boolean enabled;

    /** URL prefix of the endpoints: starts with '/', no trailing '/'. */
    private String basePath = "/operaton-webhooks";

    /**
     * The longest text stored as a string variable, 1 to 4000; a longer value becomes a JSON object value (needs Spin
     * JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = WebhookHandler.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Idempotency idempotency = new Idempotency();

    /** The routes by id; the id is the last URL segment. */
    private Map<String, Route> routes = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public String getBasePath() {
        return basePath;
    }

    public void setBasePath(String basePath) {
        this.basePath = basePath;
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

    /** Where idempotency keys are kept. */
    public static class Idempotency {
        /** {@code memory} or {@code jdbc} (the engine's data source). */
        private String store = "memory";
        /** How long a claimed, unfinished delivery blocks its duplicates. */
        private Duration processingTimeout = Duration.ofMinutes(5);
        /** JDBC store: the table. */
        private String tableName = "OPERATON_WEBHOOK_IDEMPOTENCY";
        /** JDBC store: create the table when missing. */
        private boolean initializeSchema;

        public String getStore() {
            return store;
        }

        public void setStore(String store) {
            this.store = store;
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

    /** One route. */
    public static class Route {
        private String processDefinitionKey;
        private String messageName;
        private String tenantId;
        private String businessKey;
        private Map<String, String> correlationKeys = new LinkedHashMap<>();
        private Map<String, String> variables = new LinkedHashMap<>();
        private BodyFormat bodyFormat = BodyFormat.AUTO;
        private DataSize maxBodySize = DataSize.ofBytes(WebhookRoute.DEFAULT_MAX_BODY_SIZE);
        /** {@code github} or {@code stripe}: signature layout and idempotency defaults of that sender. */
        private String preset;
        /** Explicitly allows deliveries without authentication. */
        private boolean allowUnauthenticated;

        private final Token token = new Token();
        private final Signature signature = new Signature();
        private final RouteIdempotency idempotency = new RouteIdempotency();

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

        public BodyFormat getBodyFormat() {
            return bodyFormat;
        }

        public void setBodyFormat(BodyFormat bodyFormat) {
            this.bodyFormat = bodyFormat;
        }

        public DataSize getMaxBodySize() {
            return maxBodySize;
        }

        public void setMaxBodySize(DataSize maxBodySize) {
            this.maxBodySize = maxBodySize;
        }

        public String getPreset() {
            return preset;
        }

        public void setPreset(String preset) {
            this.preset = preset;
        }

        public boolean isAllowUnauthenticated() {
            return allowUnauthenticated;
        }

        public void setAllowUnauthenticated(boolean allowUnauthenticated) {
            this.allowUnauthenticated = allowUnauthenticated;
        }

        public Token getToken() {
            return token;
        }

        public Signature getSignature() {
            return signature;
        }

        public RouteIdempotency getIdempotency() {
            return idempotency;
        }
    }

    /** Shared-secret token check. */
    public static class Token {
        /** The expected token; setting it enables the check. Never logged. */
        private String value;
        /** Previous token, still accepted (rotation). */
        private String previousValue;

        private String header = "Authorization";
        private String prefix = "Bearer ";

        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }

        public String getPreviousValue() {
            return previousValue;
        }

        public void setPreviousValue(String previousValue) {
            this.previousValue = previousValue;
        }

        public String getHeader() {
            return header;
        }

        public void setHeader(String header) {
            this.header = header;
        }

        public String getPrefix() {
            return prefix;
        }

        public void setPrefix(String prefix) {
            this.prefix = prefix;
        }
    }

    /** HMAC signature check. */
    public static class Signature {
        /** The signing secret; setting it enables the check. Never logged. */
        private String secret;
        /** Previous secret, still accepted (rotation). */
        private String previousSecret;

        private String header;
        private HmacAlgorithm algorithm;
        private String prefix;
        private SignatureEncoding encoding;
        private SignatureScheme scheme;
        private String timestampHeader;
        private String signedPayload;
        private Duration tolerance;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public String getPreviousSecret() {
            return previousSecret;
        }

        public void setPreviousSecret(String previousSecret) {
            this.previousSecret = previousSecret;
        }

        public String getHeader() {
            return header;
        }

        public void setHeader(String header) {
            this.header = header;
        }

        public HmacAlgorithm getAlgorithm() {
            return algorithm;
        }

        public void setAlgorithm(HmacAlgorithm algorithm) {
            this.algorithm = algorithm;
        }

        public String getPrefix() {
            return prefix;
        }

        public void setPrefix(String prefix) {
            this.prefix = prefix;
        }

        public SignatureEncoding getEncoding() {
            return encoding;
        }

        public void setEncoding(SignatureEncoding encoding) {
            this.encoding = encoding;
        }

        public SignatureScheme getScheme() {
            return scheme;
        }

        public void setScheme(SignatureScheme scheme) {
            this.scheme = scheme;
        }

        public String getTimestampHeader() {
            return timestampHeader;
        }

        public void setTimestampHeader(String timestampHeader) {
            this.timestampHeader = timestampHeader;
        }

        public String getSignedPayload() {
            return signedPayload;
        }

        public void setSignedPayload(String signedPayload) {
            this.signedPayload = signedPayload;
        }

        public Duration getTolerance() {
            return tolerance;
        }

        public void setTolerance(Duration tolerance) {
            this.tolerance = tolerance;
        }
    }

    /** Deduplication of deliveries of one route. */
    public static class RouteIdempotency {
        /** Source expression of the delivery id, for example {@code header:X-GitHub-Delivery}. */
        private String key;

        private Duration ttl = WebhookRoute.DEFAULT_IDEMPOTENCY_TTL;
        private DuplicateResponse onDuplicate;
        /** Also set the key as this process variable. */
        private String variable;

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public DuplicateResponse getOnDuplicate() {
            return onDuplicate;
        }

        public void setOnDuplicate(DuplicateResponse onDuplicate) {
            this.onDuplicate = onDuplicate;
        }

        public String getVariable() {
            return variable;
        }

        public void setVariable(String variable) {
            this.variable = variable;
        }
    }

    /**
     * Builds the core route.
     *
     * @throws IllegalArgumentException when the route is invalid
     */
    static WebhookRoute toRoute(String id, Route p) {
        WebhookRoute.Builder b = WebhookRoute.builder(id)
                .processDefinitionKey(p.processDefinitionKey)
                .messageName(p.messageName)
                .tenantId(p.tenantId)
                .businessKey(p.businessKey)
                .correlationKeys(p.correlationKeys)
                .variables(p.variables)
                .bodyFormat(p.bodyFormat)
                .maxBodySize(p.maxBodySize.toBytes())
                .allowUnauthenticated(p.allowUnauthenticated)
                .idempotencyTtl(p.idempotency.ttl)
                .idempotencyVariable(p.idempotency.variable);
        WebhookPreset preset = p.preset == null || p.preset.isBlank() ? null : WebhookPreset.parse(p.preset);
        String key = p.idempotency.key;
        DuplicateResponse onDuplicate = p.idempotency.onDuplicate;
        if (preset != null) {
            key = key == null ? preset.idempotencyKey() : key;
            onDuplicate = onDuplicate == null ? preset.onDuplicate() : onDuplicate;
        }
        b.idempotencyKey(key);
        if (onDuplicate != null) {
            b.onDuplicate(onDuplicate);
        }
        Token t = p.token;
        if (t.value != null && !t.value.isEmpty()) {
            TokenVerifier.Builder tb =
                    TokenVerifier.builder().header(t.header).prefix(t.prefix).token(t.value);
            if (t.previousValue != null && !t.previousValue.isEmpty()) {
                tb.token(t.previousValue);
            }
            b.verifier(tb.build());
        }
        Signature s = p.signature;
        if (s.secret != null && !s.secret.isEmpty()) {
            HmacVerifier.Builder hb = HmacVerifier.builder();
            if (preset != null) {
                hb.preset(preset);
            }
            hb.secret(s.secret);
            if (s.previousSecret != null && !s.previousSecret.isEmpty()) {
                hb.secret(s.previousSecret);
            }
            if (s.scheme != null) {
                hb.scheme(s.scheme);
            }
            if (s.header != null) {
                hb.header(s.header);
            }
            if (s.algorithm != null) {
                hb.algorithm(s.algorithm);
            }
            if (s.prefix != null) {
                hb.prefix(s.prefix);
            }
            if (s.encoding != null) {
                hb.encoding(s.encoding);
            }
            if (s.timestampHeader != null) {
                hb.timestampHeader(s.timestampHeader);
            }
            if (s.signedPayload != null) {
                hb.signedPayload(s.signedPayload);
            }
            if (s.tolerance != null) {
                hb.tolerance(s.tolerance);
            }
            b.verifier(hb.build());
        } else if (preset != null) {
            throw new IllegalArgumentException(
                    "Webhook route '%s': preset '%s' needs signature.secret".formatted(id, p.preset));
        }
        return b.build();
    }
}
