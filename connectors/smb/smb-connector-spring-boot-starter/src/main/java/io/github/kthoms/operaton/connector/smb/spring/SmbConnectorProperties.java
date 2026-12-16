/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.spring;

import io.github.kthoms.operaton.connector.smb.SmbServerConfig;
import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.inbound.SmbInboundSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.smb.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.smb")
public class SmbConnectorProperties {

    /** Server used when a call names none; optional when exactly one server is configured. */
    private String defaultServer;

    /**
     * The longest text the delegates and inbound pollers store as a string variable, 1 to 4000; longer text
     * becomes a JSON object value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the
     * other databases.
     */
    private int stringVariableLimit = SmbServerRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named servers. */
    private Map<String, SmbServerConfig> servers = new LinkedHashMap<>();

    /** The named inbound pollers. */
    private Map<String, Inbound> inbound = new LinkedHashMap<>();

    public String getDefaultServer() {
        return defaultServer;
    }

    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, SmbServerConfig> getServers() {
        return servers;
    }

    public void setServers(Map<String, SmbServerConfig> servers) {
        this.servers = servers;
    }

    public Map<String, Inbound> getInbound() {
        return inbound;
    }

    public void setInbound(Map<String, Inbound> inbound) {
        this.inbound = inbound;
    }

    /** One inbound poller. */
    public static class Inbound {
        private boolean enabled = true;
        private String server;
        private String directory;
        private String glob;
        private String regex;
        private int depth = 1;
        private int stablePolls = 2;
        private Duration pollInterval = Duration.ofSeconds(30);
        private Duration claimTimeout = Duration.ofMinutes(10);
        private int batchSize = 50;
        private SmbInboundSettings.Completion completion = SmbInboundSettings.Completion.MOVE;
        private String processedDirectory;
        private String failedDirectory;
        private String markSuffix = ".processed";
        private String failedSuffix = ".failed";
        private List<String> ignoreSuffixes = new ArrayList<>(List.of(".part"));
        private int maxAttempts = 3;
        private SmbInboundSettings.Content content = SmbInboundSettings.Content.FILE;
        private Long maxFileSize;
        private String variablePrefix = SmbInboundSettings.DEFAULT_VARIABLE_PREFIX;
        private String processDefinitionKey;
        private String messageName;
        private String businessKeyPattern;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getServer() {
            return server;
        }

        public void setServer(String server) {
            this.server = server;
        }

        public String getDirectory() {
            return directory;
        }

        public void setDirectory(String directory) {
            this.directory = directory;
        }

        public String getGlob() {
            return glob;
        }

        public void setGlob(String glob) {
            this.glob = glob;
        }

        public String getRegex() {
            return regex;
        }

        public void setRegex(String regex) {
            this.regex = regex;
        }

        public int getDepth() {
            return depth;
        }

        public void setDepth(int depth) {
            this.depth = depth;
        }

        public int getStablePolls() {
            return stablePolls;
        }

        public void setStablePolls(int stablePolls) {
            this.stablePolls = stablePolls;
        }

        public Duration getPollInterval() {
            return pollInterval;
        }

        public Duration getClaimTimeout() {
            return claimTimeout;
        }

        public void setClaimTimeout(Duration claimTimeout) {
            this.claimTimeout = claimTimeout;
        }

        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public SmbInboundSettings.Completion getCompletion() {
            return completion;
        }

        public void setCompletion(SmbInboundSettings.Completion completion) {
            this.completion = completion;
        }

        public String getProcessedDirectory() {
            return processedDirectory;
        }

        public void setProcessedDirectory(String processedDirectory) {
            this.processedDirectory = processedDirectory;
        }

        public String getFailedDirectory() {
            return failedDirectory;
        }

        public void setFailedDirectory(String failedDirectory) {
            this.failedDirectory = failedDirectory;
        }

        public String getMarkSuffix() {
            return markSuffix;
        }

        public void setMarkSuffix(String markSuffix) {
            this.markSuffix = markSuffix;
        }

        public String getFailedSuffix() {
            return failedSuffix;
        }

        public void setFailedSuffix(String failedSuffix) {
            this.failedSuffix = failedSuffix;
        }

        public List<String> getIgnoreSuffixes() {
            return ignoreSuffixes;
        }

        public void setIgnoreSuffixes(List<String> ignoreSuffixes) {
            this.ignoreSuffixes = ignoreSuffixes;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public SmbInboundSettings.Content getContent() {
            return content;
        }

        public void setContent(SmbInboundSettings.Content content) {
            this.content = content;
        }

        public Long getMaxFileSize() {
            return maxFileSize;
        }

        public void setMaxFileSize(Long maxFileSize) {
            this.maxFileSize = maxFileSize;
        }

        public String getVariablePrefix() {
            return variablePrefix;
        }

        public void setVariablePrefix(String variablePrefix) {
            this.variablePrefix = variablePrefix;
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

        public String getBusinessKeyPattern() {
            return businessKeyPattern;
        }

        public void setBusinessKeyPattern(String businessKeyPattern) {
            this.businessKeyPattern = businessKeyPattern;
        }
    }
}
