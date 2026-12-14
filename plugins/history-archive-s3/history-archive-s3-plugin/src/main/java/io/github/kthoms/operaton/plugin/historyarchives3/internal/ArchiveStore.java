/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import io.github.kthoms.operaton.plugin.historyarchives3.ArchiveNotFoundException;
import io.github.kthoms.operaton.plugin.historyarchives3.Compression;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * The S3 side of the archive: one bucket, one key per process instance and compression
 * ({@code <prefix><processInstanceId>.json} or {@code .json.gz}). Wraps the AWS SDK v2 client.
 *
 * <p>Thread-safe: the SDK client is, and this class holds no other mutable state. Every failure is
 * thrown as {@link HistoryArchiveException} naming the operation, bucket and key.
 */
public final class ArchiveStore implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ArchiveStore.class);
    private static final String DEFAULT_REGION = "us-east-1";
    private static final String NO_SUCH_BUCKET = "NoSuchBucket";

    /** Metadata key holding the SHA-256 (hex) of the stored bytes. */
    public static final String SHA256_METADATA = "sha256";

    /** An object found in the bucket. */
    public record StoredObject(String key, long sizeBytes, Map<String, String> metadata) {}

    /** The bytes and metadata of a stored object. */
    public record Download(String key, byte[] bytes, Map<String, String> metadata) {}

    private final Settings settings;
    private final S3Client client;

    public ArchiveStore(Settings settings) {
        this.settings = settings;
        S3Configuration s3Configuration = S3Configuration.builder()
                .pathStyleAccessEnabled(
                        settings.pathStyleAccess() != null ? settings.pathStyleAccess() : settings.endpoint() != null)
                .build();
        var builder = S3Client.builder()
                .credentialsProvider(credentialsOf(settings))
                .serviceConfiguration(s3Configuration)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClientBuilder(ApacheHttpClient.builder()
                        .connectionTimeout(settings.connectTimeout())
                        .socketTimeout(settings.socketTimeout()));
        String regionName =
                settings.region() != null ? settings.region() : settings.endpoint() != null ? DEFAULT_REGION : null;
        if (regionName != null) {
            builder.region(Region.of(regionName));
        }
        if (settings.endpoint() != null) {
            builder.endpointOverride(URI.create(settings.endpoint()));
        }
        try {
            this.client = builder.build();
        } catch (SdkException e) {
            throw new HistoryArchiveException(
                    "Cannot create the S3 client for bucket " + settings.bucket()
                            + " (set region, or endpoint for an S3-compatible service): " + e.getMessage(),
                    e);
        }
    }

    /** The bucket. */
    public String bucket() {
        return settings.bucket();
    }

    /** The key of the document of a process instance with the given compression. */
    public String key(String processInstanceId, Compression compression) {
        return settings.prefix() + processInstanceId + compression.suffix();
    }

    /**
     * Checks that the bucket exists and the credentials may access it.
     *
     * @throws HistoryArchiveException if it does not exist or is not accessible
     */
    public void verifyBucket() {
        try {
            client.headBucket(b -> b.bucket(settings.bucket()));
        } catch (SdkException e) {
            throw failure("access bucket", "", e);
        }
    }

    /**
     * Finds the object under the key, if any. A {@code HEAD} request carries no error body, so a 404 for
     * a missing bucket looks like one for a missing key: callers that report absence confirm the bucket
     * with {@link #verifyBucket()}.
     */
    public Optional<StoredObject> find(String key) {
        try {
            HeadObjectResponse head = client.headObject(HeadObjectRequest.builder()
                    .bucket(settings.bucket())
                    .key(key)
                    .build());
            return Optional.of(new StoredObject(key, head.contentLength(), head.metadata()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw failure("look up", key, e);
        } catch (SdkException e) {
            throw failure("look up", key, e);
        }
    }

    /** Writes the object, replacing an existing one. */
    public void put(String key, byte[] bytes, String contentType, Map<String, String> metadata) {
        try {
            client.putObject(
                    PutObjectRequest.builder()
                            .bucket(settings.bucket())
                            .key(key)
                            .contentType(contentType)
                            .metadata(metadata)
                            .build(),
                    RequestBody.fromBytes(bytes));
            LOG.debug("Stored {} bytes at s3://{}/{}", bytes.length, settings.bucket(), key);
        } catch (SdkException e) {
            throw failure("write", key, e);
        }
    }

    /**
     * Reads the object.
     *
     * @throws ArchiveNotFoundException if the key does not exist
     */
    public Download get(String processInstanceId, String key) {
        try {
            var response = client.getObject(GetObjectRequest.builder()
                    .bucket(settings.bucket())
                    .key(key)
                    .build());
            try (response) {
                long limit = settings.maxArchiveSize();
                Long declared = response.response().contentLength();
                if (declared != null && declared > limit) {
                    throw tooLarge(processInstanceId, key, declared, limit);
                }
                // do not trust the header alone: read one byte more than the limit to tell
                byte[] bytes = response.readNBytes((int) limit + 1);
                if (bytes.length > limit) {
                    throw tooLarge(processInstanceId, key, null, limit);
                }
                return new Download(key, bytes, response.response().metadata());
            }
        } catch (NoSuchBucketException e) {
            throw failure("read", key, e);
        } catch (NoSuchKeyException e) {
            throw notFound(processInstanceId, key);
        } catch (S3Exception e) {
            // S3-compatible stores may answer a missing key with a bare 404 (no NoSuchKey code), as HEAD does
            if (e.statusCode() == 404 && !NO_SUCH_BUCKET.equals(errorCode(e))) {
                throw notFound(processInstanceId, key);
            }
            throw failure("read", key, e);
        } catch (SdkException | IOException e) {
            throw failure("read", key, e);
        }
    }

    @Override
    public void close() {
        client.close();
    }

    private HistoryArchiveException tooLarge(String processInstanceId, String key, Long size, long limit) {
        return new HistoryArchiveException("Cannot read s3://" + settings.bucket() + "/" + key + " of process instance "
                + processInstanceId + ": the object is "
                + (size != null ? size + " bytes" : "more than " + limit + " bytes")
                + ", over the limit of " + limit + " bytes (max-archive-size)");
    }

    private ArchiveNotFoundException notFound(String processInstanceId, String key) {
        return new ArchiveNotFoundException(
                processInstanceId, "Object s3://" + settings.bucket() + "/" + key + " does not exist");
    }

    private static String errorCode(S3Exception e) {
        return e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : null;
    }

    private HistoryArchiveException failure(String operation, String key, Exception cause) {
        String detail;
        if (cause instanceof NoSuchBucketException s3) {
            detail = NO_SUCH_BUCKET + " (HTTP " + s3.statusCode() + "): the bucket does not exist";
        } else if (cause instanceof S3Exception s3) {
            detail = errorCode(s3) + " (HTTP " + s3.statusCode() + ")";
        } else {
            detail = cause.getClass().getSimpleName();
        }
        return new HistoryArchiveException(
                "Cannot " + operation + " s3://" + settings.bucket() + "/" + key + ": " + detail + ": "
                        + cause.getMessage(),
                cause);
    }

    private static AwsCredentialsProvider credentialsOf(Settings settings) {
        if (settings.accessKey() != null) {
            return StaticCredentialsProvider.create(
                    settings.sessionToken() != null
                            ? AwsSessionCredentials.create(
                                    settings.accessKey(), settings.secretKey(), settings.sessionToken())
                            : AwsBasicCredentials.create(settings.accessKey(), settings.secretKey()));
        }
        return DefaultCredentialsProvider.builder().build();
    }
}
