/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.spring;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.audit-export.*}; mapped onto the plugin. */
@ConfigurationProperties(prefix = "operaton.extensions.plugin.audit-export")
public class AuditExportProperties {

    /** Whether the plugin is registered. */
    private boolean enabled = true;
    /** Where events go: http, syslog-tcp or syslog-udp. */
    private String sink = "http";
    /** Event format: json, cef or rfc5424. */
    private String format = "json";
    /** Name of the cursor; one exporter per name. */
    private String cursorName = "default";
    /** Where a new cursor starts: now or oldest. */
    private String initialPosition = "now";
    /** Pause between export cycles. */
    private Duration pollInterval = Duration.ofSeconds(10);
    /** Rows younger than this are not read yet; most transactions commit within it, so their rows arrive in order. */
    private Duration commitLag = Duration.ofSeconds(5);
    /** How far behind the watermark a late-committed row is still exported normally; twice as far with a gap report. */
    private Duration overlap = Duration.ofMinutes(10);
    /** How far before the re-check window a row that committed too late to be exported is still detected and reported. */
    private Duration auditHorizon = Duration.ofHours(24);
    /** Backlog age that logs an ERROR while the export fails; unset derives it from the engine's historyTimeToLive. */
    private Duration backlogAlarm;
    /** Most events per batch. */
    private int batchSize = 500;
    /** Longest pause after repeated failures. */
    private Duration maxBackoff = Duration.ofMinutes(5);
    /** Entity types to export, for example Authorization and User; empty exports all. */
    private List<String> entityTypes = List.of();
    /** Operation log categories to export (Admin, Operator, TaskWorker); empty exports all. */
    private List<String> categories = List.of();
    /** Whether old and new values of a change are exported. */
    private boolean includeValues = true;
    /** User id the exporter acts as. */
    private String exporterUserId = "audit-export";
    /** CEF Device Version; the engine's version when unset. */
    private String cefDeviceVersion;

    private final Http http = new Http();
    private final Syslog syslog = new Syslog();

    public static class Http {
        /** Receiver URL. */
        private String url;
        /** Allows an http:// receiver URL on a non-loopback host (SEC-3); logs a warning at startup. Off by default. */
        private boolean allowInsecureHttp;
        /** Complete value of the Authorization header, for example "Bearer token". */
        private String authorization;
        /** Extra headers. */
        private Map<String, String> headers = new LinkedHashMap<>();
        /** Connect and request timeout. */
        private Duration timeout = Duration.ofSeconds(10);

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public boolean isAllowInsecureHttp() {
            return allowInsecureHttp;
        }

        public void setAllowInsecureHttp(boolean allowInsecureHttp) {
            this.allowInsecureHttp = allowInsecureHttp;
        }

        public String getAuthorization() {
            return authorization;
        }

        public void setAuthorization(String authorization) {
            this.authorization = authorization;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }
    }

    public static class Syslog {
        /** Receiver host. */
        private String host;
        /** Receiver port. */
        private int port = 514;
        /** RFC 5424 facility, 0..23. */
        private int facility = 13;
        /** RFC 5424 severity, 0..7. */
        private int severity = 5;
        /** RFC 5424 APP-NAME. */
        private String appName = "operaton";
        /** RFC 5424 HOSTNAME; the local host name when unset. */
        private String hostname;
        /** TCP framing: octet-counting or newline. */
        private String tcpFraming = "octet-counting";
        /** Connect timeout and the deadline of one TCP batch. */
        private Duration timeout = Duration.ofSeconds(10);
        /** Largest UDP datagram in bytes. */
        private int maxMessageBytes = 8192;

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public int getFacility() {
            return facility;
        }

        public void setFacility(int facility) {
            this.facility = facility;
        }

        public int getSeverity() {
            return severity;
        }

        public void setSeverity(int severity) {
            this.severity = severity;
        }

        public String getAppName() {
            return appName;
        }

        public void setAppName(String appName) {
            this.appName = appName;
        }

        public String getHostname() {
            return hostname;
        }

        public void setHostname(String hostname) {
            this.hostname = hostname;
        }

        public String getTcpFraming() {
            return tcpFraming;
        }

        public void setTcpFraming(String tcpFraming) {
            this.tcpFraming = tcpFraming;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public int getMaxMessageBytes() {
            return maxMessageBytes;
        }

        public void setMaxMessageBytes(int maxMessageBytes) {
            this.maxMessageBytes = maxMessageBytes;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getSink() {
        return sink;
    }

    public void setSink(String sink) {
        this.sink = sink;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public String getCursorName() {
        return cursorName;
    }

    public void setCursorName(String cursorName) {
        this.cursorName = cursorName;
    }

    public String getInitialPosition() {
        return initialPosition;
    }

    public void setInitialPosition(String initialPosition) {
        this.initialPosition = initialPosition;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    public Duration getCommitLag() {
        return commitLag;
    }

    public void setCommitLag(Duration commitLag) {
        this.commitLag = commitLag;
    }

    public Duration getOverlap() {
        return overlap;
    }

    public void setOverlap(Duration overlap) {
        this.overlap = overlap;
    }

    public Duration getAuditHorizon() {
        return auditHorizon;
    }

    public void setAuditHorizon(Duration auditHorizon) {
        this.auditHorizon = auditHorizon;
    }

    public Duration getBacklogAlarm() {
        return backlogAlarm;
    }

    public void setBacklogAlarm(Duration backlogAlarm) {
        this.backlogAlarm = backlogAlarm;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public Duration getMaxBackoff() {
        return maxBackoff;
    }

    public void setMaxBackoff(Duration maxBackoff) {
        this.maxBackoff = maxBackoff;
    }

    public List<String> getEntityTypes() {
        return entityTypes;
    }

    public void setEntityTypes(List<String> entityTypes) {
        this.entityTypes = entityTypes;
    }

    public List<String> getCategories() {
        return categories;
    }

    public void setCategories(List<String> categories) {
        this.categories = categories;
    }

    public boolean isIncludeValues() {
        return includeValues;
    }

    public void setIncludeValues(boolean includeValues) {
        this.includeValues = includeValues;
    }

    public String getExporterUserId() {
        return exporterUserId;
    }

    public void setExporterUserId(String exporterUserId) {
        this.exporterUserId = exporterUserId;
    }

    public String getCefDeviceVersion() {
        return cefDeviceVersion;
    }

    public void setCefDeviceVersion(String cefDeviceVersion) {
        this.cefDeviceVersion = cefDeviceVersion;
    }

    public Http getHttp() {
        return http;
    }

    public Syslog getSyslog() {
        return syslog;
    }
}
