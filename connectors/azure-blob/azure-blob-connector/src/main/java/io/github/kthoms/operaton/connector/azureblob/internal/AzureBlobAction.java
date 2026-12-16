/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobDownload;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.BlobSummary;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.CopyResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.DeleteResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.GetResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.ListResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.PutResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.SasResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobStore;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The six operations, shared by the connectors and the delegates: request parameters in, response
 * parameters out. Not API; the parameters and results are documented in the README.
 */
public enum AzureBlobAction {
    PUT("azure-blob-put", "store", "container", "key", "content", "contentType", "metadata") {
        @Override
        Map<String, Object> run(AzureBlobStore store, AzureBlobParams p) {
            AzureBlobContent content = AzureBlobContent.of(id, p.raw("content"));
            String contentType = p.string("contentType") != null ? p.string("contentType") : content.contentType();
            PutResult r = store.put(
                    p.string("container"),
                    p.requiredString("key"),
                    content.bytes(),
                    contentType,
                    p.stringMap("metadata"));
            Map<String, Object> out = new HashMap<>();
            out.put("container", r.container());
            out.put("key", r.key());
            out.put("etag", r.etag());
            out.put("versionId", r.versionId());
            out.put("lastModified", iso(r.lastModified()));
            return out;
        }
    },
    GET("azure-blob-get", "store", "container", "key", "versionId", "maxSize") {
        @Override
        Map<String, Object> run(AzureBlobStore store, AzureBlobParams p) {
            GetResult r = store.get(
                    p.string("container"), p.requiredString("key"), p.string("versionId"), p.longValue("maxSize"));
            Map<String, Object> out = new HashMap<>();
            out.put("download", new AzureBlobDownload(r.content(), lastSegment(r.key()), r.contentType()));
            out.put("container", r.container());
            out.put("key", r.key());
            out.put("contentType", r.contentType());
            out.put("contentLength", r.contentLength());
            out.put("etag", r.etag());
            out.put("versionId", r.versionId());
            out.put("lastModified", iso(r.lastModified()));
            out.put("metadata", r.metadata());
            out.put("metadataJson", Json.object(r.metadata()));
            return out;
        }
    },
    LIST("azure-blob-list", "store", "container", "prefix", "maxKeys", "delimiter", "continuationToken") {
        @Override
        Map<String, Object> run(AzureBlobStore store, AzureBlobParams p) {
            ListResult r = store.list(
                    p.string("container"),
                    p.string("prefix"),
                    p.intValue("maxKeys"),
                    p.string("delimiter"),
                    p.string("continuationToken"));
            List<String> keys = r.blobs().stream().map(BlobSummary::key).toList();
            List<Map<String, Object>> blobs = new ArrayList<>();
            for (BlobSummary b : r.blobs()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("key", b.key());
                entry.put("size", b.size());
                entry.put("etag", b.etag());
                entry.put("lastModified", iso(b.lastModified()));
                entry.put("contentType", b.contentType());
                entry.put("accessTier", b.accessTier());
                blobs.add(entry);
            }
            Map<String, Object> out = new HashMap<>();
            out.put("container", r.container());
            out.put("prefix", r.prefix());
            out.put("keys", keys);
            out.put("keysJson", Json.array(keys));
            out.put("blobs", blobs);
            out.put("blobsJson", Json.arrayOfObjects(blobs));
            out.put("commonPrefixes", r.commonPrefixes());
            out.put("commonPrefixesJson", Json.array(r.commonPrefixes()));
            out.put("count", keys.size());
            out.put("truncated", r.truncated());
            out.put("nextContinuationToken", r.nextContinuationToken());
            return out;
        }
    },
    DELETE("azure-blob-delete", "store", "container", "key", "versionId") {
        @Override
        Map<String, Object> run(AzureBlobStore store, AzureBlobParams p) {
            DeleteResult r = store.delete(p.string("container"), p.requiredString("key"), p.string("versionId"));
            Map<String, Object> out = new HashMap<>();
            out.put("container", r.container());
            out.put("key", r.key());
            out.put("versionId", r.versionId());
            out.put("deleted", r.deleted());
            return out;
        }
    },
    COPY(
            "azure-blob-copy",
            "store",
            "container",
            "sourceContainer",
            "sourceKey",
            "targetContainer",
            "targetKey",
            "sourceVersionId",
            "move",
            "contentType",
            "metadata") {
        @Override
        Map<String, Object> run(AzureBlobStore store, AzureBlobParams p) {
            CopyResult r = store.copy(
                    p.string("sourceContainer") != null ? p.string("sourceContainer") : p.string("container"),
                    p.requiredString("sourceKey"),
                    p.string("targetContainer"),
                    p.requiredString("targetKey"),
                    p.string("sourceVersionId"),
                    p.bool("move", false),
                    p.string("contentType"),
                    p.stringMap("metadata"));
            Map<String, Object> out = new HashMap<>();
            out.put("sourceContainer", r.sourceContainer());
            out.put("sourceKey", r.sourceKey());
            out.put("container", r.container());
            out.put("key", r.key());
            out.put("etag", r.etag());
            out.put("versionId", r.versionId());
            out.put("moved", r.moved());
            return out;
        }
    },
    SAS("azure-blob-sas", "store", "container", "key", "method", "expiresIn", "contentType", "fileName") {
        @Override
        Map<String, Object> run(AzureBlobStore store, AzureBlobParams p) {
            SasResult r = store.sas(
                    p.string("container"),
                    p.requiredString("key"),
                    p.string("method"),
                    p.duration("expiresIn"),
                    p.string("contentType"),
                    p.string("fileName"));
            Map<String, Object> out = new HashMap<>();
            out.put("container", r.container());
            out.put("key", r.key());
            out.put("method", r.method());
            out.put("url", r.url());
            out.put("expiresAt", iso(r.expiresAt()));
            out.put("requiredHeaders", r.requiredHeaders());
            out.put("requiredHeadersJson", Json.object(r.requiredHeaders()));
            out.put("userDelegation", r.userDelegation());
            return out;
        }
    };

    final String id;
    private final Set<String> parameterNames;

    AzureBlobAction(String id, String... parameterNames) {
        this.id = id;
        this.parameterNames = Set.of(parameterNames);
    }

    /** The parameters this operation accepts; any other name on a call fails it. */
    public Set<String> parameterNames() {
        return parameterNames;
    }

    /**
     * The parameters of a delegate call, taken from the local variables of its scope: a local variable named like a
     * credential or an endpoint is refused, every other local variable that is not a parameter of this operation is
     * left alone (it belongs to the modeller).
     */
    public Map<String, Object> delegateParameters(Map<String, Object> locals) {
        new AzureBlobParams(id, locals).rejectConnectionSettings();
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, Object> local : locals.entrySet()) {
            if (parameterNames.contains(local.getKey())) {
                parameters.put(local.getKey(), local.getValue());
            }
        }
        return parameters;
    }

    /** Whether the operation changes something in Azure Blob Storage (put, copy and delete; SAS only signs a URL). */
    public boolean changesBlobs() {
        return this == PUT || this == COPY || this == DELETE;
    }

    /** The connector id, for example {@code azure-blob-put}. */
    public String id() {
        return id;
    }

    /** The action behind a connector id. */
    public static AzureBlobAction byId(String id) {
        for (AzureBlobAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown Azure Blob connector id '" + id + "'");
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(AzureBlobStoreRegistry.current(), parameters);
    }

    /** Runs the action against {@code registry}; the store comes from the {@code store} parameter. */
    public Map<String, Object> execute(AzureBlobStoreRegistry registry, Map<String, Object> parameters) {
        AzureBlobParams params = new AzureBlobParams(id, parameters);
        params.rejectConnectionSettings();
        params.rejectUnknown(parameterNames);
        return run(registry.store(params.string("store")), params);
    }

    abstract Map<String, Object> run(AzureBlobStore store, AzureBlobParams params);

    private static String lastSegment(String key) {
        int slash = key.lastIndexOf('/');
        return slash < 0 ? key : key.substring(slash + 1);
    }

    private static String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    @Override
    public String toString() {
        return id.toLowerCase(Locale.ROOT);
    }
}
