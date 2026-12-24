/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.spring;

import io.github.kthoms.operaton.connector.webdav.WebdavServerConfig;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.webdav.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties(WebdavProperties.PREFIX)
public class WebdavProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.webdav";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** Server used when a call names none; optional when exactly one server is configured. */
    private String defaultServer;

    /**
     * The longest text the delegates and inbound pollers store as a string variable, 1 to 4000; longer text
     * becomes a JSON object value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the
     * other databases.
     */
    private int stringVariableLimit = WebdavServerRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named servers. */
    private Map<String, WebdavServerConfig> servers = new LinkedHashMap<>();

    /** The named inbound pollers. */
    private Map<String, Inbound> inbound = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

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

    public Map<String, WebdavServerConfig> getServers() {
        return servers;
    }

    public void setServers(Map<String, WebdavServerConfig> servers) {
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
        private int batchSize = 50;
        private WebdavInboundSettings.Completion completion = WebdavInboundSettings.Completion.MOVE;
        private String processedDirectory;
        private String failedDirectory;
        private String markSuffix = ".processed";
        private String failedSuffix = ".failed";
        private List<String> ignoreSuffixes = new ArrayList<>(List.of(".part"));
        private int maxAttempts = 3;
        private WebdavInboundSettings.Content content = WebdavInboundSettings.Content.FILE;
        private Long maxFileSize;
        private String variablePrefix = WebdavInboundSettings.DEFAULT_VARIABLE_PREFIX;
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

        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public WebdavInboundSettings.Completion getCompletion() {
            return completion;
        }

        public void setCompletion(WebdavInboundSettings.Completion completion) {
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

        public WebdavInboundSettings.Content getContent() {
            return content;
        }

        public void setContent(WebdavInboundSettings.Content content) {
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
