/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import com.azure.core.credential.TokenCredential;
import com.azure.core.http.HttpClient;
import com.azure.core.http.jdk.httpclient.JdkHttpClientBuilder;
import com.azure.core.http.rest.PagedResponse;
import com.azure.core.http.rest.Response;
import com.azure.core.util.BinaryData;
import com.azure.core.util.Context;
import com.azure.core.util.polling.LongRunningOperationStatus;
import com.azure.core.util.polling.PollResponse;
import com.azure.core.util.polling.SyncPoller;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.identity.ManagedIdentityCredentialBuilder;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.azure.storage.blob.models.BlobCopyInfo;
import com.azure.storage.blob.models.BlobErrorCode;
import com.azure.storage.blob.models.BlobHttpHeaders;
import com.azure.storage.blob.models.BlobItem;
import com.azure.storage.blob.models.BlobProperties;
import com.azure.storage.blob.models.BlobStorageException;
import com.azure.storage.blob.models.BlockBlobItem;
import com.azure.storage.blob.models.DeleteSnapshotsOptionType;
import com.azure.storage.blob.models.ListBlobsOptions;
import com.azure.storage.blob.models.UserDelegationKey;
import com.azure.storage.blob.options.BlobBeginCopyOptions;
import com.azure.storage.blob.options.BlobCopyFromUrlOptions;
import com.azure.storage.blob.options.BlockBlobSimpleUploadOptions;
import com.azure.storage.blob.sas.BlobSasPermission;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import com.azure.storage.blob.specialized.BlobClientBase;
import com.azure.storage.blob.specialized.BlobInputStream;
import com.azure.storage.common.StorageSharedKeyCredential;
import com.azure.storage.common.policy.RequestRetryOptions;
import com.azure.storage.common.policy.RetryPolicyType;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.BlobSummary;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.CopyResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.DeleteResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.GetResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.ListResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.PutResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.SasResult;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Azure Blob store: the operations of the connector on top of the Azure Storage Blob
 * SDK. Instances are created by {@link AzureBlobStoreRegistry}.
 *
 * <p>Thread-safe: the SDK clients are thread-safe and this class holds no other mutable state.
 * Every failure is thrown as {@link AzureBlobConnectorException} (or a subclass) naming the
 * operation, container and blob; credentials and SAS signatures never appear in the message.
 */
public final class AzureBlobStore {

    private static final Logger LOG = LoggerFactory.getLogger(AzureBlobStore.class);
    private static final Pattern METADATA_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern SECRET = Pattern.compile(
            "(sig(?:=|%3[dD])|AccountKey=|SharedAccessSignature=)[^&;\\s\"']+", Pattern.CASE_INSENSITIVE);
    private static final Duration KEY_START_SKEW = Duration.ofMinutes(5);
    private static final int MAX_MESSAGE = 600;

    /** How a SAS can be signed with the credentials of the store. */
    enum SasSigning {
        ACCOUNT_KEY,
        USER_DELEGATION,
        UNAVAILABLE
    }

    private final String name;
    private final AzureBlobStoreConfig config;
    private final BlobServiceClient service;
    private final SasSigning sasSigning;
    private final String sourceSas;
    private final UserDelegationKeys delegationKeys;

    /** Requests the key a user delegation SAS is signed with. */
    @FunctionalInterface
    interface UserDelegationKeys {
        UserDelegationKey request(OffsetDateTime start, OffsetDateTime expiry);
    }

    AzureBlobStore(String name, AzureBlobStoreConfig config) {
        this(name, config, null);
    }

    /** @param keys where a user delegation SAS gets its key; {@code null} asks the blob service (tests inject one) */
    AzureBlobStore(String name, AzureBlobStoreConfig config, UserDelegationKeys keys) {
        this.name = name;
        this.config = config;
        HttpClient http = new JdkHttpClientBuilder()
                .connectionTimeout(config.getConnectTimeout())
                .responseTimeout(config.getSocketTimeout())
                .readTimeout(config.getSocketTimeout())
                .writeTimeout(config.getSocketTimeout())
                .build();
        long delayMs = config.getRetryDelay().toMillis();
        BlobServiceClientBuilder builder = new BlobServiceClientBuilder()
                .httpClient(http)
                .retryOptions(new RequestRetryOptions(
                        RetryPolicyType.EXPONENTIAL,
                        config.getMaxTries(),
                        (Integer) null,
                        delayMs,
                        Math.max(120_000L, delayMs),
                        null));
        String endpoint = config.getEndpoint() != null
                ? config.getEndpoint()
                : "https://" + config.getAccountName() + ".blob.core.windows.net";
        if (config.getConnectionString() != null) {
            builder.connectionString(config.getConnectionString());
            this.sasSigning = ConnectionStrings.hasAccountKey(config.getConnectionString())
                    ? SasSigning.ACCOUNT_KEY
                    : SasSigning.UNAVAILABLE;
            this.sourceSas = ConnectionStrings.sharedAccessSignature(config.getConnectionString());
        } else if (config.getAccountKey() != null) {
            builder.endpoint(endpoint)
                    .credential(new StorageSharedKeyCredential(config.getAccountName(), config.getAccountKey()));
            this.sasSigning = SasSigning.ACCOUNT_KEY;
            this.sourceSas = null;
        } else if (config.getSasToken() != null) {
            builder.endpoint(endpoint).sasToken(config.getSasToken());
            this.sasSigning = SasSigning.UNAVAILABLE;
            this.sourceSas = config.getSasToken();
        } else {
            builder.endpoint(endpoint).credential(tokenCredentialOf(config));
            this.sasSigning = SasSigning.USER_DELEGATION;
            this.sourceSas = null;
        }
        this.service = builder.buildClient();
        this.delegationKeys = keys != null ? keys : service::getUserDelegationKey;
    }

    /** The Azure identity credential a store without key, SAS token or connection string uses. */
    static TokenCredential tokenCredentialOf(AzureBlobStoreConfig config) {
        if (config.getClientSecret() != null) {
            ClientSecretCredentialBuilder builder = new ClientSecretCredentialBuilder()
                    .tenantId(config.getTenantId())
                    .clientId(config.getClientId())
                    .clientSecret(config.getClientSecret());
            if (config.getAuthorityHost() != null) {
                builder.authorityHost(config.getAuthorityHost());
            }
            return builder.build();
        }
        if (config.isManagedIdentity()) {
            ManagedIdentityCredentialBuilder builder = new ManagedIdentityCredentialBuilder();
            if (config.getClientId() != null) {
                builder.clientId(config.getClientId());
            }
            return builder.build();
        }
        DefaultAzureCredentialBuilder builder = new DefaultAzureCredentialBuilder();
        if (config.getTenantId() != null) {
            builder.tenantId(config.getTenantId());
        }
        if (config.getClientId() != null) {
            builder.managedIdentityClientId(config.getClientId());
        }
        if (config.getAuthorityHost() != null) {
            builder.authorityHost(config.getAuthorityHost());
        }
        return builder.build();
    }

    /** The name this store is configured under. */
    public String name() {
        return name;
    }

    /** The store's configuration (read only by convention; never modify it). */
    public AzureBlobStoreConfig config() {
        return config;
    }

    /** How this store can sign SAS URLs (package-private for tests). */
    SasSigning sasSigning() {
        return sasSigning;
    }

    /** Uploads {@code content}, replacing a blob of the same name. {@code metadata} may be {@code null}. */
    public PutResult put(
            String container, String key, byte[] content, String contentType, Map<String, String> metadata) {
        String c = container(container);
        requireKey("put", c, key);
        BlockBlobSimpleUploadOptions options = new BlockBlobSimpleUploadOptions(BinaryData.fromBytes(content));
        if (contentType != null) {
            options.setHeaders(new BlobHttpHeaders().setContentType(contentType));
        }
        if (metadata != null && !metadata.isEmpty()) {
            options.setMetadata(checkedMetadata(c, key, metadata));
        }
        try {
            Response<BlockBlobItem> response =
                    blob(c, key).getBlockBlobClient().uploadWithResponse(options, null, Context.NONE);
            BlockBlobItem item = response.getValue();
            LOG.debug("Stored {} bytes at {}", content.length, uri(c, key));
            return new PutResult(c, key, unquote(item.getETag()), item.getVersionId(), instant(item.getLastModified()));
        } catch (AzureBlobConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("upload to", c, key, e);
        }
    }

    /**
     * Downloads a blob into memory. Fails with {@link AzureBlobTooLargeException} when the blob is
     * larger than {@code maxBytes} (or the store's limit when {@code maxBytes} is {@code null}).
     */
    public GetResult get(String container, String key, String versionId, Long maxBytes) {
        String c = container(container);
        requireKey("get", c, key);
        long limit = maxBytes != null ? maxBytes : config.getMaxDownloadBytes();
        if (limit <= 0 || limit > AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new AzureBlobConnectorException("Cannot download " + uri(c, key)
                    + ": the size limit must be between 1 and " + AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING
                    + " bytes (downloads are held in memory), was " + limit);
        }
        BlobClientBase blob = versionId != null ? blob(c, key).getVersionClient(versionId) : blob(c, key);
        try (BlobInputStream stream = blob.openInputStream()) {
            BlobProperties properties = stream.getProperties();
            if (properties.getBlobSize() > limit) {
                throw tooLarge(c, key, properties.getBlobSize(), limit);
            }
            byte[] content = stream.readNBytes(readLength(limit));
            if (content.length > limit) {
                throw tooLarge(c, key, content.length, limit);
            }
            LOG.debug("Fetched {} bytes from {}", content.length, uri(c, key));
            return new GetResult(
                    c,
                    key,
                    content,
                    properties.getContentType(),
                    content.length,
                    unquote(properties.getETag()),
                    properties.getVersionId(),
                    instant(properties.getLastModified()),
                    properties.getMetadata() == null ? Map.of() : Map.copyOf(properties.getMetadata()));
        } catch (AzureBlobConnectorException e) {
            throw e;
        } catch (RuntimeException | IOException e) {
            if (isNotFound(e, BlobErrorCode.BLOB_NOT_FOUND)) {
                throw new AzureBlobNotFoundException("Blob " + uri(c, key) + " does not exist", sanitized(e));
            }
            throw failure("download from", c, key, e);
        }
    }

    /**
     * How many bytes to read to tell a blob within {@code limit} from one above it: the limit plus
     * one. The limit is checked against {@link AzureBlobStoreConfig#MAX_DOWNLOAD_BYTES_CEILING}
     * first, so the sum and the cast to {@code int} cannot overflow (a wrapped value would read
     * nothing and report an empty download as success).
     */
    static int readLength(long limit) {
        if (limit <= 0 || limit > AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING) {
            throw new IllegalArgumentException("the size limit must be between 1 and "
                    + AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING + ", was " + limit);
        }
        return Math.toIntExact(Math.addExact(limit, 1L));
    }

    /** Lists blobs below {@code prefix}; {@code delimiter} groups names into common prefixes. */
    public ListResult list(
            String container, String prefix, Integer maxKeys, String delimiter, String continuationToken) {
        String c = container(container);
        int max = maxKeys != null ? maxKeys : 1000;
        if (max < 1 || max > AzureBlobStoreConfig.MAX_LIST_KEYS) {
            throw new AzureBlobConnectorException("Cannot list " + uri(c, prefix == null ? "" : prefix)
                    + ": max-keys must be between 1 and " + AzureBlobStoreConfig.MAX_LIST_KEYS + ", was " + max);
        }
        ListBlobsOptions options = new ListBlobsOptions().setMaxResultsPerPage(max);
        if (prefix != null) {
            options.setPrefix(prefix);
        }
        BlobContainerClient containerClient = service.getBlobContainerClient(c);
        try {
            var items = delimiter == null
                    ? containerClient.listBlobs(options, null)
                    : containerClient.listBlobsByHierarchy(delimiter, options, null);
            Iterator<PagedResponse<BlobItem>> pages =
                    items.iterableByPage(continuationToken).iterator();
            if (!pages.hasNext()) {
                throw new AzureBlobConnectorException(
                        "Cannot list " + uri(c, prefix == null ? "" : prefix) + ": the service returned no page");
            }
            PagedResponse<BlobItem> page = pages.next();
            List<BlobSummary> blobs = new ArrayList<>();
            List<String> prefixes = new ArrayList<>();
            for (BlobItem item : page.getValue()) {
                if (Boolean.TRUE.equals(item.isPrefix())) {
                    prefixes.add(item.getName());
                } else {
                    var p = item.getProperties();
                    blobs.add(new BlobSummary(
                            item.getName(),
                            p.getContentLength() == null ? 0 : p.getContentLength(),
                            unquote(p.getETag()),
                            instant(p.getLastModified()),
                            p.getContentType(),
                            p.getAccessTier() == null ? null : p.getAccessTier().toString()));
                }
            }
            String next = page.getContinuationToken();
            return new ListResult(c, prefix, List.copyOf(blobs), List.copyOf(prefixes), next != null, next);
        } catch (AzureBlobConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("list", c, prefix == null ? "" : prefix, e);
        }
    }

    /**
     * Deletes a blob together with its snapshots (or one version). Deleting a missing blob
     * succeeds with {@code deleted=false}, as {@code s3-delete} does.
     */
    public DeleteResult delete(String container, String key, String versionId) {
        String c = container(container);
        requireKey("delete", c, key);
        try {
            Response<Boolean> response = versionId != null
                    ? blob(c, key)
                            .getVersionClient(versionId)
                            .deleteIfExistsWithResponse(null, null, null, Context.NONE)
                    : blob(c, key)
                            .deleteIfExistsWithResponse(DeleteSnapshotsOptionType.INCLUDE, null, null, Context.NONE);
            boolean deleted = Boolean.TRUE.equals(response.getValue());
            LOG.debug("{} {}", deleted ? "Deleted" : "Found nothing to delete at", uri(c, key));
            return new DeleteResult(c, key, versionId, deleted);
        } catch (AzureBlobConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("delete", c, key, e);
        }
    }

    /**
     * Copies a blob server side within the storage account; with {@code move} the source is
     * deleted after the copy succeeded. When {@code contentType} or {@code metadata} is given they
     * replace the source's.
     */
    public CopyResult copy(
            String sourceContainer,
            String sourceKey,
            String targetContainer,
            String targetKey,
            String sourceVersionId,
            boolean move,
            String contentType,
            Map<String, String> metadata) {
        String sc = container(sourceContainer);
        String tc = targetContainer != null ? targetContainer : sc;
        requireKey("copy", sc, sourceKey);
        requireKey("copy", tc, targetKey);
        if (sc.equals(tc) && sourceKey.equals(targetKey)) {
            throw new AzureBlobConnectorException("Cannot copy " + uri(sc, sourceKey) + " onto itself");
        }
        Map<String, String> newMetadata =
                metadata != null && !metadata.isEmpty() ? checkedMetadata(tc, targetKey, metadata) : null;
        String operation = (move ? "move " : "copy ") + uri(sc, sourceKey) + " to";
        BlobClient source = blob(sc, sourceKey);
        BlobClient target = blob(tc, targetKey);
        try {
            String sourceUrl = sourceVersionId != null
                    ? source.getVersionClient(sourceVersionId).getBlobUrl()
                    : source.getBlobUrl();
            if (sourceSas != null) {
                // A request authorized by a SAS does not authorize the source blob: it needs its own SAS, which
                // only the synchronous copy-from-URL operation accepts together with a SAS-authorized target.
                BlobCopyFromUrlOptions options =
                        new BlobCopyFromUrlOptions(sourceUrl + (sourceUrl.contains("?") ? "&" : "?") + sourceSas);
                if (newMetadata != null) {
                    options.setMetadata(newMetadata);
                }
                target.copyFromUrlWithResponse(options, config.getCopyTimeout(), Context.NONE);
            } else {
                BlobBeginCopyOptions options =
                        new BlobBeginCopyOptions(sourceUrl).setPollInterval(Duration.ofMillis(250));
                if (newMetadata != null) {
                    options.setMetadata(newMetadata);
                }
                SyncPoller<BlobCopyInfo, Void> poller = target.beginCopy(options);
                PollResponse<BlobCopyInfo> result = poller.waitForCompletion(config.getCopyTimeout());
                if (result.getStatus() != LongRunningOperationStatus.SUCCESSFULLY_COMPLETED) {
                    throw new AzureBlobConnectorException("Cannot " + operation + " " + uri(tc, targetKey)
                            + ": the copy ended as " + result.getStatus() + " (copy id "
                            + (result.getValue() == null
                                    ? "unknown"
                                    : result.getValue().getCopyId()) + ")");
                }
            }
            if (contentType != null) {
                BlobProperties copied = target.getProperties();
                target.setHttpHeaders(new BlobHttpHeaders()
                        .setContentType(contentType)
                        .setCacheControl(copied.getCacheControl())
                        .setContentDisposition(copied.getContentDisposition())
                        .setContentEncoding(copied.getContentEncoding())
                        .setContentLanguage(copied.getContentLanguage())
                        .setContentMd5(copied.getContentMd5()));
            }
            BlobProperties properties = target.getProperties();
            if (move) {
                try {
                    if (sourceVersionId != null) {
                        source.getVersionClient(sourceVersionId).deleteIfExists();
                    } else {
                        source.deleteIfExistsWithResponse(DeleteSnapshotsOptionType.INCLUDE, null, null, Context.NONE);
                    }
                } catch (RuntimeException e) {
                    AzureBlobConnectorException deleteFailure = failure("delete", sc, sourceKey, e);
                    throw new AzureBlobConnectorException(
                            "Cannot move " + uri(sc, sourceKey) + " to " + uri(tc, targetKey) + ": the copy succeeded"
                                    + " (the target exists, the source is still there) but the source could not be"
                                    + " deleted: " + deleteFailure.getMessage(),
                            deleteFailure.getCause());
                }
            }
            LOG.debug("{} {} to {}", move ? "Moved" : "Copied", uri(sc, sourceKey), uri(tc, targetKey));
            return new CopyResult(
                    sc, sourceKey, tc, targetKey, unquote(properties.getETag()), properties.getVersionId(), move);
        } catch (AzureBlobConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isNotFound(e, BlobErrorCode.BLOB_NOT_FOUND) || isNotFound(e, BlobErrorCode.CANNOT_VERIFY_COPY_SOURCE)) {
                throw new AzureBlobNotFoundException("Blob " + uri(sc, sourceKey) + " does not exist", sanitized(e));
            }
            throw failure(operation, tc, targetKey, e);
        }
    }

    /**
     * Creates a SAS URL for {@code method} ({@code GET} or {@code PUT}). Nothing is uploaded or
     * checked, so the blob need not exist. For {@code GET}, {@code contentType} overrides the
     * Content-Type of the response and {@code fileName} makes browsers save the download under
     * that name. A {@code PUT} SAS cannot constrain the uploaded Content-Type, so passing one is
     * refused; the uploader has to send the header {@code x-ms-blob-type: BlockBlob}.
     *
     * <p>The SAS is signed with the account key when the store has one, otherwise with a user
     * delegation key requested for this call (Azure identity; the lifetime is then limited to seven
     * days). Stores authenticated by a SAS token alone cannot create SAS URLs.
     */
    public SasResult sas(
            String container, String key, String method, Duration expiry, String contentType, String fileName) {
        String c = container(container);
        requireKey("create a SAS URL for", c, key);
        Duration lifetime = expiry != null ? expiry : config.getSasExpiry();
        if (lifetime.isZero() || lifetime.isNegative()) {
            throw new AzureBlobConnectorException(
                    "Cannot create a SAS URL for " + uri(c, key) + ": the expiry must be positive, was " + lifetime);
        }
        String verb = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        BlobSasPermission permission = new BlobSasPermission();
        switch (verb) {
            case "GET" -> permission.setReadPermission(true);
            case "PUT" -> {
                if (contentType != null) {
                    throw new AzureBlobConnectorException("Cannot create a SAS URL for " + uri(c, key)
                            + ": a PUT SAS cannot constrain the Content-Type of the upload; remove 'contentType'");
                }
                permission.setCreatePermission(true).setWritePermission(true);
            }
            default ->
                throw new AzureBlobConnectorException("Cannot create a SAS URL for " + uri(c, key)
                        + ": the method must be GET or PUT, was '" + method + "'");
        }
        if (sasSigning == SasSigning.UNAVAILABLE) {
            throw new AzureBlobConnectorException("Cannot create a SAS URL for " + uri(c, key) + ": Azure Blob store '"
                    + name + "' has neither an account key nor an Azure identity to sign with (it uses a SAS token"
                    + " or a connection string without an account key)");
        }
        if (sasSigning == SasSigning.USER_DELEGATION
                && lifetime.compareTo(AzureBlobStoreConfig.MAX_USER_DELEGATION_EXPIRY) > 0) {
            throw new AzureBlobConnectorException("Cannot create a SAS URL for " + uri(c, key)
                    + ": a user delegation SAS lives at most 7 days, was " + lifetime);
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime expiresAt = now.plus(lifetime);
        BlobServiceSasSignatureValues values = new BlobServiceSasSignatureValues(expiresAt, permission);
        if ("GET".equals(verb)) {
            if (contentType != null) {
                values.setContentType(contentType);
            }
            if (fileName != null) {
                values.setContentDisposition(contentDisposition(c, key, fileName));
            }
        }
        BlobClient blob = blob(c, key);
        try {
            String token;
            if (sasSigning == SasSigning.USER_DELEGATION) {
                UserDelegationKey delegationKey = delegationKeys.request(now.minus(KEY_START_SKEW), expiresAt);
                token = blob.generateUserDelegationSas(values, delegationKey);
            } else {
                token = blob.generateSas(values);
            }
            return new SasResult(
                    c,
                    key,
                    verb,
                    // the SDK encodes the slashes of a blob name; the service decodes them, readable URLs and
                    // proxies that refuse %2F prefer the plain form, the signature covers the decoded name
                    publicUrl(blob.getBlobUrl().replace("%2F", "/"), c, key) + "?" + token,
                    expiresAt.toInstant(),
                    "PUT".equals(verb) ? Map.of("x-ms-blob-type", "BlockBlob") : Map.of(),
                    sasSigning == SasSigning.USER_DELEGATION);
        } catch (AzureBlobConnectorException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure("create a SAS URL for", c, key, e);
        }
    }

    /** An attachment header for {@code fileName}; control characters are refused, other odd characters made safe. */
    static String contentDisposition(String container, String key, String fileName) {
        for (int i = 0; i < fileName.length(); i++) {
            if (Character.isISOControl(fileName.charAt(i))) {
                throw new AzureBlobConnectorException("Cannot create a SAS URL for " + uri(container, key)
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
                    + java.net.URLEncoder.encode(fileName, java.nio.charset.StandardCharsets.UTF_8)
                            .replace("+", "%20");
        }
        return header;
    }

    private String publicUrl(String blobUrl, String container, String key) {
        if (config.getPublicEndpoint() == null) {
            return blobUrl;
        }
        String accountUrl = stripTrailingSlash(service.getAccountUrl());
        if (!blobUrl.startsWith(accountUrl + "/")) {
            throw new AzureBlobConnectorException("Cannot create a SAS URL for " + uri(container, key)
                    + ": the blob URL does not start with the account URL, so public-endpoint cannot be applied");
        }
        return stripTrailingSlash(config.getPublicEndpoint()) + blobUrl.substring(accountUrl.length());
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private BlobClient blob(String container, String key) {
        return service.getBlobContainerClient(container).getBlobClient(key);
    }

    private String container(String container) {
        String resolved = container != null ? container : config.getContainer();
        if (resolved == null) {
            throw new AzureBlobConnectorException(
                    "No container: set 'container' on the call or 'container' on Azure Blob store '" + name + "'");
        }
        return resolved;
    }

    private static void requireKey(String operation, String container, String key) {
        if (key == null || key.isEmpty()) {
            throw new AzureBlobConnectorException(
                    "Cannot " + operation + " in container '" + container + "': 'key' is required");
        }
    }

    private static Map<String, String> checkedMetadata(String container, String key, Map<String, String> metadata) {
        for (String metadataName : metadata.keySet()) {
            if (!METADATA_NAME.matcher(metadataName).matches()) {
                throw new AzureBlobConnectorException("Cannot write " + uri(container, key) + ": metadata name '"
                        + metadataName + "' is invalid; Azure allows letters, digits and underscores only,"
                        + " starting with a letter or underscore");
            }
        }
        return new LinkedHashMap<>(metadata);
    }

    private static AzureBlobTooLargeException tooLarge(String container, String key, long size, long limit) {
        return new AzureBlobTooLargeException("Blob " + uri(container, key) + " is "
                + (size > limit && size < Integer.MAX_VALUE ? size + " bytes" : "larger than the limit")
                + ", above the download limit of " + limit
                + " bytes; raise 'max-download-bytes' (or 'maxSize' on the call) or read the blob through a SAS URL");
    }

    private static boolean isNotFound(Throwable cause, BlobErrorCode code) {
        BlobStorageException storage = storageException(cause);
        return storage != null && storage.getStatusCode() == 404 && code.equals(storage.getErrorCode());
    }

    private static BlobStorageException storageException(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof BlobStorageException storage) {
                return storage;
            }
        }
        return null;
    }

    static AzureBlobConnectorException failure(String operation, String container, String key, Exception cause) {
        BlobStorageException storage = storageException(cause);
        String detail;
        if (storage != null) {
            String service = storage.getServiceMessage() != null ? storage.getServiceMessage() : storage.getMessage();
            detail = storage.getErrorCode() + " (HTTP " + storage.getStatusCode() + "): " + service;
        } else {
            detail = cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
        String message = redact("Cannot " + operation + " " + uri(container, key) + ": " + detail);
        if (message.length() > MAX_MESSAGE) {
            message = message.substring(0, MAX_MESSAGE) + "...";
        }
        return new AzureBlobConnectorException(message, sanitized(cause));
    }

    /** Replaces SAS signatures, account keys and SAS tokens in {@code text}; {@code null} stays {@code null}. */
    static String redact(String text) {
        return text == null ? null : SECRET.matcher(text).replaceAll("$1REDACTED");
    }

    /**
     * A copy of the exception chain without secrets. The engine logs the whole cause chain, and an SDK
     * exception may carry a request URL with a SAS signature or a connection string with the account key.
     * The copy keeps the original class name, the redacted message and the stack trace.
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

    private static String uri(String container, String key) {
        return "azure-blob://" + container + "/" + key;
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static String unquote(String etag) {
        if (etag != null && etag.length() >= 2 && etag.startsWith("\"") && etag.endsWith("\"")) {
            return etag.substring(1, etag.length() - 1);
        }
        return etag;
    }
}
