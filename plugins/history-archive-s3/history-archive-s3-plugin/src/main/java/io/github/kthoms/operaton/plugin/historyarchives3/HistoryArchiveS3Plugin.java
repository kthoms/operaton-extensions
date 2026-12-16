/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import io.github.kthoms.operaton.plugin.historyarchives3.internal.ArchiveBatchJobHandler;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.ArchiveBatches;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.ArchiveStore;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Archiver;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.CleanupHorizon;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.CleanupReports;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.CloseOnEngineShutdownInterceptor;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Settings;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.SweepJobHandler;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Sweeper;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.batch.BatchJobHandler;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.util.ParseUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Archives the history of finished process instances to S3-compatible storage, one JSON document per
 * process instance, so the engine's history cleanup can remove the instances from the database while
 * their history stays retrievable.
 *
 * <p>Register one instance in the engine configuration's {@code processEnginePlugins} and set at least
 * {@link #setBucket(String)}:
 *
 * <pre>{@code
 * HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
 * plugin.setBucket("operaton-history");
 * plugin.setSweepInterval("PT15M");
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>The plugin registers an engine batch type ({@code history-archive-s3}) and, with a
 * {@code sweepInterval}, a self-rescheduling timer job. Both run on the job executor, which must be
 * active on at least one node. Nothing changes for an engine in which no archive is requested and no
 * sweep interval is set. Archiving relies on the engine's internal batch and job handler SPI, which
 * is not public API.
 *
 * <p>One plugin instance serves one engine; configure it through the setters before the engine is
 * built. Every setter takes a {@code String}, {@code int} or {@code boolean} and no setter name is
 * overloaded, so the same property names work in Java, Spring XML and the {@code <properties>} of a
 * plugin in {@code bpm-platform.xml} (whose property conversion knows only these types). Lists are
 * comma-separated. Invalid configuration fails the engine start. After the engine is built, {@link
 * #getArchive()} gives the {@link HistoryArchive}.
 *
 * <p>A {@code sweepInterval} needs the engine's default, removal-time based history cleanup; with
 * {@code historyCleanupStrategy=endTimeBased} the engine start fails.
 */
public class HistoryArchiveS3Plugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(HistoryArchiveS3Plugin.class);
    private static final String ALL_PARTS =
            Arrays.stream(ArchivePart.values()).map(ArchivePart::name).collect(Collectors.joining(","));

    /** Default longest incident message: 2000, the width of ACT_RU_INCIDENT.INCIDENT_MSG_ on Oracle. */
    public static final int DEFAULT_INCIDENT_MESSAGE_LIMIT = CleanupReports.DEFAULT_INCIDENT_MESSAGE_LIMIT;

    /** Default {@code maxArchiveSize}: 64 MiB (67108864 bytes). */
    public static final long DEFAULT_MAX_ARCHIVE_SIZE = 64L * 1024 * 1024;

    /**
     * Largest accepted {@code maxArchiveSize}: {@code Integer.MAX_VALUE - 9}. A read asks for the limit plus one byte, and
     * {@code Integer.MAX_VALUE - 8} is the largest array a stream read allows.
     */
    public static final long MAX_ARCHIVE_SIZE_UPPER_BOUND = Integer.MAX_VALUE - 9L;

    private String bucket;
    private String prefix = "history/";
    private String endpoint;
    private boolean allowInsecureHttp;
    private String region;
    private String accessKey;
    private String secretKey;
    private String sessionToken;
    private Boolean pathStyleAccess;
    private String connectTimeout = "PT10S";
    private String socketTimeout = "PT60S";
    private String compression = Compression.GZIP.name();
    private String parts = ALL_PARTS;
    private boolean overwrite;
    private boolean verifyBucketOnStart = true;
    private int instancesPerJob = 25;
    private int jobsPerSeed;
    private String sweepInterval;
    private String sweepMinAge = "PT5M";
    private String sweepStartFrom = Instant.EPOCH.toString();
    private int sweepMaxInstances = 10_000;
    private String sweepProcessDefinitionKeys;
    private String sweepTenantIds;
    private String batchHistoryTimeToLive;
    private int incidentMessageLimit = DEFAULT_INCIDENT_MESSAGE_LIMIT;
    private long maxArchiveSize = DEFAULT_MAX_ARCHIVE_SIZE;

    private volatile Settings settings;
    private volatile ArchiveStore store;
    private volatile ArchiveBatchJobHandler batchHandler;
    private volatile SweepJobHandler sweepHandler;
    private volatile Sweeper sweeper;
    private volatile Archiver archiver;
    private volatile HistoryArchive archive;

    // ---- configuration -----------------------------------------------------------------------

    /** The bucket the archives are written to; required, and it must exist. */
    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    /** Key prefix of all archives; default {@code history/}. A missing trailing slash is added. */
    public void setPrefix(String prefix) {
        this.prefix = prefix;
    }

    /** Endpoint override for S3-compatible services (MinIO, Ceph, LocalStack); unset for AWS S3. */
    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    /**
     * Allows an {@code http://} endpoint for a host that is not a loopback address (SEC-3); off by default, so the
     * credentials and signed requests never travel in clear text to another host. Setting it logs a warning at
     * startup. Only {@code http} and {@code https} endpoints are accepted either way.
     */
    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /** AWS region; defaults to {@code us-east-1} with an endpoint override, else the AWS provider chain. */
    public void setRegion(String region) {
        this.region = region;
    }

    /** Static access key; with {@link #setSecretKey} only. Unset: the AWS default credentials provider chain. */
    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    /** Static secret key, never logged. */
    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    /** Static session token for temporary credentials; requires access and secret key. */
    public void setSessionToken(String sessionToken) {
        this.sessionToken = sessionToken;
    }

    /** Path-style addressing; default (unset) {@code true} with an endpoint override, else virtual-host style. */
    public void setPathStyleAccess(boolean pathStyleAccess) {
        this.pathStyleAccess = pathStyleAccess;
    }

    /** Connect timeout as an ISO 8601 duration; default {@code PT10S}. */
    public void setConnectTimeout(String connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /** Socket timeout as an ISO 8601 duration; default {@code PT60S}. */
    public void setSocketTimeout(String socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    /** How documents are stored: a {@link Compression} name, {@code GZIP} (default) or {@code NONE}. Readers accept both. */
    public void setCompression(String compression) {
        this.compression = compression;
    }

    /**
     * The parts of the history a document contains besides the process instance, which is always
     * archived: comma-separated {@link ArchivePart} names, for example {@code TASKS,VARIABLES}; default
     * all. At least one part is required.
     */
    public void setParts(String parts) {
        this.parts = parts;
    }

    /** Replace an existing document of the same process instance; default {@code false}: keep it. */
    public void setOverwrite(boolean overwrite) {
        this.overwrite = overwrite;
    }

    /** Check at engine start that the bucket is reachable; default {@code true}. */
    public void setVerifyBucketOnStart(boolean verifyBucketOnStart) {
        this.verifyBucketOnStart = verifyBucketOnStart;
    }

    /** Process instances one batch execution job archives; default 25. */
    public void setInstancesPerJob(int instancesPerJob) {
        this.instancesPerJob = instancesPerJob;
    }

    /** Batch execution jobs one seed job creates; default 0: the engine's {@code batchJobsPerSeed}. */
    public void setJobsPerSeed(int jobsPerSeed) {
        this.jobsPerSeed = jobsPerSeed;
    }

    /**
     * Interval of the scheduled sweep as an ISO 8601 duration (for example {@code PT15M}); default
     * unset: no schedule, archive with {@link HistoryArchive#archive} or {@link HistoryArchive#sweep()}.
     * It must be much shorter than the engine's history time to live, or history cleanup removes
     * instances before they are archived.
     */
    public void setSweepInterval(String sweepInterval) {
        this.sweepInterval = sweepInterval;
    }

    /**
     * A sweep only takes instances that finished at least this long ago, as an ISO 8601 duration;
     * default {@code PT5M}. It keeps the sweep behind transactions that are still running and commit
     * their history late; set it above the longest transaction you expect.
     */
    public void setSweepMinAge(String sweepMinAge) {
        this.sweepMinAge = sweepMinAge;
    }

    /** The first sweep takes instances that finished at or after this ISO 8601 instant; default the epoch (all). */
    public void setSweepStartFrom(String sweepStartFrom) {
        this.sweepStartFrom = sweepStartFrom;
    }

    /** The most instances one sweep puts into one batch; default 10000. */
    public void setSweepMaxInstances(int sweepMaxInstances) {
        this.sweepMaxInstances = sweepMaxInstances;
    }

    /** A sweep only takes instances of these process definition keys (comma-separated); default unset: all. */
    public void setSweepProcessDefinitionKeys(String keys) {
        this.sweepProcessDefinitionKeys = keys;
    }

    /** A sweep only takes instances of these tenant ids (comma-separated); default unset: all. */
    public void setSweepTenantIds(String tenantIds) {
        this.sweepTenantIds = tenantIds;
    }

    /**
     * How long the history of finished archive batches is kept, in the engine's time-to-live format:
     * days as {@code P<n>D} (for example {@code P30D}) or a plain number of days ({@code 30}); added to
     * the engine's {@code batchOperationsForHistoryCleanup}. Default unset: the engine's
     * {@code batchOperationHistoryTimeToLive} applies.
     */
    public void setBatchHistoryTimeToLive(String batchHistoryTimeToLive) {
        this.batchHistoryTimeToLive = batchHistoryTimeToLive;
    }

    /**
     * The longest message of a cleanup-report incident, 1 to 4000; a longer message is cut (the ERROR log line keeps
     * it whole). Default 2000, the width of the engine's column ACT_RU_INCIDENT.INCIDENT_MSG_ on Oracle; on
     * PostgreSQL, MySQL, MariaDB, SQL Server, DB2 and H2 it holds 4000. A value outside 1 to 4000 stops the engine at
     * startup.
     */
    public void setIncidentMessageLimit(int incidentMessageLimit) {
        this.incidentMessageLimit = incidentMessageLimit;
    }

    /**
     * The most bytes of one archive, in bytes; 1 to {@link #MAX_ARCHIVE_SIZE_UPPER_BOUND}. Default
     * {@link #DEFAULT_MAX_ARCHIVE_SIZE} (64 MiB). It bounds the archive document before compression (on write) and after
     * decompression (on read), and the stored object. An archive over the limit is not written: the instance is not
     * archived, its history stays in the database and the archive job fails. An object over the limit is not read. The
     * plugin never writes an archive it could not read back. A value outside the bounds stops the engine at startup.
     */
    public void setMaxArchiveSize(long maxArchiveSize) {
        this.maxArchiveSize = maxArchiveSize;
    }

    /**
     * Validates the configuration; called by {@code preInit} and usable for fail-fast startup checks.
     *
     * @return the validated, immutable settings
     * @throws IllegalArgumentException naming the offending property
     */
    public Settings validate() {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("History Archive S3: bucket is required");
        }
        checkUri("endpoint", endpoint);
        checkTransport("endpoint", endpoint, allowInsecureHttp);
        if ((accessKey == null || accessKey.isBlank()) != (secretKey == null || secretKey.isBlank())) {
            throw new IllegalArgumentException("History Archive S3: access-key and secret-key must be set together");
        }
        if (sessionToken != null && !sessionToken.isBlank() && (accessKey == null || accessKey.isBlank())) {
            throw new IllegalArgumentException("History Archive S3: session-token requires access-key and secret-key");
        }
        Compression parsedCompression = compression(compression);
        Set<ArchivePart> parsedParts = parts(parts);
        if (instancesPerJob < 1) {
            throw new IllegalArgumentException(
                    "History Archive S3: instances-per-job must be at least 1, was " + instancesPerJob);
        }
        if (jobsPerSeed < 0) {
            throw new IllegalArgumentException(
                    "History Archive S3: jobs-per-seed must not be negative, was " + jobsPerSeed);
        }
        if (incidentMessageLimit < 1 || incidentMessageLimit > CleanupReports.MAX_INCIDENT_MESSAGE_LIMIT) {
            throw new IllegalArgumentException("History Archive S3: incident-message-limit must be between 1 and "
                    + CleanupReports.MAX_INCIDENT_MESSAGE_LIMIT + ", was " + incidentMessageLimit
                    + ": the engine stores an incident message in ACT_RU_INCIDENT.INCIDENT_MSG_, 2000 characters on"
                    + " Oracle and 4000 on the other databases; no supported database stores more");
        }
        if (maxArchiveSize < 1 || maxArchiveSize > MAX_ARCHIVE_SIZE_UPPER_BOUND) {
            throw new IllegalArgumentException(
                    "History Archive S3: max-archive-size must be a number of bytes between 1 and "
                            + MAX_ARCHIVE_SIZE_UPPER_BOUND + " (the default is " + DEFAULT_MAX_ARCHIVE_SIZE
                            + "), was " + maxArchiveSize + ": an archive is held in memory as one byte array");
        }
        if (sweepMaxInstances < 1) {
            throw new IllegalArgumentException(
                    "History Archive S3: sweep-max-instances must be at least 1, was " + sweepMaxInstances);
        }
        Duration interval =
                sweepInterval == null || sweepInterval.isBlank() ? null : positive("sweep-interval", sweepInterval);
        Duration minAge = nonNegative("sweep-min-age", sweepMinAge);
        Instant startFrom;
        try {
            startFrom = Instant.parse(sweepStartFrom);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException(
                    "History Archive S3: sweep-start-from must be an ISO 8601 instant such as 2026-01-01T00:00:00Z, was '"
                            + sweepStartFrom + "'",
                    e);
        }
        String batchTtl = blankToNull(batchHistoryTimeToLive);
        if (batchTtl != null) {
            engineTimeToLive("batch-history-time-to-live", batchTtl);
        }
        String normalizedPrefix =
                prefix == null || prefix.isBlank() ? "" : prefix.endsWith("/") ? prefix : prefix + "/";
        if (normalizedPrefix.startsWith("/")) {
            throw new IllegalArgumentException(
                    "History Archive S3: prefix must not start with '/', was '" + prefix + "'");
        }
        return new Settings(
                bucket.trim(),
                normalizedPrefix,
                blankToNull(endpoint),
                blankToNull(region),
                blankToNull(accessKey),
                blankToNull(secretKey),
                blankToNull(sessionToken),
                pathStyleAccess,
                positive("connect-timeout", connectTimeout),
                positive("socket-timeout", socketTimeout),
                parsedCompression,
                parsedParts,
                overwrite,
                verifyBucketOnStart,
                instancesPerJob,
                jobsPerSeed,
                interval,
                minAge,
                startFrom,
                sweepMaxInstances,
                list("sweep-process-definition-keys", sweepProcessDefinitionKeys),
                list("sweep-tenant-ids", sweepTenantIds),
                batchTtl,
                incidentMessageLimit,
                maxArchiveSize);
    }

    // ---- engine lifecycle --------------------------------------------------------------------

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (store != null) {
            throw new IllegalStateException(
                    "A HistoryArchiveS3Plugin instance serves one engine; create one per engine");
        }
        Settings validated = validate();
        ArchiveStore newStore = new ArchiveStore(validated);
        Archiver newArchiver = new Archiver(validated, newStore);
        ArchiveBatchJobHandler newBatchHandler = new ArchiveBatchJobHandler(validated, newArchiver);
        Sweeper newSweeper = new Sweeper(validated, new ArchiveBatches(newBatchHandler, validated));
        this.settings = validated;
        this.store = newStore;
        this.archiver = newArchiver;
        this.batchHandler = newBatchHandler;
        this.sweeper = newSweeper;
        this.sweepHandler = new SweepJobHandler(validated, newSweeper);

        // the engine's default lists may be immutable: always register through copies
        List<BatchJobHandler<?>> batchHandlers = new ArrayList<>();
        if (configuration.getCustomBatchJobHandlers() != null) {
            batchHandlers.addAll(configuration.getCustomBatchJobHandlers());
        }
        batchHandlers.add(batchHandler);
        configuration.setCustomBatchJobHandlers(batchHandlers);
        List<JobHandler<?>> jobHandlers = new ArrayList<>();
        if (configuration.getCustomJobHandlers() != null) {
            jobHandlers.addAll(configuration.getCustomJobHandlers());
        }
        jobHandlers.add(sweepHandler);
        configuration.setCustomJobHandlers(jobHandlers);

        if (validated.batchHistoryTimeToLive() != null) {
            Map<String, String> cleanup = new HashMap<>();
            if (configuration.getBatchOperationsForHistoryCleanup() != null) {
                cleanup.putAll(configuration.getBatchOperationsForHistoryCleanup());
            }
            cleanup.put(ArchiveBatchJobHandler.TYPE, validated.batchHistoryTimeToLive());
            configuration.setBatchOperationsForHistoryCleanup(cleanup);
        }

        List<org.operaton.bpm.engine.impl.incident.IncidentHandler> incidentHandlers = new ArrayList<>();
        if (configuration.getCustomIncidentHandlers() != null) {
            incidentHandlers.addAll(configuration.getCustomIncidentHandlers());
        }
        incidentHandlers.add(CleanupReports.handler());
        configuration.setCustomIncidentHandlers(incidentHandlers);

        List<CommandInterceptor> interceptors = configuration.getCustomPreCommandInterceptorsTxRequired();
        List<CommandInterceptor> withClose = interceptors == null ? new ArrayList<>() : new ArrayList<>(interceptors);
        withClose.add(new CloseOnEngineShutdownInterceptor(this::close));
        configuration.setCustomPreCommandInterceptorsTxRequired(withClose);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (configuration.getBatchHandlers().get(ArchiveBatchJobHandler.TYPE) != batchHandler) {
            throw new IllegalStateException("The batch type '" + ArchiveBatchJobHandler.TYPE
                    + "' is registered with another handler; batch types must be unique in an engine");
        }
        if (configuration.getJobHandlers().get(SweepJobHandler.TYPE) != sweepHandler) {
            throw new IllegalStateException("The job handler type '" + SweepJobHandler.TYPE
                    + "' is used by another job handler; job handler types must be unique in an engine");
        }
        String historyLevel = configuration.getHistoryLevel().getName();
        if ("none".equals(historyLevel)) {
            throw new IllegalStateException(
                    "History Archive S3 archives the engine's history, but the history level is 'none'; set it to 'full' (or 'audit' for less detail)");
        }
        if ("activity".equals(historyLevel)) {
            LOG.warn(
                    "The history level is 'activity': variable instances, incidents, decisions, user operations, job and external task logs are not recorded and are archived empty");
        } else if ("audit".equals(historyLevel)) {
            LOG.warn(
                    "The history level is 'audit': incidents, decisions, user operations, job and external task logs are not recorded and are archived empty");
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (settings.verifyBucketOnStart()) {
            store.verifyBucket();
        }
        this.archive = new HistoryArchive(processEngine, settings, store, archiver, sweeper);
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration();
        checkSweepAgainstHistoryCleanup(configuration);
        if (settings.sweepInterval() != null) {
            try {
                configuration.getCommandExecutorTxRequired().execute(sweepHandler::ensureScheduled);
            } catch (ProcessEngineException first) {
                // two nodes starting at once: the loser of the race fails here; the winner's timer is then visible
                boolean scheduled = configuration.getCommandExecutorTxRequired().execute(sweepHandler::exists);
                if (!scheduled) {
                    throw new IllegalStateException(
                            "Cannot schedule the archive sweep, and no sweep timer exists", first);
                }
                LOG.debug("Another node scheduled the archive sweep: {}", first.toString());
            }
        }
    }

    /**
     * Fails the engine start for a scheduled sweep with the {@code endTimeBased} cleanup strategy, warns
     * when the sweep cadence is long for the smallest history time to live, and reports at ERROR when the
     * last sweep left instances whose removal time has passed.
     */
    private void checkSweepAgainstHistoryCleanup(ProcessEngineConfigurationImpl configuration) {
        CommandExecutor executor = configuration.getCommandExecutorTxRequired();
        if (settings.sweepInterval() != null) {
            if (CleanupHorizon.isEndTimeBased(configuration)) {
                throw new IllegalStateException("History Archive S3: " + CleanupHorizon.endTimeBasedRefusal());
            }
            executor.execute(commandContext -> {
                sweeper.warnAboutShortTimeToLives(commandContext);
                return null;
            });
        }
        executor.execute(commandContext -> {
            sweeper.reportAtStart(commandContext);
            return null;
        });
    }

    /**
     * The archive of the running engine.
     *
     * @return the {@link HistoryArchive}
     * @throws IllegalStateException before the engine is built
     */
    public HistoryArchive getArchive() {
        HistoryArchive result = archive;
        if (result == null) {
            throw new IllegalStateException(
                    "The engine is not built yet; the archive is available once the plugin's postProcessEngineBuild ran");
        }
        return result;
    }

    /** The validated settings; available after {@code preInit}. */
    public Settings getSettings() {
        Settings result = settings;
        if (result == null) {
            throw new IllegalStateException("The plugin is not initialised yet (preInit has not run)");
        }
        return result;
    }

    /** Releases the S3 client; called when the engine shuts down, safe to call twice. */
    @Override
    public void close() {
        ArchiveStore current = store;
        if (current != null) {
            current.close();
        }
    }

    // ---- helpers -----------------------------------------------------------------------------

    private static Duration positive(String property, String value) {
        Duration duration = duration(property, value);
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(
                    "History Archive S3: " + property + " must be a positive duration, was '" + value + "'");
        }
        return duration;
    }

    private static Duration nonNegative(String property, String value) {
        Duration duration = duration(property, value);
        if (duration.isNegative()) {
            throw new IllegalArgumentException(
                    "History Archive S3: " + property + " must not be negative, was '" + value + "'");
        }
        return duration;
    }

    private static Duration duration(String property, String value) {
        try {
            return Duration.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException(
                    "History Archive S3: " + property + " must be an ISO 8601 duration such as PT15M, was '" + value
                            + "'",
                    e);
        }
    }

    private static void engineTimeToLive(String property, String value) {
        try {
            // the engine's own parser: P<n>D or a plain number of days, nothing else
            ParseUtil.parseHistoryTimeToLive(value);
        } catch (ProcessEngineException e) {
            throw new IllegalArgumentException(
                    "History Archive S3: " + property + " must be a number of days as P<n>D (e.g. P30D) or <n>"
                            + " (e.g. 30), as the engine requires, was '" + value + "'",
                    e);
        }
    }

    private static Compression compression(String value) {
        String name = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        try {
            return Compression.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "History Archive S3: compression must be one of " + Arrays.toString(Compression.values())
                            + ", was '" + value + "'",
                    e);
        }
    }

    private static Set<ArchivePart> parts(String value) {
        List<String> names = list("parts", value).stream().toList();
        if (names.isEmpty()) {
            throw new IllegalArgumentException(
                    "History Archive S3: parts must name at least one of " + Arrays.toString(ArchivePart.values())
                            + " (the process instance is always archived), was '" + value + "'");
        }
        EnumSet<ArchivePart> result = EnumSet.noneOf(ArchivePart.class);
        for (String name : names) {
            try {
                result.add(ArchivePart.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "History Archive S3: parts names an unknown part '" + name + "'; known parts are "
                                + Arrays.toString(ArchivePart.values()),
                        e);
            }
        }
        return Set.copyOf(result);
    }

    /** A comma-separated list: unset or blank is empty; an empty element is an error. */
    private static Set<String> list(String property, String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String element : value.split(",", -1)) {
            String trimmed = element.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException(
                        "History Archive S3: " + property + " has an empty element, was '" + value + "'");
            }
            result.add(trimmed);
        }
        return Collections.unmodifiableSet(result);
    }

    private static void checkUri(String property, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        try {
            URI uri = URI.create(value.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException("scheme and host are required");
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("History Archive S3: " + property + " is not a valid URL: " + value, e);
        }
    }

    /** Only http and https; plain http only to a loopback host unless {@code allow-insecure-http} is set (a warning). */
    static void checkTransport(String property, String value, boolean allowInsecureHttp) {
        if (value == null || value.isBlank()) {
            return;
        }
        URI uri = URI.create(value.trim());
        String scheme = uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new IllegalArgumentException("History Archive S3: " + property
                    + " must use http or https, was scheme '" + uri.getScheme() + "'");
        }
        if (scheme.equals("https") || isLoopback(uri.getHost())) {
            return;
        }
        if (!allowInsecureHttp) {
            throw new IllegalArgumentException("History Archive S3: " + property + " (host " + uri.getHost() + ")"
                    + " uses plain http for a host that is not a loopback address; use https or set"
                    + " allow-insecure-http (credentials and signed requests would travel in clear text)");
        }
        LOG.warn(
                "History Archive S3: {} uses plain http to a non-loopback host ({}): allow-insecure-http is set, so"
                        + " credentials and signed requests travel in clear text",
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

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
