/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import io.github.kthoms.operaton.plugin.auditexport.internal.CloseOnEngineShutdownInterceptor;
import io.github.kthoms.operaton.plugin.auditexport.internal.CursorStore;
import io.github.kthoms.operaton.plugin.auditexport.internal.EventEncoder;
import io.github.kthoms.operaton.plugin.auditexport.internal.HttpSink;
import io.github.kthoms.operaton.plugin.auditexport.internal.SyslogSettings;
import io.github.kthoms.operaton.plugin.auditexport.internal.SyslogTcpSink;
import io.github.kthoms.operaton.plugin.auditexport.internal.SyslogUdpSink;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.event.HistoryEventTypes;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.impl.util.ParseUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that exports the user operation log ({@code ACT_HI_OP_LOG}, which also records authorization,
 * user, group and tenant changes) to a SIEM as JSON, CEF or RFC 5424 syslog over HTTP, syslog TCP or syslog UDP.
 *
 * <p><b>Design.</b> The plugin does not hook into the engine's transaction. A daemon thread polls the operation log
 * after a durable cursor (a property in {@code ACT_GE_PROPERTY}), sends the rows to the sink in batches and moves the
 * cursor after each batch the sink accepted. Nothing network-related runs inside an engine transaction or on a job
 * executor thread, unless a caller runs {@link #exportNow()} there.
 *
 * <p><b>Delivery.</b> At least once with a dedupe key: every row is sent until a batch containing it was accepted
 * and the cursor persisted, so a failure or crash resends the batch and the receiver must deduplicate on the event
 * {@code id}. New rows follow (timestamp, id) order. A row's timestamp is taken when the operation is logged, before
 * its transaction commits: each cycle re-checks a window of {@code 2 x overlapMillis} behind the watermark and exports a
 * row that committed late there; one more than {@code overlapMillis} behind is also reported as a gap (ERROR, statistic,
 * gap event). A row that commits even later, into the {@code auditHorizonMillis} before that window, is not exported but
 * reported the same way, from a per-slice row count. HTTP gives a real acknowledgement (2xx); syslog over TCP and UDP does not (see the sinks). See the README
 * for the full statement.
 *
 * <p>All scalar properties can be set from {@code bpm-platform.xml} or {@code processEnginePlugins}; the configuration is
 * validated in {@link #preInit}, an invalid configuration fails the engine start. One plugin instance serves one engine.
 * Run the exporter of one cursor name on one node at a time. The plugin owns a thread: call {@link #close()} when the
 * engine is shut down (the Spring Boot starter does it; a plain engine closes it by itself).
 */
public class AuditExportPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AuditExportPlugin.class);
    private static final String PREFIX = "audit-export: ";

    private String sinkType = "http";
    private String format = "json";
    private String httpUrl;
    private boolean allowInsecureHttp;
    private String httpAuthorization;
    private Map<String, String> httpHeaders = new LinkedHashMap<>();
    private int httpTimeoutMillis = 10_000;
    private String syslogHost;
    private int syslogPort = 514;
    private int syslogFacility = 13;
    private int syslogSeverity = 5;
    private String syslogAppName = "operaton";
    private String syslogHostname;
    private String syslogTcpFraming = "octet-counting";
    private int syslogTimeoutMillis = 10_000;
    private int syslogMaxMessageBytes = 8192;
    private String cefDeviceVersion;
    private String cursorName = "default";
    private String initialPosition = "now";
    private long pollIntervalMillis = 10_000;
    private long commitLagMillis = 5_000;
    private long overlapMillis = 600_000;
    private long auditHorizonMillis = 86_400_000;
    private long backlogAlarmMillis;
    private int batchSize = 500;
    private long maxBackoffMillis = 300_000;
    private String entityTypesCsv = "";
    private String categoriesCsv = "";
    private boolean includeValues = true;
    private String exporterUserId = "audit-export";
    private AuditSink customSink;

    private final ExportStatistics statistics = new ExportStatistics();
    private final AtomicBoolean closed = new AtomicBoolean();
    private AuditExporter.Options options;
    private AuditSink sink;
    private boolean initialized;
    private volatile AuditExporter exporter;
    private volatile ExportScheduler scheduler;

    // ---- observation

    /** Counters and the last error of the exporter. */
    public ExportStatistics getStatistics() {
        return statistics;
    }

    /**
     * Runs one export cycle now, on the calling thread, and returns the number of events the sink accepted. It waits for
     * a cycle the poller is running and throws {@link AuditExportException} when the sink fails. The cycle reads and
     * writes its cursor in transactions of its own (requires new): called inside a caller's transaction it sees only
     * committed rows and its cursor write does not roll back with the caller. It still blocks the caller for the send;
     * do not call it from a delegate or inside a business transaction.
     */
    public int exportNow() {
        AuditExporter current = exporter;
        if (current == null) {
            throw new IllegalStateException(PREFIX + "the plugin has not been started by an engine yet");
        }
        int sent = current.exportDue();
        statistics.cycleSucceeded();
        return sent;
    }

    // ---- configuration

    /** Where events go: {@code http}, {@code syslog-tcp} or {@code syslog-udp}. */
    public String getSinkType() {
        return sinkType;
    }

    public void setSinkType(String sinkType) {
        this.sinkType = sinkType;
    }

    /** Event format: {@code json}, {@code cef} or {@code rfc5424}. */
    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    /** Receiver URL for {@code sinkType=http}. */
    public String getHttpUrl() {
        return httpUrl;
    }

    /**
     * Allows an {@code http://} URL for a host that is not a loopback address (SEC-3); off by default. Setting it
     * logs a warning at startup. Only {@code http} and {@code https} are accepted either way.
     */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public void setHttpUrl(String httpUrl) {
        this.httpUrl = httpUrl;
    }

    /** Complete value of the {@code Authorization} header, for example {@code Bearer <token>} or {@code Splunk <token>}. */
    public String getHttpAuthorization() {
        return httpAuthorization;
    }

    public void setHttpAuthorization(String httpAuthorization) {
        this.httpAuthorization = httpAuthorization;
    }

    /** Extra HTTP headers. */
    public Map<String, String> getHttpHeaders() {
        return httpHeaders;
    }

    public void setHttpHeaders(Map<String, String> httpHeaders) {
        this.httpHeaders = httpHeaders == null ? new LinkedHashMap<>() : new LinkedHashMap<>(httpHeaders);
    }

    /** {@link #setHttpHeaders} for {@code bpm-platform.xml}: one {@code Name=value} per line. */
    public void setHttpHeadersLines(String lines) {
        setHttpHeaders(PropertyText.lines("httpHeadersLines", lines));
    }

    /** HTTP connect and request timeout. */
    public int getHttpTimeoutMillis() {
        return httpTimeoutMillis;
    }

    public void setHttpTimeoutMillis(int httpTimeoutMillis) {
        this.httpTimeoutMillis = httpTimeoutMillis;
    }

    /** Syslog receiver host for the syslog sinks. */
    public String getSyslogHost() {
        return syslogHost;
    }

    public void setSyslogHost(String syslogHost) {
        this.syslogHost = syslogHost;
    }

    /** Syslog receiver port. */
    public int getSyslogPort() {
        return syslogPort;
    }

    public void setSyslogPort(int syslogPort) {
        this.syslogPort = syslogPort;
    }

    /** RFC 5424 facility, 0..23; 13 is "log audit". */
    public int getSyslogFacility() {
        return syslogFacility;
    }

    public void setSyslogFacility(int syslogFacility) {
        this.syslogFacility = syslogFacility;
    }

    /** RFC 5424 severity, 0..7; 5 is "notice". */
    public int getSyslogSeverity() {
        return syslogSeverity;
    }

    public void setSyslogSeverity(int syslogSeverity) {
        this.syslogSeverity = syslogSeverity;
    }

    /** RFC 5424 APP-NAME. */
    public String getSyslogAppName() {
        return syslogAppName;
    }

    public void setSyslogAppName(String syslogAppName) {
        this.syslogAppName = syslogAppName;
    }

    /** RFC 5424 HOSTNAME; the local host name when unset. */
    public String getSyslogHostname() {
        return syslogHostname;
    }

    public void setSyslogHostname(String syslogHostname) {
        this.syslogHostname = syslogHostname;
    }

    /** Framing on syslog TCP: {@code octet-counting} (RFC 6587) or {@code newline}. */
    public String getSyslogTcpFraming() {
        return syslogTcpFraming;
    }

    public void setSyslogTcpFraming(String syslogTcpFraming) {
        this.syslogTcpFraming = syslogTcpFraming;
    }

    /** Syslog connect timeout and, for TCP, the deadline of one batch. */
    public int getSyslogTimeoutMillis() {
        return syslogTimeoutMillis;
    }

    public void setSyslogTimeoutMillis(int syslogTimeoutMillis) {
        this.syslogTimeoutMillis = syslogTimeoutMillis;
    }

    /** Largest syslog UDP datagram in bytes; a longer event fails the export instead of being cut. */
    public int getSyslogMaxMessageBytes() {
        return syslogMaxMessageBytes;
    }

    public void setSyslogMaxMessageBytes(int syslogMaxMessageBytes) {
        this.syslogMaxMessageBytes = syslogMaxMessageBytes;
    }

    /** CEF "Device Version"; the engine's version from its jar manifest when unset. */
    public String getCefDeviceVersion() {
        return cefDeviceVersion;
    }

    public void setCefDeviceVersion(String cefDeviceVersion) {
        this.cefDeviceVersion = cefDeviceVersion;
    }

    /** Name of the cursor (property {@code audit-export.cursor.<name>}); one exporter per name. */
    public String getCursorName() {
        return cursorName;
    }

    public void setCursorName(String cursorName) {
        this.cursorName = cursorName;
    }

    /** Where a new cursor starts: {@code now} (default) or {@code oldest} (everything still in the history). */
    public String getInitialPosition() {
        return initialPosition;
    }

    public void setInitialPosition(String initialPosition) {
        this.initialPosition = initialPosition;
    }

    /** Pause between export cycles. */
    public long getPollIntervalMillis() {
        return pollIntervalMillis;
    }

    public void setPollIntervalMillis(long pollIntervalMillis) {
        this.pollIntervalMillis = pollIntervalMillis;
    }

    /** Rows younger than this are not read yet; most transactions commit within it, so their rows arrive in order. */
    public long getCommitLagMillis() {
        return commitLagMillis;
    }

    public void setCommitLagMillis(long commitLagMillis) {
        this.commitLagMillis = commitLagMillis;
    }

    /**
     * How far behind the watermark a row that committed late is still exported normally (default 10 minutes); rows up
     * to twice as far behind are exported with a gap report. Must be larger than {@code commitLagMillis}; set it above
     * your longest transaction plus the clock skew between engine nodes.
     */
    public long getOverlapMillis() {
        return overlapMillis;
    }

    public void setOverlapMillis(long overlapMillis) {
        this.overlapMillis = overlapMillis;
    }

    /**
     * How far before the re-check window ({@code 2 x overlapMillis} behind the watermark) a row that committed too late
     * to be exported is still detected and reported (default 24 hours). Each cycle counts the rows of this range with
     * one query over the indexed timestamp column; a longer horizon costs a longer count.
     */
    public long getAuditHorizonMillis() {
        return auditHorizonMillis;
    }

    public void setAuditHorizonMillis(long auditHorizonMillis) {
        this.auditHorizonMillis = auditHorizonMillis;
    }

    /**
     * Age of the oldest waiting row at which a failing export logs an ERROR because the history cleanup may remove rows
     * before they are exported; 0 (default) derives it: half the engine's {@code historyTimeToLive}, at least one hour,
     * or 24 hours when the engine has none.
     */
    public long getBacklogAlarmMillis() {
        return backlogAlarmMillis;
    }

    public void setBacklogAlarmMillis(long backlogAlarmMillis) {
        this.backlogAlarmMillis = backlogAlarmMillis;
    }

    /** Most events per batch (HTTP request, or syslog connection). */
    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    /** Longest pause after repeated failures. */
    public long getMaxBackoffMillis() {
        return maxBackoffMillis;
    }

    public void setMaxBackoffMillis(long maxBackoffMillis) {
        this.maxBackoffMillis = maxBackoffMillis;
    }

    /** Comma separated entity types to export (for example {@code Authorization,User}); empty exports all. */
    public String getEntityTypesCsv() {
        return entityTypesCsv;
    }

    public void setEntityTypesCsv(String entityTypesCsv) {
        this.entityTypesCsv = entityTypesCsv;
    }

    /** Comma separated operation log categories ({@code Admin,Operator,TaskWorker}); empty exports all. */
    public String getCategoriesCsv() {
        return categoriesCsv;
    }

    public void setCategoriesCsv(String categoriesCsv) {
        this.categoriesCsv = categoriesCsv;
    }

    /** Whether the old and new values of a change are exported; false leaves them out. */
    public boolean getIncludeValues() {
        return includeValues;
    }

    public void setIncludeValues(boolean includeValues) {
        this.includeValues = includeValues;
    }

    /** User id the exporter acts as (in group {@code operaton-admin}), so it can read history when authorization is on. */
    public String getExporterUserId() {
        return exporterUserId;
    }

    public void setExporterUserId(String exporterUserId) {
        this.exporterUserId = exporterUserId;
    }

    /**
     * Uses this sink instead of the configured one (code only). The sink settings ({@code sinkType}, {@code format},
     * {@code http*}, {@code syslog*}) are then ignored; the plugin closes the sink with itself.
     */
    public void setSink(AuditSink sink) {
        this.customSink = sink;
    }

    // ---- lifecycle

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (initialized) {
            throw new IllegalStateException(
                    PREFIX + "this plugin instance already serves an engine; create one plugin per engine");
        }
        options = validateOptions();
        sink = customSink != null ? customSink : buildSink();
        initialized = true;

        List<CommandInterceptor> interceptors = configuration.getCustomPreCommandInterceptorsTxRequired();
        List<CommandInterceptor> withClose = interceptors == null ? new ArrayList<>() : new ArrayList<>(interceptors);
        withClose.add(new CloseOnEngineShutdownInterceptor(this::close));
        configuration.setCustomPreCommandInterceptorsTxRequired(withClose);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        // with history "auto" the level is resolved from the database while the engine is built; checked afterwards
        if (configuration.getHistoryLevel() != null) {
            String problem = historyProblem(configuration, "");
            if (problem != null) {
                close();
                throw new IllegalStateException(problem);
            }
        }
        if (!configuration.isEnableDefaultDbHistoryEventHandler()) {
            close();
            throw new IllegalStateException(PREFIX + "the default database history event handler is disabled, so"
                    + " ACT_HI_OP_LOG stays empty and there is nothing to export; keep it enabled");
        }
        if (configuration.isRestrictUserOperationLogToAuthenticatedUsers()) {
            LOG.warn("audit-export: restrictUserOperationLogToAuthenticatedUsers is true (the engine's default), so the"
                    + " engine writes no operation log row, and nothing is exported, for operations without an"
                    + " authenticated user (API calls from code that sets no authentication, job executor work);"
                    + " set it to false to log those too");
        }
    }

    private static String historyProblem(ProcessEngineConfigurationImpl configuration, String resolvedFrom) {
        if (configuration.getHistoryLevel() == null) {
            return PREFIX + "the engine's history level could not be resolved" + resolvedFrom;
        }
        if (!configuration.getHistoryLevel().isHistoryEventProduced(HistoryEventTypes.USER_OPERATION_LOG, null)) {
            return PREFIX + "the engine's history level ("
                    + configuration.getHistoryLevel().getName() + resolvedFrom
                    + ") does not write the user operation log; the engine writes it at history level 'full' only";
        }
        return null;
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine engine) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        String problem = historyProblem(configuration, ", resolved from history 'auto'");
        if (problem != null) {
            close();
            engine.close();
            throw new ProcessEngineException(problem);
        }
        // requires new: a cycle started by hand inside a caller's transaction reads committed rows only, and its cursor
        // write neither joins nor rolls back with the caller
        CommandExecutor requiresNew = configuration.getCommandExecutorTxRequiresNew();
        CursorStore store = new CursorStore(requiresNew, cursorName);
        AuditExporter created = new AuditExporter(engine, options, sink, store, statistics, requiresNew);
        try {
            created.initialize();
        } catch (RuntimeException e) {
            close();
            engine.close();
            throw new ProcessEngineException(PREFIX + "cannot initialise the cursor: " + e.getMessage(), e);
        }
        long alarm = backlogAlarmMillis > 0 ? backlogAlarmMillis : derivedBacklogAlarm(configuration);
        ExportScheduler started =
                new ExportScheduler(engine.getName(), created, statistics, pollIntervalMillis, maxBackoffMillis, alarm);
        exporter = created;
        scheduler = started;
        warnIfTheTimeZoneChangesOffset(ZoneId.systemDefault());
        started.start();
        LOG.info(
                "audit-export: exporting the user operation log of engine '{}' to {} every {} ms (batch {}, lag {} ms,"
                        + " overlap {} ms, audit horizon {} ms, backlog alarm {} ms)",
                engine.getName(),
                sink.describe(),
                pollIntervalMillis,
                batchSize,
                commitLagMillis,
                overlapMillis,
                auditHorizonMillis,
                alarm);
    }

    /**
     * {@code ACT_HI_OP_LOG.TIMESTAMP_} has no time zone: the JDBC driver writes and reads it as wall-clock time of the
     * JVM's zone. When that zone changes its offset (daylight saving time), the rows of the repeated hour read back an
     * hour off, behind the export position, and are reported as gap or missed rows instead of being exported in order.
     */
    static void warnIfTheTimeZoneChangesOffset(ZoneId zone) {
        ZoneOffsetTransition next = zone.getRules().nextTransition(Instant.now());
        if (next != null) {
            LOG.warn(
                    "audit-export: the JVM time zone {} changes its UTC offset (next on {}); the operation log timestamp"
                            + " has no time zone, so when the clock goes back the rows of the repeated hour are reported"
                            + " as gap or missed rows (gapRows, missedRows) instead of being exported in order; run"
                            + " every engine node in UTC or another fixed-offset zone (-Duser.timezone=UTC)",
                    zone.getId(),
                    next.getInstant());
        }
    }

    /** Half the engine's default {@code historyTimeToLive} (days), at least one hour; 24 hours when it has none. */
    private static long derivedBacklogAlarm(ProcessEngineConfigurationImpl configuration) {
        Integer days = ParseUtil.parseHistoryTimeToLive(configuration.getHistoryTimeToLive());
        if (days == null) {
            return Duration.ofHours(24).toMillis();
        }
        return Math.max(Duration.ofHours(1).toMillis(), Duration.ofDays(days).toMillis() / 2);
    }

    /** Stops the exporter thread and closes the sink. Idempotent; called automatically when the engine closes. */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        ExportScheduler current = scheduler;
        if (current != null) {
            current.close();
        } else if (exporter != null) {
            exporter.stop();
        }
        if (sink != null) {
            sink.close();
        }
    }

    // ---- validation

    private AuditExporter.Options validateOptions() {
        if (isBlank(cursorName)
                || cursorName.length() > CursorStore.maxNameLength()
                || !cursorName.matches("[A-Za-z0-9._-]+")) {
            throw invalid("cursorName must be 1.." + CursorStore.maxNameLength() + " characters of A-Z a-z 0-9 . _ -");
        }
        boolean oldest;
        switch (blankToEmpty(initialPosition).strip().toLowerCase(Locale.ROOT)) {
            case "now" -> oldest = false;
            case "oldest" -> oldest = true;
            default -> throw invalid("initialPosition must be 'now' or 'oldest'");
        }
        if (pollIntervalMillis < 1) {
            throw invalid("pollIntervalMillis must be positive");
        }
        if (commitLagMillis < 0) {
            throw invalid("commitLagMillis must not be negative");
        }
        if (overlapMillis <= commitLagMillis) {
            throw invalid("overlapMillis must be larger than commitLagMillis");
        }
        if (auditHorizonMillis < 1) {
            throw invalid("auditHorizonMillis must be positive");
        }
        if (backlogAlarmMillis < 0) {
            throw invalid("backlogAlarmMillis must not be negative (0 derives it from historyTimeToLive)");
        }
        if (batchSize < 1) {
            throw invalid("batchSize must be at least 1");
        }
        if (maxBackoffMillis < pollIntervalMillis) {
            throw invalid("maxBackoffMillis must be at least pollIntervalMillis");
        }
        if (isBlank(exporterUserId)) {
            throw invalid("exporterUserId must not be blank");
        }
        return new AuditExporter.Options(
                cursorName,
                oldest,
                batchSize,
                commitLagMillis,
                overlapMillis,
                auditHorizonMillis,
                toSet("entityTypesCsv", entityTypesCsv),
                toSet("categoriesCsv", categoriesCsv),
                includeValues,
                exporterUserId);
    }

    private Set<String> toSet(String property, String csv) {
        try {
            return new LinkedHashSet<>(PropertyText.csv(property, blankToEmpty(csv)));
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage(), e);
        }
    }

    private AuditSink buildSink() {
        AuditFormat auditFormat;
        try {
            auditFormat = AuditFormat.parse(format);
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage(), e);
        }
        String type = blankToEmpty(sinkType).strip().toLowerCase(Locale.ROOT);
        boolean syslog = type.equals("syslog-tcp") || type.equals("syslog-udp");
        if (!syslog && !type.equals("http")) {
            throw invalid("sinkType must be http, syslog-tcp or syslog-udp");
        }
        SyslogSettings settings = null;
        if (syslog || auditFormat == AuditFormat.RFC5424) {
            try {
                settings = new SyslogSettings(syslogFacility, syslogSeverity, syslogAppName, resolveHostname());
            } catch (IllegalArgumentException e) {
                throw invalid(e.getMessage(), e);
            }
        }
        EventEncoder encoder = new EventEncoder(
                auditFormat, settings, auditFormat == AuditFormat.CEF ? resolveCefVersion() : cefDeviceVersion);
        try {
            return switch (type) {
                case "http" -> httpSink(encoder);
                case "syslog-tcp" -> tcpSink(encoder);
                default -> udpSink(encoder);
            };
        } catch (IllegalArgumentException e) {
            throw invalid(e.getMessage(), e);
        }
    }

    private AuditSink httpSink(EventEncoder encoder) {
        if (isBlank(httpUrl)) {
            throw invalid("sinkType http needs httpUrl");
        }
        if (httpTimeoutMillis < 1) {
            throw invalid("httpTimeoutMillis must be positive");
        }
        URI uri;
        try {
            uri = URI.create(httpUrl.strip());
        } catch (IllegalArgumentException e) {
            throw invalid("httpUrl is not a valid URL", e);
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null || scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
            throw invalid("httpUrl must be an absolute http(s) URL");
        }
        checkTransport("httpUrl", uri);
        return new HttpSink(
                uri,
                encoder,
                isBlank(httpAuthorization) ? null : httpAuthorization,
                httpHeaders,
                Duration.ofMillis(httpTimeoutMillis));
    }

    /** Only http and https; plain http only to a loopback host unless {@code allowInsecureHttp} is set (a warning). */
    private void checkTransport(String property, URI uri) {
        String scheme = uri.getScheme();
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw invalid(property
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (the audit events and credentials would travel in clear text)");
        }
        LOG.warn(
                "audit-export: {} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so audit events and credentials travel in"
                        + " clear text",
                property,
                uri.getHost());
    }

    private static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        String h = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        return h.equalsIgnoreCase("localhost")
                || h.equals("::1")
                || h.equals("0:0:0:0:0:0:0:1")
                || h.matches("127(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    }

    private AuditSink tcpSink(EventEncoder encoder) {
        requireSyslogTarget();
        SyslogTcpSink.Framing framing =
                switch (blankToEmpty(syslogTcpFraming).strip().toLowerCase(Locale.ROOT)) {
                    case "octet-counting" -> SyslogTcpSink.Framing.OCTET_COUNTING;
                    case "newline" -> SyslogTcpSink.Framing.NEWLINE;
                    default -> throw invalid("syslogTcpFraming must be octet-counting or newline");
                };
        return new SyslogTcpSink(
                syslogHost.strip(), syslogPort, encoder, framing, Duration.ofMillis(syslogTimeoutMillis));
    }

    private AuditSink udpSink(EventEncoder encoder) {
        requireSyslogTarget();
        if (syslogMaxMessageBytes < 480 || syslogMaxMessageBytes > 65_507) {
            throw invalid("syslogMaxMessageBytes must be 480..65507");
        }
        return new SyslogUdpSink(
                syslogHost.strip(), syslogPort, encoder, syslogMaxMessageBytes, Duration.ofMillis(syslogTimeoutMillis));
    }

    private void requireSyslogTarget() {
        if (isBlank(syslogHost)) {
            throw invalid("a syslog sink needs syslogHost");
        }
        if (syslogPort < 1 || syslogPort > 65535) {
            throw invalid("syslogPort out of range 1..65535");
        }
        if (syslogTimeoutMillis < 1) {
            throw invalid("syslogTimeoutMillis must be positive");
        }
    }

    private String resolveHostname() {
        if (!isBlank(syslogHostname)) {
            return syslogHostname.strip();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            throw invalid("cannot determine the local host name for the RFC 5424 header; set syslogHostname", e);
        }
    }

    private String resolveCefVersion() {
        if (!isBlank(cefDeviceVersion)) {
            return cefDeviceVersion.strip();
        }
        String version = ProcessEngine.class.getPackage().getImplementationVersion();
        if (isBlank(version)) {
            throw invalid("cannot determine the engine version for the CEF header; set cefDeviceVersion");
        }
        return version;
    }

    private static String blankToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(PREFIX + message);
    }

    private static IllegalArgumentException invalid(String message, Throwable cause) {
        return new IllegalArgumentException(PREFIX + message, cause);
    }
}
