/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Result types of {@link GcsStore} operations. */
public final class GcsResults {

    private GcsResults() {}

    /** Result of an upload. {@code generation} identifies the stored object version. */
    public record PutResult(String bucket, String key, String etag, String generation, Instant lastModified) {}

    /** A downloaded object; {@code content} is never larger than the configured limit. */
    public record GetResult(
            String bucket,
            String key,
            byte[] content,
            String contentType,
            long contentLength,
            String etag,
            String generation,
            Instant lastModified,
            Map<String, String> metadata) {}

    /** One entry of a listing. */
    public record ObjectSummary(
            String key, Long size, String etag, Instant lastModified, String contentType, String storageClass) {}

    /** Result of a listing; {@code nextContinuationToken} is set when {@code truncated}. */
    public record ListResult(
            String bucket,
            String prefix,
            List<ObjectSummary> objects,
            List<String> commonPrefixes,
            boolean truncated,
            String nextContinuationToken) {}

    /** Result of a copy or move; {@code key} is the target key. */
    public record CopyResult(
            String sourceBucket,
            String sourceKey,
            String bucket,
            String key,
            String etag,
            String generation,
            boolean moved) {}

    /**
     * Result of a delete; {@code deleted} is {@code false} when the object did not exist. {@code bucketVerified} is
     * {@code false} only when nothing was deleted and the credentials could not tell whether the bucket exists.
     */
    public record DeleteResult(String bucket, String key, String generation, boolean deleted, boolean bucketVerified) {}

    /**
     * A V4 signed URL; {@code method} is {@code GET} or {@code PUT}. {@code requiredHeaders} are the request headers
     * the holder of the URL has to send (a PUT created with a content type needs {@code Content-Type}).
     * {@code signedBy} is the service account that signed the URL.
     */
    public record SignedUrlResult(
            String bucket,
            String key,
            String method,
            String url,
            Instant expiresAt,
            Map<String, String> requiredHeaders,
            String signedBy) {}
}
