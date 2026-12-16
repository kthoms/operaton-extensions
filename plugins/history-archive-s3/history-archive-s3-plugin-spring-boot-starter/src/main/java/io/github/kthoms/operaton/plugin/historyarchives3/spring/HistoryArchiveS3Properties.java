/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.spring;

import io.github.kthoms.operaton.plugin.historyarchives3.ArchivePart;
import io.github.kthoms.operaton.plugin.historyarchives3.Compression;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveS3Plugin;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties {@code operaton.extensions.plugin.history-archive-s3.*}; mapped one to one onto the plugin. */
@ConfigurationProperties("operaton.extensions.plugin.history-archive-s3")
public class HistoryArchiveS3Properties {

    /** Whether the plugin is registered. */
    private boolean enabled = true;
    /** The bucket the archives are written to; required, and it must exist. */
    private String bucket;
    /** Key prefix of all archives. */
    private String prefix = "history/";
    /** Endpoint override for S3-compatible services (MinIO, Ceph, LocalStack); unset for AWS S3. */
    private String endpoint;
    /** Allows an http:// endpoint for a non-loopback host (SEC-3); logs a warning at startup. Off by default. */
    private boolean allowInsecureHttp;
    /** AWS region; defaults to us-east-1 with an endpoint override, else the AWS provider chain. */
    private String region;
    /** Static access key; unset: the AWS default credentials provider chain. */
    private String accessKey;
    /** Static secret key; never logged. */
    private String secretKey;
    /** Static session token for temporary credentials. */
    private String sessionToken;
    /** Path-style addressing; default true with an endpoint override, else virtual-host style. */
    private Boolean pathStyleAccess;
    /** Connect timeout. */
    private Duration connectTimeout = Duration.ofSeconds(10);
    /** Socket timeout. */
    private Duration socketTimeout = Duration.ofSeconds(60);
    /** How documents are stored; readers accept both. */
    private Compression compression = Compression.GZIP;
    /** The parts of the history a document contains besides the process instance; default all; at least one. */
    private Set<ArchivePart> parts = EnumSet.allOf(ArchivePart.class);
    /** Replace an existing document of the same process instance. */
    private boolean overwrite;
    /** Check at engine start that the bucket is reachable. */
    private boolean verifyBucketOnStart = true;
    /** Process instances one batch execution job archives. */
    private int instancesPerJob = 25;
    /** Batch execution jobs one seed job creates; 0: the engine's batch-jobs-per-seed. */
    private int jobsPerSeed;
    /** Interval of the scheduled sweep; unset: no schedule. With the min age at most half the smallest history time to live. */
    private Duration sweepInterval;
    /** A sweep only takes instances that finished at least this long ago. */
    private Duration sweepMinAge = Duration.ofMinutes(5);
    /** The first sweep takes instances that finished at or after this instant; default: all. */
    private Instant sweepStartFrom = Instant.EPOCH;
    /**
     * The longest message of a cleanup-report incident (1 to 4000). Default 2000, the engine's incident message column
     * on Oracle; 4000 fits the other databases.
     */
    private int incidentMessageLimit = HistoryArchiveS3Plugin.DEFAULT_INCIDENT_MESSAGE_LIMIT;
    /**
     * The most one archive may hold: a number of bytes or a size such as {@code 64MB}. Default 64 MiB; 1 byte to
     * {@code Integer.MAX_VALUE - 9} bytes. It bounds the archive document before compression (on write) and after
     * decompression (on read), and the stored object. An archive over the limit is not written (the instance's history
     * stays in the database and the archive job fails) and an object over it is not read.
     */
    private DataSize maxArchiveSize = DataSize.ofBytes(HistoryArchiveS3Plugin.DEFAULT_MAX_ARCHIVE_SIZE);
    /** The most instances one sweep puts into one batch. */
    private int sweepMaxInstances = 10_000;
    /** A sweep only takes instances of these process definition keys; default all. */
    private List<String> sweepProcessDefinitionKeys = new ArrayList<>();
    /** A sweep only takes instances of these tenant ids; default all. */
    private List<String> sweepTenantIds = new ArrayList<>();
    /** How long the history of finished archive batches is kept: {@code P<n>D} (for example {@code P30D}) or a number of days; unset: the engine default. */
    private String batchHistoryTimeToLive;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public String getPrefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = sessionToken;
    }

    public Boolean getPathStyleAccess() {
        return pathStyleAccess;
    }

    public void setPathStyleAccess(Boolean pathStyleAccess) {
        this.pathStyleAccess = pathStyleAccess;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getSocketTimeout() {
        return socketTimeout;
    }

    public void setSocketTimeout(Duration socketTimeout) {
        this.socketTimeout = socketTimeout;
    }

    public Compression getCompression() {
        return compression;
    }

    public void setCompression(Compression compression) {
        this.compression = compression;
    }

    public Set<ArchivePart> getParts() {
        return parts;
    }

    public void setParts(Set<ArchivePart> parts) {
        this.parts = parts;
    }

    public boolean isOverwrite() {
        return overwrite;
    }

    public void setOverwrite(boolean overwrite) {
        this.overwrite = overwrite;
    }

    public boolean isVerifyBucketOnStart() {
        return verifyBucketOnStart;
    }

    public void setVerifyBucketOnStart(boolean verifyBucketOnStart) {
        this.verifyBucketOnStart = verifyBucketOnStart;
    }

    public int getInstancesPerJob() {
        return instancesPerJob;
    }

    public void setInstancesPerJob(int instancesPerJob) {
        this.instancesPerJob = instancesPerJob;
    }

    public int getJobsPerSeed() {
        return jobsPerSeed;
    }

    public void setJobsPerSeed(int jobsPerSeed) {
        this.jobsPerSeed = jobsPerSeed;
    }

    public Duration getSweepInterval() {
        return sweepInterval;
    }

    public void setSweepInterval(Duration sweepInterval) {
        this.sweepInterval = sweepInterval;
    }

    public Duration getSweepMinAge() {
        return sweepMinAge;
    }

    public void setSweepMinAge(Duration sweepMinAge) {
        this.sweepMinAge = sweepMinAge;
    }

    public Instant getSweepStartFrom() {
        return sweepStartFrom;
    }

    public void setSweepStartFrom(Instant sweepStartFrom) {
        this.sweepStartFrom = sweepStartFrom;
    }

    public int getSweepMaxInstances() {
        return sweepMaxInstances;
    }

    public void setSweepMaxInstances(int sweepMaxInstances) {
        this.sweepMaxInstances = sweepMaxInstances;
    }

    public List<String> getSweepProcessDefinitionKeys() {
        return sweepProcessDefinitionKeys;
    }

    public void setSweepProcessDefinitionKeys(List<String> sweepProcessDefinitionKeys) {
        this.sweepProcessDefinitionKeys = sweepProcessDefinitionKeys;
    }

    public List<String> getSweepTenantIds() {
        return sweepTenantIds;
    }

    public void setSweepTenantIds(List<String> sweepTenantIds) {
        this.sweepTenantIds = sweepTenantIds;
    }

    public int getIncidentMessageLimit() {
        return incidentMessageLimit;
    }

    public void setIncidentMessageLimit(int incidentMessageLimit) {
        this.incidentMessageLimit = incidentMessageLimit;
    }

    public DataSize getMaxArchiveSize() {
        return maxArchiveSize;
    }

    public void setMaxArchiveSize(DataSize maxArchiveSize) {
        this.maxArchiveSize = maxArchiveSize;
    }

    public String getBatchHistoryTimeToLive() {
        return batchHistoryTimeToLive;
    }

    public void setBatchHistoryTimeToLive(String batchHistoryTimeToLive) {
        this.batchHistoryTimeToLive = batchHistoryTimeToLive;
    }
}
