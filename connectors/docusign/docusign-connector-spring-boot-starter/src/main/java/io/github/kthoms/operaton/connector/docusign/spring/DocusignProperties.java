/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.spring;

import io.github.kthoms.operaton.connector.docusign.DocusignConfig;
import io.github.kthoms.operaton.connector.docusign.DocusignPlugin;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties {@code operaton.extensions.connector.docusign.*}; they only map onto the settings of {@link
 * DocusignConfig}, which validates them (CFG-2). Secrets ({@code private-key}, {@code connect.hmac-keys}) come from
 * the environment or a secret store, never from a process variable.
 */
@ConfigurationProperties(prefix = DocusignProperties.PREFIX)
public class DocusignProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.docusign";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    private String accountId;
    private String integrationKey;
    private String userId;
    private String privateKey;
    private DocusignConfig.Environment environment = DocusignConfig.Environment.DEMO;
    private String authHost;
    private String baseUri;
    private List<String> allowedHosts = new ArrayList<>(DocusignConfig.DEFAULT_ALLOWED_HOSTS);
    private boolean allowInsecureHttp;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration requestTimeout = Duration.ofSeconds(15);
    private Duration maxCallDuration = Duration.ofMinutes(2);
    private int maxRetries = 2;
    private Duration maxRetryWait = Duration.ofSeconds(10);
    private Duration retryDelay = Duration.ofMillis(500);
    private long maxDocumentBytes = DocusignConfig.DEFAULT_MAX_DOCUMENT_BYTES;
    private int stringVariableLimit = DocusignConfig.DEFAULT_STRING_VARIABLE_LIMIT;
    private final Connect connect = new Connect();

    /** The Connect webhook settings. */
    public static class Connect {
        /** Whether the Connect endpoint is registered; off by default. */
        private boolean enabled;
        /** The endpoint path. */
        private String path = "/operaton-docusign/connect";

        private List<String> hmacKeys = new ArrayList<>();
        private Duration tolerance = Duration.ofHours(24);
        private boolean allowReplay;
        private int maxBodyBytes = DocusignConfig.DEFAULT_CONNECT_MAX_BODY_BYTES;
        private String messagePrefix = "docusign-envelope-";
        private String envelopeIdVariable = "docusignEnvelopeId";
        private String statusVariable = "docusignEnvelopeStatus";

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

        public List<String> getHmacKeys() {
            return hmacKeys;
        }

        public void setHmacKeys(List<String> hmacKeys) {
            this.hmacKeys = hmacKeys;
        }

        public Duration getTolerance() {
            return tolerance;
        }

        public void setTolerance(Duration tolerance) {
            this.tolerance = tolerance;
        }

        public boolean isAllowReplay() {
            return allowReplay;
        }

        public void setAllowReplay(boolean allowReplay) {
            this.allowReplay = allowReplay;
        }

        public int getMaxBodyBytes() {
            return maxBodyBytes;
        }

        public void setMaxBodyBytes(int maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
        }

        public String getMessagePrefix() {
            return messagePrefix;
        }

        public void setMessagePrefix(String messagePrefix) {
            this.messagePrefix = messagePrefix;
        }

        public String getEnvelopeIdVariable() {
            return envelopeIdVariable;
        }

        public void setEnvelopeIdVariable(String envelopeIdVariable) {
            this.envelopeIdVariable = envelopeIdVariable;
        }

        public String getStatusVariable() {
            return statusVariable;
        }

        public void setStatusVariable(String statusVariable) {
            this.statusVariable = statusVariable;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAccountId() {
        return accountId;
    }

    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public String getIntegrationKey() {
        return integrationKey;
    }

    public void setIntegrationKey(String integrationKey) {
        this.integrationKey = integrationKey;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getPrivateKey() {
        return privateKey;
    }

    public void setPrivateKey(String privateKey) {
        this.privateKey = privateKey;
    }

    public DocusignConfig.Environment getEnvironment() {
        return environment;
    }

    public void setEnvironment(DocusignConfig.Environment environment) {
        this.environment = environment;
    }

    public String getAuthHost() {
        return authHost;
    }

    public void setAuthHost(String authHost) {
        this.authHost = authHost;
    }

    public String getBaseUri() {
        return baseUri;
    }

    public void setBaseUri(String baseUri) {
        this.baseUri = baseUri;
    }

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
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

    public Duration getMaxCallDuration() {
        return maxCallDuration;
    }

    public void setMaxCallDuration(Duration maxCallDuration) {
        this.maxCallDuration = maxCallDuration;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    public Duration getMaxRetryWait() {
        return maxRetryWait;
    }

    public void setMaxRetryWait(Duration maxRetryWait) {
        this.maxRetryWait = maxRetryWait;
    }

    public long getMaxDocumentBytes() {
        return maxDocumentBytes;
    }

    public void setMaxDocumentBytes(long maxDocumentBytes) {
        this.maxDocumentBytes = maxDocumentBytes;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        this.retryDelay = retryDelay;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Connect getConnect() {
        return connect;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the plugin's (it stops the
     * engine at startup).
     *
     * @return the plugin
     */
    public DocusignPlugin toPlugin() {
        DocusignConfig config = new DocusignConfig();
        config.setAccountId(accountId);
        config.setIntegrationKey(integrationKey);
        config.setUserId(userId);
        config.setPrivateKey(privateKey);
        config.setEnvironment(environment);
        config.setAuthHost(authHost);
        config.setBaseUri(baseUri);
        config.setAllowedHosts(allowedHosts);
        config.setAllowInsecureHttp(allowInsecureHttp);
        config.setConnectTimeout(connectTimeout);
        config.setRequestTimeout(requestTimeout);
        config.setMaxCallDuration(maxCallDuration);
        config.setMaxRetries(maxRetries);
        config.setMaxRetryWait(maxRetryWait);
        config.setRetryDelay(retryDelay);
        config.setMaxDocumentBytes(maxDocumentBytes);
        config.setStringVariableLimit(stringVariableLimit);
        config.setConnectHmacKeys(connect.hmacKeys);
        config.setConnectTolerance(connect.tolerance);
        config.setConnectAllowReplay(connect.allowReplay);
        config.setConnectMaxBodyBytes(connect.maxBodyBytes);
        config.setMessagePrefix(connect.messagePrefix);
        config.setEnvelopeIdVariable(connect.envelopeIdVariable);
        config.setStatusVariable(connect.statusVariable);
        return new DocusignPlugin(config);
    }
}
