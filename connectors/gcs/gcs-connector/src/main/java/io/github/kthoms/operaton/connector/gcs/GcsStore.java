/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import com.google.api.gax.paging.Page;
import com.google.api.gax.retrying.RetrySettings;
import com.google.auth.Credentials;
import com.google.auth.ServiceAccountSigner;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.NoCredentials;
import com.google.cloud.ReadChannel;
import com.google.cloud.ServiceOptions;
import com.google.cloud.http.HttpTransportOptions;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Bucket;
import com.google.cloud.storage.CopyWriter;
import com.google.cloud.storage.HttpMethod;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import com.google.cloud.storage.StorageRetryStrategy;
import io.github.kthoms.operaton.connector.gcs.GcsResults.CopyResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.DeleteResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.GetResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.ListResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.ObjectSummary;
import io.github.kthoms.operaton.connector.gcs.GcsResults.PutResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.SignedUrlResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Google Cloud Storage store: the operations of the connector on top of the Google Cloud Storage
 * SDK. Instances are created by {@link GcsStoreRegistry}.
 *
 * <p>Thread-safe: the SDK client is thread-safe and this class holds no other mutable state.
 * Every failure is thrown as {@link GcsConnectorException} (or a subclass) naming the
 * operation, bucket and object; credentials, bearer tokens and signatures never appear in the message.
 */
public final class GcsStore {

    private static final Logger LOG = LoggerFactory.getLogger(GcsStore.class);
    private static final Pattern SECRET = Pattern.compile(
            "(X-Goog-Signature=|X-Goog-Credential=|Signature=|access_token[\"']?\\s*[:=]\\s*[\"']?|Bearer\\s+)"
                    + "[^&;\\s\"']+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIVATE_KEY = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(-----END [A-Z ]*PRIVATE KEY-----|$)", Pattern.DOTALL);
    private static final DateTimeFormatter SIGNING_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final int MAX_MESSAGE = 600;

    private final String name;
    private final GcsStoreConfig config;
    private final Storage storage;
    private final Credentials credentials;
    private final ServiceAccountSigner signer;

    GcsStore(String name, GcsStoreConfig config) {
        this.name = name;
        this.config = config;
        this.credentials = credentialsOf(name, config, "");
        this.signer = signerOf(name, config, credentials);
        RetrySettings retry = ServiceOptions.getDefaultRetrySettings().toBuilder()
                .setMaxAttempts(config.getMaxTries())
                .setInitialRetryDelayDuration(config.getRetryDelay())
                .setRetryDelayMultiplier(2.0)
                .setMaxRetryDelayDuration(max(config.getRetryDelay(), Duration.ofSeconds(32)))
                .setTotalTimeoutDuration(config.getCopyTimeout())
                .build();
        HttpTransportOptions transport = HttpTransportOptions.newBuilder()
                .setConnectTimeout(Math.toIntExact(config.getConnectTimeout().toMillis()))
                .setReadTimeout(Math.toIntExact(config.getSocketTimeout().toMillis()))
                .build();
        StorageOptions.Builder builder = StorageOptions.newBuilder()
                .setCredentials(credentials)
                .setTransportOptions(transport)
                .setRetrySettings(retry)
                // every operation of the connector is safe to repeat (a put replaces, a delete of a missing object
                // is a no-op), so connection errors, 408, 429 and 5xx are retried for all of them
                .setStorageRetryStrategy(StorageRetryStrategy.getUniformStorageRetryStrategy());
        if (config.getProjectId() != null) {
            builder.setProjectId(config.getProjectId());
        }
        if (config.getEndpoint() != null) {
            builder.setHost(config.getEndpoint());
        }
        this.storage = builder.build().getService();
    }

    private static Duration max(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    /** The credentials of the store: key file, key content, none (emulator) or Application Default Credentials. */
    private static Credentials credentialsOf(String storeName, GcsStoreConfig config, String property) {
        try {
            if (config.getCredentialsFile() != null) {
                Path file = Path.of(config.getCredentialsFile());
                try (InputStream in = Files.newInputStream(file)) {
                    return GoogleCredentials.fromStream(in);
                } catch (NoSuchFileException e) {
                    throw new GcsConnectorException("Google Cloud Storage store '" + storeName + "': " + property
                            + "credentials-file " + file + " does not exist");
                }
            }
            if (config.getCredentialsJson() != null) {
                try (InputStream in =
                        new ByteArrayInputStream(config.getCredentialsJson().getBytes(StandardCharsets.UTF_8))) {
                    return GoogleCredentials.fromStream(in);
                }
            }
            if (config.isAnonymous()) {
                return NoCredentials.getInstance();
            }
            return GoogleCredentials.getApplicationDefault();
        } catch (IOException | RuntimeException e) {
            if (e instanceof GcsConnectorException g) {
                throw g;
            }
            // the message of the credentials parser never contains key material, but it is redacted regardless
            throw new GcsConnectorException(
                    redact("Google Cloud Storage store '" + storeName + "': cannot load the " + property
                            + "credentials (" + property + describe(config) + "): " + e.getMessage()),
                    sanitized(e));
        }
    }

    /**
     * The signer of signed URLs: the signing credentials when configured (they must be able to sign, which is
     * checked here), else the store's credentials when they can; {@code null} otherwise (signing then fails when
     * a signed URL is asked for, the other operations work).
     */
    private static ServiceAccountSigner signerOf(String storeName, GcsStoreConfig config, Credentials credentials) {
        if (config.getSigningCredentialsFile() == null && config.getSigningCredentialsJson() == null) {
            return credentials instanceof ServiceAccountSigner signer ? signer : null;
        }
        GcsStoreConfig signing = new GcsStoreConfig();
        signing.setCredentialsFile(config.getSigningCredentialsFile());
        signing.setCredentialsJson(config.getSigningCredentialsJson());
        Credentials loaded = credentialsOf(storeName, signing, "signing-");
        if (loaded instanceof ServiceAccountSigner signer) {
            return signer;
        }
        throw new GcsConnectorException("Google Cloud Storage store '" + storeName
                + "': the signing credentials are not a service account key ("
                + loaded.getClass().getSimpleName()
                + "); only a service account can sign URLs");
    }

    private static String describe(GcsStoreConfig config) {
        return config.getCredentialsFile() != null
                ? "credentials-file"
                : config.getCredentialsJson() != null ? "credentials-json" : "Application Default Credentials";
    }

    /** Releases the SDK client; a failure is thrown, not ignored. */
    void close() {
        try {
            storage.close();
        } catch (Exception e) {
            throw new GcsConnectorException(
                    redact("Cannot close Google Cloud Storage store '" + name + "': " + e.getMessage()), sanitized(e));
        }
    }

    /** The name this store is configured under. */
    public String name() {
        return name;
    }

    /** The store's configuration (read only by convention; never modify it). */
    public GcsStoreConfig config() {
        return config;
    }

    /** Uploads {@code content}, replacing an object of the same name. {@code metadata} may be {@code null}. */
    public PutResult put(String bucket, String key, byte[] content, String contentType, Map<String, String> metadata) {
        String b = bucket(bucket);
        requireKey("put", b, key);
        BlobInfo.Builder info = BlobInfo.newBuilder(BlobId.of(b, key));
        if (contentType != null) {
            info.setContentType(contentType);
        }
        if (metadata != null && !metadata.isEmpty()) {
            info.setMetadata(checkedMetadata(b, key, metadata));
        }
        try {
            Blob blob = storage.create(info.build(), content);
            LOG.debug("Stored {} bytes at {}", content.length, uri(b, key));
            return new PutResult(b, key, blob.getEtag(), generation(blob), instant(blob.getUpdateTimeOffsetDateTime()));
        } catch (RuntimeException e) {
            throw failure("upload to", b, key, e);
        }
    }

    /**
     * Downloads an object into memory. Fails with {@link GcsTooLargeException} when the object is
     * larger than {@code maxBytes} (or the store's limit when {@code maxBytes} is {@code null}).
     * With {@code generation} that version of the object is read.
     */
    public GetResult get(String bucket, String key, String generation, Long maxBytes) {
        String b = bucket(bucket);
        requireKey("get", b, key);
        long limit = maxBytes != null ? maxBytes : config.getMaxDownloadBytes();
        if (limit <= 0 || limit > GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new GcsConnectorException("Cannot download " + uri(b, key)
                    + ": the size limit must be between 1 and " + GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING
                    + " bytes (downloads are held in memory), was " + limit);
        }
        BlobId id = BlobId.of(b, key, parseGeneration(b, key, generation));
        try {
            Blob blob = storage.get(id);
            if (blob == null) {
                throw notFound(b, key, generation, null);
            }
            // a size the service did not report is not guessed: the capped read below decides
            if (blob.getSize() != null && blob.getSize() > limit) {
                throw tooLarge(b, key, blob.getSize(), limit);
            }
            // the generation found is read, so the content and the metadata returned belong together
            byte[] content;
            try (ReadChannel channel = storage.reader(blob.getBlobId())) {
                content = readAtMost(channel, readLength(limit), Instant.now().plus(config.getCopyTimeout()), b, key);
            }
            if (content.length > limit) {
                throw tooLarge(b, key, content.length, limit);
            }
            LOG.debug("Fetched {} bytes from {}", content.length, uri(b, key));
            return new GetResult(
                    b,
                    key,
                    content,
                    blob.getContentType(),
                    content.length,
                    blob.getEtag(),
                    generation(blob),
                    instant(blob.getUpdateTimeOffsetDateTime()),
                    blob.getMetadata() == null ? Map.of() : Map.copyOf(blob.getMetadata()));
        } catch (GcsConnectorException e) {
            throw e;
        } catch (RuntimeException | IOException e) {
            if (isNotFound(e)) {
                throw notFound(b, key, generation, e);
            }
            throw failure("download from", b, key, e);
        }
    }

    private byte[] readAtMost(ReadChannel channel, int length, Instant deadline, String bucket, String key)
            throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(Math.min(length, 64 * 1024));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int total = 0;
        while (total < length) {
            buffer.clear();
            buffer.limit(Math.min(buffer.capacity(), length - total));
            int read = channel.read(buffer);
            if (read < 0) {
                break;
            }
            if (Instant.now().isAfter(deadline)) {
                throw new GcsConnectorException("Cannot download " + uri(bucket, key)
                        + ": the download did not finish within copy-timeout " + config.getCopyTimeout() + " ("
                        + (total + read) + " bytes read)");
            }
            out.write(buffer.array(), 0, read);
            total += read;
        }
        return out.toByteArray();
    }

    /**
     * How many bytes to read to tell an object within {@code limit} from one above it: the limit plus
     * one. The limit is checked against {@link GcsStoreConfig#MAX_DOWNLOAD_BYTES_CEILING}
     * first, so the sum and the cast to {@code int} cannot overflow (a wrapped value would read
     * nothing and report an empty download as success).
     */
    static int readLength(long limit) {
        if (limit <= 0 || limit > GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new IllegalArgumentException("the size limit must be between 1 and "
                    + GcsStoreConfig.MAX_DOWNLOAD_BYTES_CEILING + ", was " + limit);
        }
        return Math.toIntExact(Math.addExact(limit, 1L));
    }

    /** Lists objects below {@code prefix}; {@code delimiter} groups names into common prefixes. */
    public ListResult list(String bucket, String prefix, Integer maxKeys, String delimiter, String continuationToken) {
        String b = bucket(bucket);
        int max = maxKeys != null ? maxKeys : GcsStoreConfig.MAX_LIST_KEYS;
        if (max < 1 || max > GcsStoreConfig.MAX_LIST_KEYS) {
            throw new GcsConnectorException("Cannot list " + uri(b, prefix == null ? "" : prefix)
                    + ": max-keys must be between 1 and " + GcsStoreConfig.MAX_LIST_KEYS + ", was " + max);
        }
        List<Storage.BlobListOption> options = new ArrayList<>();
        options.add(Storage.BlobListOption.pageSize(max));
        if (prefix != null) {
            options.add(Storage.BlobListOption.prefix(prefix));
        }
        if (delimiter != null) {
            options.add(Storage.BlobListOption.delimiter(delimiter));
        }
        if (continuationToken != null) {
            options.add(Storage.BlobListOption.pageToken(continuationToken));
        }
        try {
            Page<Blob> page = storage.list(b, options.toArray(new Storage.BlobListOption[0]));
            List<ObjectSummary> objects = new ArrayList<>();
            List<String> prefixes = new ArrayList<>();
            for (Blob blob : page.getValues()) {
                if (blob.isDirectory()) {
                    prefixes.add(blob.getName());
                } else {
                    objects.add(new ObjectSummary(
                            blob.getName(),
                            blob.getSize(),
                            blob.getEtag(),
                            instant(blob.getUpdateTimeOffsetDateTime()),
                            blob.getContentType(),
                            blob.getStorageClass() == null
                                    ? null
                                    : blob.getStorageClass().toString()));
                }
            }
            String next = page.getNextPageToken();
            return new ListResult(b, prefix, List.copyOf(objects), List.copyOf(prefixes), next != null, next);
        } catch (RuntimeException e) {
            if (isNotFound(e)) {
                throw new GcsNotFoundException(
                        "Cannot list " + uri(b, prefix == null ? "" : prefix) + ": bucket " + b + " does not exist",
                        sanitized(e));
            }
            throw failure("list", b, prefix == null ? "" : prefix, e);
        }
    }

    /**
     * Deletes an object (or one generation). Deleting a missing object succeeds with {@code deleted=false}, as
     * {@code s3-delete} does; a missing bucket fails. When the credentials may not read bucket metadata (403) the
     * bucket cannot be checked: the result then says {@code bucketVerified=false} and a warning is logged.
     */
    public DeleteResult delete(String bucket, String key, String generation) {
        String b = bucket(bucket);
        requireKey("delete", b, key);
        BlobId id = BlobId.of(b, key, parseGeneration(b, key, generation));
        try {
            boolean deleted = storage.delete(id);
            boolean bucketVerified = deleted || requireBucket(b, key);
            LOG.debug("{} {}", deleted ? "Deleted" : "Found nothing to delete at", uri(b, key));
            return new DeleteResult(b, key, generation, deleted, bucketVerified);
        } catch (GcsConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("delete", b, key, e);
        }
    }

    /**
     * Copies an object server side (rewriting it in as many rounds as the service needs); with {@code move} the
     * source is deleted after the copy succeeded. When {@code contentType} or {@code metadata} is given they
     * replace the source's. The whole call is bounded by the store's {@code copy-timeout}.
     */
    public CopyResult copy(
            String sourceBucket,
            String sourceKey,
            String targetBucket,
            String targetKey,
            String sourceGeneration,
            boolean move,
            String contentType,
            Map<String, String> metadata) {
        String sb = bucket(sourceBucket);
        String tb = targetBucket != null ? targetBucket : sb;
        requireKey("copy", sb, sourceKey);
        requireKey("copy", tb, targetKey);
        if (sb.equals(tb) && sourceKey.equals(targetKey)) {
            throw new GcsConnectorException("Cannot copy " + uri(sb, sourceKey) + " onto itself");
        }
        Map<String, String> newMetadata =
                metadata != null && !metadata.isEmpty() ? checkedMetadata(tb, targetKey, metadata) : null;
        Long requestedGeneration = parseGeneration(sb, sourceKey, sourceGeneration);
        String operation = (move ? "move " : "copy ") + uri(sb, sourceKey) + " to";
        Instant deadline = Instant.now().plus(config.getCopyTimeout());
        Blob copied;
        BlobId source;
        Blob sourceBlob;
        try {
            // the source is read first and the copy (and the delete of a move) pinned to the generation found, so a
            // writer that replaces the source meanwhile is neither copied half nor deleted unseen
            sourceBlob = storage.get(BlobId.of(sb, sourceKey, requestedGeneration));
            if (sourceBlob == null) {
                throw notFound(sb, sourceKey, sourceGeneration, null);
            }
            source = sourceBlob.getBlobId();
            Storage.CopyRequest.Builder request =
                    Storage.CopyRequest.newBuilder().setSource(source);
            if (contentType == null && newMetadata == null) {
                // no destination resource: the service copies Content-Type and custom metadata of the source
                request.setTarget(BlobId.of(tb, targetKey));
            } else {
                // a destination resource replaces the source's metadata as a whole, so what was not given is
                // carried over from the source explicitly
                request.setTarget(BlobInfo.newBuilder(BlobId.of(tb, targetKey))
                        .setContentType(contentType != null ? contentType : sourceBlob.getContentType())
                        .setMetadata(newMetadata != null ? newMetadata : sourceBlob.getMetadata())
                        .build());
            }
            CopyWriter writer = storage.copy(request.build());
            while (!writer.isDone()) {
                if (Instant.now().isAfter(deadline)) {
                    throw new GcsConnectorException("Cannot " + operation + " " + uri(tb, targetKey)
                            + ": the copy did not finish within copy-timeout " + config.getCopyTimeout() + " ("
                            + writer.getTotalBytesCopied() + " of " + writer.getBlobSize() + " bytes copied)");
                }
                writer.copyChunk();
            }
            copied = writer.getResult();
        } catch (GcsConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isNotFound(e)) {
                throw notFound(sb, sourceKey, sourceGeneration, e);
            }
            throw failure(operation, tb, targetKey, e);
        }
        if (move) {
            String moveFailure = "Cannot move " + uri(sb, sourceKey) + " to " + uri(tb, targetKey)
                    + ": the copy succeeded (the target exists, the source is still there) but the source could not"
                    + " be deleted: ";
            boolean deleted;
            try {
                deleted = requestedGeneration != null
                        ? storage.delete(source)
                        : storage.delete(
                                BlobId.of(sb, sourceKey),
                                Storage.BlobSourceOption.generationMatch(source.getGeneration()));
            } catch (RuntimeException e) {
                GcsConnectorException deleteFailure = failure("delete", sb, sourceKey, e);
                throw new GcsConnectorException(
                        moveFailure + deleteFailure.getMessage()
                                + " (HTTP 412 means the source was replaced after the copy)",
                        deleteFailure.getCause());
            }
            if (!deleted) {
                throw new GcsNotFoundException(moveFailure + "generation " + source.getGeneration()
                        + " of the source no longer exists (it was deleted or replaced meanwhile)");
            }
        }
        LOG.debug("{} {} to {}", move ? "Moved" : "Copied", uri(sb, sourceKey), uri(tb, targetKey));
        return new CopyResult(sb, sourceKey, tb, targetKey, copied.getEtag(), generation(copied), move);
    }

    /**
     * Creates a V4 signed URL for {@code method} ({@code GET} or {@code PUT}). Nothing is uploaded or checked,
     * so the object need not exist. For {@code GET}, {@code contentType} overrides the Content-Type of the
     * response and {@code fileName} makes browsers save the download under that name. For {@code PUT},
     * {@code contentType} is part of the signature: the uploader has to send exactly that {@code Content-Type}
     * header (it is returned in {@code requiredHeaders}); {@code fileName} is refused.
     *
     * <p>Needs credentials that can sign (a service account key, or Application Default Credentials of a
     * service account); a store with other credentials fails the call. The lifetime is at most seven days.
     * The URL carries the host {@code public-endpoint}, else {@code endpoint}, else Google's.
     */
    public SignedUrlResult signedUrl(
            String bucket, String key, String method, Duration expiry, String contentType, String fileName) {
        String b = bucket(bucket);
        requireKey("create a signed URL for", b, key);
        Duration lifetime = expiry != null ? expiry : config.getSignedUrlExpiry();
        if (lifetime.toSeconds() < 1) {
            throw new GcsConnectorException("Cannot create a signed URL for " + uri(b, key)
                    + ": the expiry must be at least one second, was " + lifetime);
        }
        if (lifetime.compareTo(GcsStoreConfig.MAX_SIGNED_URL_EXPIRY) > 0) {
            throw new GcsConnectorException("Cannot create a signed URL for " + uri(b, key)
                    + ": a V4 signed URL lives at most 7 days, was " + lifetime);
        }
        String verb = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        if (!verb.equals("GET") && !verb.equals("PUT")) {
            throw new GcsConnectorException("Cannot create a signed URL for " + uri(b, key)
                    + ": the method must be GET or PUT, was '" + method + "'");
        }
        if (verb.equals("PUT") && fileName != null) {
            throw new GcsConnectorException("Cannot create a signed URL for " + uri(b, key)
                    + ": 'fileName' only applies to GET; remove it from a PUT");
        }
        if (signer == null) {
            throw new GcsConnectorException("Cannot create a signed URL for " + uri(b, key)
                    + ": Google Cloud Storage store '" + name + "' has " + credentialsKind()
                    + ", which cannot sign; use a service account key (credentials-file or credentials-json) or"
                    + " Application Default Credentials of a service account");
        }
        BlobInfo.Builder info = BlobInfo.newBuilder(BlobId.of(b, key));
        List<Storage.SignUrlOption> options = new ArrayList<>();
        options.add(Storage.SignUrlOption.withV4Signature());
        options.add(Storage.SignUrlOption.signWith(signer));
        options.add(Storage.SignUrlOption.httpMethod(HttpMethod.valueOf(verb)));
        Map<String, String> requiredHeaders = new LinkedHashMap<>();
        if (verb.equals("PUT") && contentType != null) {
            info.setContentType(contentType);
            // a V4 signature covers the headers named here: the uploader has to send exactly this Content-Type
            options.add(Storage.SignUrlOption.withExtHeaders(Map.of("Content-Type", contentType)));
            requiredHeaders.put("Content-Type", contentType);
        }
        if (verb.equals("GET")) {
            Map<String, String> query = new LinkedHashMap<>();
            if (contentType != null) {
                query.put("response-content-type", contentType);
            }
            if (fileName != null) {
                query.put("response-content-disposition", contentDisposition(b, key, fileName));
            }
            if (!query.isEmpty()) {
                options.add(Storage.SignUrlOption.withQueryParams(query));
            }
        }
        String host = config.getPublicEndpoint() != null ? config.getPublicEndpoint() : config.getEndpoint();
        if (host != null) {
            String path = URI.create(host).getRawPath();
            if (path != null && !path.isEmpty() && !path.equals("/")) {
                throw new GcsConnectorException("Cannot create a signed URL for " + uri(b, key) + ": the host " + host
                        + " of the signed URL must not have a path; set public-endpoint to the bare host");
            }
            options.add(Storage.SignUrlOption.withHostName(stripTrailingSlash(host)));
            options.add(Storage.SignUrlOption.withPathStyle());
        }
        try {
            String url = storage.signUrl(
                            info.build(),
                            lifetime.toSeconds(),
                            TimeUnit.SECONDS,
                            options.toArray(new Storage.SignUrlOption[0]))
                    .toString();
            if (host != null) {
                // the SDK takes the scheme of the service endpoint, not of the host the URL is meant for; the
                // scheme is not part of the signature
                url = URI.create(host).getScheme() + url.substring(url.indexOf("://"));
            }
            return new SignedUrlResult(
                    b, key, verb, url, expiresAt(b, key, url), Map.copyOf(requiredHeaders), signer.getAccount());
        } catch (GcsConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("create a signed URL for", b, key, e);
        }
    }

    /** The expiry the signature encodes: {@code X-Goog-Date} plus {@code X-Goog-Expires}. */
    private static Instant expiresAt(String bucket, String key, String url) {
        Map<String, String> query = new HashMap<>();
        String rawQuery = URI.create(url).getRawQuery();
        if (rawQuery != null) {
            for (String pair : rawQuery.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    query.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
        }
        String date = query.get("X-Goog-Date");
        String expires = query.get("X-Goog-Expires");
        if (date == null || expires == null) {
            throw new GcsConnectorException("Cannot create a signed URL for " + uri(bucket, key)
                    + ": the SDK returned a URL without X-Goog-Date and X-Goog-Expires (not a V4 signature)");
        }
        return LocalDateTime.parse(date, SIGNING_DATE).toInstant(ZoneOffset.UTC).plusSeconds(Long.parseLong(expires));
    }

    private String credentialsKind() {
        if (config.isAnonymous()) {
            return "no credentials (anonymous)";
        }
        return "credentials of type " + credentials.getClass().getSimpleName();
    }

    /** An attachment header for {@code fileName}; control characters are refused, other odd characters made safe. */
    static String contentDisposition(String bucket, String key, String fileName) {
        for (int i = 0; i < fileName.length(); i++) {
            if (Character.isISOControl(fileName.charAt(i))) {
                throw new GcsConnectorException("Cannot create a signed URL for " + uri(bucket, key)
                        + ": 'fileName' must not contain control characters");
            }
        }
        StringBuilder ascii = new StringBuilder();
        boolean plain = true;
        for (char ch : fileName.toCharArray()) {
            if (ch == '"' || ch == '\\') {
                plain = false;
            } else if (ch < 0x20 || ch > 0x7e) {
                ascii.append('_');
                plain = false;
            } else {
                ascii.append(ch);
            }
        }
        String header = "attachment; filename=\"" + ascii + "\"";
        if (!plain) {
            header += "; filename*=UTF-8''"
                    + URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        }
        return header;
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String bucket(String bucket) {
        String resolved = bucket != null ? bucket : config.getBucket();
        if (resolved == null) {
            throw new GcsConnectorException(
                    "No bucket: set 'bucket' on the call or 'bucket' on Google Cloud Storage store '" + name + "'");
        }
        return resolved;
    }

    /**
     * Fails with {@link GcsNotFoundException} when {@code bucket} does not exist: a missing object and a missing
     * bucket both answer 404, and a delete of an object in a mistyped bucket must not pass as "nothing to delete".
     * Credentials without {@code storage.buckets.get} (an object-only role) get 403 and cannot tell: that is not an
     * error of the call, so it is logged at WARN and reported to the caller as {@code false} ("not verified").
     *
     * @return {@code true} when the bucket exists, {@code false} when the credentials could not tell
     */
    private boolean requireBucket(String bucket, String key) {
        try {
            Bucket found = storage.get(bucket, Storage.BucketGetOption.fields(Storage.BucketField.NAME));
            if (found == null) {
                throw new GcsNotFoundException(
                        "Cannot delete " + uri(bucket, key) + ": bucket " + bucket + " does not exist");
            }
            return true;
        } catch (StorageException e) {
            if (e.getCode() == 403) {
                LOG.warn(
                        "Google Cloud Storage store '{}': {} did not exist and the credentials may not read bucket"
                                + " metadata (HTTP 403), so it is not known whether bucket {} exists; the delete"
                                + " reports deleted=false, bucketVerified=false",
                        name,
                        uri(bucket, key),
                        bucket);
                return false;
            }
            throw failure("check bucket of", bucket, key, e);
        }
    }

    private static void requireKey(String operation, String bucket, String key) {
        if (key == null || key.isEmpty()) {
            throw new GcsConnectorException("Cannot " + operation + " in bucket '" + bucket + "': 'key' is required");
        }
    }

    private static Long parseGeneration(String bucket, String key, String generation) {
        if (generation == null) {
            return null;
        }
        try {
            return Long.parseLong(generation.trim());
        } catch (NumberFormatException e) {
            throw new GcsConnectorException("Cannot address " + uri(bucket, key)
                    + ": 'generation' must be the number the service reported, was '" + generation + "'");
        }
    }

    private static String generation(Blob blob) {
        return blob.getGeneration() == null ? null : blob.getGeneration().toString();
    }

    private static Map<String, String> checkedMetadata(String bucket, String key, Map<String, String> metadata) {
        for (String metadataName : metadata.keySet()) {
            if (metadataName == null || metadataName.isBlank()) {
                throw new GcsConnectorException(
                        "Cannot write " + uri(bucket, key) + ": a metadata name must not be blank");
            }
        }
        return new LinkedHashMap<>(metadata);
    }

    private static GcsNotFoundException notFound(String bucket, String key, String generation, Throwable cause) {
        String what = "Object " + uri(bucket, key) + (generation == null ? "" : " (generation " + generation + ")");
        String message = what + " does not exist";
        return cause == null ? new GcsNotFoundException(message) : new GcsNotFoundException(message, sanitized(cause));
    }

    private static GcsTooLargeException tooLarge(String bucket, String key, long size, long limit) {
        return new GcsTooLargeException(
                "Object " + uri(bucket, key) + " is "
                        + (size > limit && size < Integer.MAX_VALUE ? size + " bytes" : "larger than the limit")
                        + ", above the download limit of " + limit
                        + " bytes; raise 'max-download-bytes' (or 'maxSize' on the call) or read the object through a signed URL");
    }

    private static boolean isNotFound(Throwable cause) {
        StorageException storage = storageException(cause);
        return storage != null && storage.getCode() == 404;
    }

    private static StorageException storageException(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof StorageException storage) {
                return storage;
            }
        }
        return null;
    }

    static GcsConnectorException failure(String operation, String bucket, String key, Exception cause) {
        StorageException storage = storageException(cause);
        String detail;
        if (storage != null) {
            detail = (storage.getReason() != null ? storage.getReason() + " " : "") + "(HTTP " + storage.getCode()
                    + "): " + storage.getMessage();
        } else {
            detail = cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
        String message = redact("Cannot " + operation + " " + uri(bucket, key) + ": " + detail);
        if (message.length() > MAX_MESSAGE) {
            message = message.substring(0, MAX_MESSAGE) + "...";
        }
        return new GcsConnectorException(message, sanitized(cause));
    }

    /** Replaces signatures, bearer tokens and private keys in {@code text}; {@code null} stays {@code null}. */
    static String redact(String text) {
        if (text == null) {
            return null;
        }
        String withoutKeys = PRIVATE_KEY.matcher(text).replaceAll("-----REDACTED PRIVATE KEY-----");
        return SECRET.matcher(withoutKeys).replaceAll("$1REDACTED");
    }

    /**
     * A copy of the exception chain without secrets. The engine logs the whole cause chain, and an SDK
     * exception may carry a request URL with a signature or a response with a token. The copy keeps the original
     * class name, the redacted message and the stack trace.
     */
    static Throwable sanitized(Throwable original) {
        if (original == null) {
            return null;
        }
        Throwable cause = original.getCause() == original ? null : original.getCause();
        Throwable copy =
                new RedactedException(original.getClass().getName(), redact(original.getMessage()), sanitized(cause));
        copy.setStackTrace(original.getStackTrace());
        return copy;
    }

    /** Stands in for an exception whose message could have carried a secret. */
    private static final class RedactedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RedactedException(String originalClass, String message, Throwable cause) {
            super(originalClass + (message == null ? "" : ": " + message), cause);
        }
    }

    private static String uri(String bucket, String key) {
        return "gs://" + bucket + "/" + key;
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }
}
