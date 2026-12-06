/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Result types of {@link AzureBlobStore} operations. */
public final class AzureBlobResults {

    private AzureBlobResults() {}

    /** Result of an upload. {@code versionId} is {@code null} when blob versioning is off. */
    public record PutResult(String container, String key, String etag, String versionId, Instant lastModified) {}

    /** A downloaded blob; {@code content} is never larger than the configured limit. */
    public record GetResult(
            String container,
            String key,
            byte[] content,
            String contentType,
            long contentLength,
            String etag,
            String versionId,
            Instant lastModified,
            Map<String, String> metadata) {}

    /** One entry of a listing. */
    public record BlobSummary(
            String key, long size, String etag, Instant lastModified, String contentType, String accessTier) {}

    /** Result of a listing; {@code nextContinuationToken} is set when {@code truncated}. */
    public record ListResult(
            String container,
            String prefix,
            List<BlobSummary> blobs,
            List<String> commonPrefixes,
            boolean truncated,
            String nextContinuationToken) {}

    /** Result of a copy or move; {@code key} is the target key. */
    public record CopyResult(
            String sourceContainer,
            String sourceKey,
            String container,
            String key,
            String etag,
            String versionId,
            boolean moved) {}

    /** Result of a delete; {@code deleted} is {@code false} when the blob did not exist. */
    public record DeleteResult(String container, String key, String versionId, boolean deleted) {}

    /**
     * A SAS URL; {@code method} is {@code GET} or {@code PUT}. {@code requiredHeaders} are the
     * request headers the holder of the URL has to send (a PUT needs {@code x-ms-blob-type}).
     * {@code userDelegation} tells whether the SAS was signed with a user delegation key (Azure
     * identity) instead of the account key.
     */
    public record SasResult(
            String container,
            String key,
            String method,
            String url,
            Instant expiresAt,
            Map<String, String> requiredHeaders,
            boolean userDelegation) {}
}
