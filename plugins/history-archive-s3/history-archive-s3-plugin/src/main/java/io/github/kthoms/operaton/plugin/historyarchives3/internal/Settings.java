/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import io.github.kthoms.operaton.plugin.historyarchives3.ArchivePart;
import io.github.kthoms.operaton.plugin.historyarchives3.Compression;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/**
 * The validated configuration of one plugin instance. Immutable. The credentials never appear in
 * {@link #toString()}.
 *
 * @param bucket the bucket
 * @param prefix the key prefix, empty or ending in a slash
 * @param endpoint endpoint override for S3-compatible services, or {@code null}
 * @param region the region, or {@code null} for the AWS chain (a default applies with an endpoint)
 * @param accessKey static access key, or {@code null} for the AWS provider chain
 * @param secretKey static secret key, or {@code null}
 * @param sessionToken static session token, or {@code null}
 * @param pathStyleAccess path-style addressing, or {@code null} for the default
 * @param connectTimeout connect timeout
 * @param socketTimeout socket timeout
 * @param compression how documents are stored
 * @param parts the parts of the history a document contains
 * @param overwrite whether an existing document is replaced
 * @param verifyBucketOnStart whether engine startup checks that the bucket is reachable
 * @param instancesPerJob process instances one batch execution job archives
 * @param jobsPerSeed batch execution jobs one seed job creates, or {@code 0} for the engine setting
 * @param sweepInterval interval of the scheduled sweep, or {@code null} for no schedule
 * @param sweepMinAge a sweep only takes instances that finished at least this long ago
 * @param sweepStartFrom the first sweep takes instances that finished at or after this instant
 * @param sweepMaxInstances the most instances one sweep puts into one batch
 * @param sweepProcessDefinitionKeys a sweep only takes these process definition keys; empty means all
 * @param sweepTenantIds a sweep only takes these tenants; empty means all
 * @param batchHistoryTimeToLive time to live of the history of finished archive batches in the engine's format
 *     ({@code P<n>D} or a number of days), or {@code null}
 * @param incidentMessageLimit the longest message of a cleanup-report incident, 1 to 4000
 * @param maxArchiveSize the most bytes of one archive, written or read: of the document before compression and
 *     after decompression, and of the stored object
 */
public record Settings(
        String bucket,
        String prefix,
        String endpoint,
        String region,
        String accessKey,
        String secretKey,
        String sessionToken,
        Boolean pathStyleAccess,
        Duration connectTimeout,
        Duration socketTimeout,
        Compression compression,
        Set<ArchivePart> parts,
        boolean overwrite,
        boolean verifyBucketOnStart,
        int instancesPerJob,
        int jobsPerSeed,
        Duration sweepInterval,
        Duration sweepMinAge,
        Instant sweepStartFrom,
        int sweepMaxInstances,
        Set<String> sweepProcessDefinitionKeys,
        Set<String> sweepTenantIds,
        String batchHistoryTimeToLive,
        int incidentMessageLimit,
        long maxArchiveSize) {

    @Override
    public String toString() {
        return "Settings[bucket=" + bucket + ", prefix=" + prefix + ", endpoint=" + endpoint + ", region=" + region
                + ", credentials=" + (accessKey != null ? "static" : "provider-chain") + ", compression=" + compression
                + ", parts=" + parts + ", sweepInterval=" + sweepInterval + "]";
    }
}
