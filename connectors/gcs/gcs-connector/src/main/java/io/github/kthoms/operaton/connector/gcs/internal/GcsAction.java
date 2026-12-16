/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.internal;

import io.github.kthoms.operaton.connector.gcs.GcsDownload;
import io.github.kthoms.operaton.connector.gcs.GcsResults.CopyResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.DeleteResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.GetResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.ListResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.ObjectSummary;
import io.github.kthoms.operaton.connector.gcs.GcsResults.PutResult;
import io.github.kthoms.operaton.connector.gcs.GcsResults.SignedUrlResult;
import io.github.kthoms.operaton.connector.gcs.GcsStore;
import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The six operations, shared by the connectors and the delegates: request parameters in, response
 * parameters out. Not API; the parameters and results are documented in the README.
 */
public enum GcsAction {
    PUT("gcs-put") {
        @Override
        Map<String, Object> run(GcsStore store, GcsParams p) {
            GcsContent content = GcsContent.of(id, p.raw("content"));
            String contentType = p.string("contentType") != null ? p.string("contentType") : content.contentType();
            PutResult r = store.put(
                    p.string("bucket"), p.requiredString("key"), content.bytes(), contentType, p.stringMap("metadata"));
            Map<String, Object> out = new HashMap<>();
            out.put("bucket", r.bucket());
            out.put("key", r.key());
            out.put("etag", r.etag());
            out.put("generation", r.generation());
            out.put("lastModified", iso(r.lastModified()));
            return out;
        }
    },
    GET("gcs-get") {
        @Override
        Map<String, Object> run(GcsStore store, GcsParams p) {
            GetResult r = store.get(
                    p.string("bucket"), p.requiredString("key"), p.string("generation"), p.longValue("maxSize"));
            Map<String, Object> out = new HashMap<>();
            out.put("download", new GcsDownload(r.content(), lastSegment(r.key()), r.contentType()));
            out.put("bucket", r.bucket());
            out.put("key", r.key());
            out.put("contentType", r.contentType());
            out.put("contentLength", r.contentLength());
            out.put("etag", r.etag());
            out.put("generation", r.generation());
            out.put("lastModified", iso(r.lastModified()));
            out.put("metadata", r.metadata());
            out.put("metadataJson", Json.object(r.metadata()));
            return out;
        }
    },
    LIST("gcs-list") {
        @Override
        Map<String, Object> run(GcsStore store, GcsParams p) {
            ListResult r = store.list(
                    p.string("bucket"),
                    p.string("prefix"),
                    p.intValue("maxKeys"),
                    p.string("delimiter"),
                    p.string("continuationToken"));
            List<String> keys = r.objects().stream().map(ObjectSummary::key).toList();
            List<Map<String, Object>> objects = new ArrayList<>();
            for (ObjectSummary b : r.objects()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("key", b.key());
                entry.put("size", b.size());
                entry.put("etag", b.etag());
                entry.put("lastModified", iso(b.lastModified()));
                entry.put("contentType", b.contentType());
                entry.put("storageClass", b.storageClass());
                objects.add(entry);
            }
            Map<String, Object> out = new HashMap<>();
            out.put("bucket", r.bucket());
            out.put("prefix", r.prefix());
            out.put("keys", keys);
            out.put("keysJson", Json.array(keys));
            out.put("objects", objects);
            out.put("objectsJson", Json.arrayOfObjects(objects));
            out.put("commonPrefixes", r.commonPrefixes());
            out.put("commonPrefixesJson", Json.array(r.commonPrefixes()));
            out.put("count", keys.size());
            out.put("truncated", r.truncated());
            out.put("nextContinuationToken", r.nextContinuationToken());
            return out;
        }
    },
    DELETE("gcs-delete") {
        @Override
        Map<String, Object> run(GcsStore store, GcsParams p) {
            DeleteResult r = store.delete(p.string("bucket"), p.requiredString("key"), p.string("generation"));
            Map<String, Object> out = new HashMap<>();
            out.put("bucket", r.bucket());
            out.put("key", r.key());
            out.put("generation", r.generation());
            out.put("deleted", r.deleted());
            out.put("bucketVerified", r.bucketVerified());
            return out;
        }
    },
    COPY("gcs-copy") {
        @Override
        Map<String, Object> run(GcsStore store, GcsParams p) {
            CopyResult r = store.copy(
                    p.string("sourceBucket") != null ? p.string("sourceBucket") : p.string("bucket"),
                    p.requiredString("sourceKey"),
                    p.string("targetBucket"),
                    p.requiredString("targetKey"),
                    p.string("sourceGeneration"),
                    p.bool("move", false),
                    p.string("contentType"),
                    p.stringMap("metadata"));
            Map<String, Object> out = new HashMap<>();
            out.put("sourceBucket", r.sourceBucket());
            out.put("sourceKey", r.sourceKey());
            out.put("bucket", r.bucket());
            out.put("key", r.key());
            out.put("etag", r.etag());
            out.put("generation", r.generation());
            out.put("moved", r.moved());
            return out;
        }
    },
    SIGNED_URL("gcs-signed-url") {
        @Override
        Map<String, Object> run(GcsStore store, GcsParams p) {
            SignedUrlResult r = store.signedUrl(
                    p.string("bucket"),
                    p.requiredString("key"),
                    p.string("method"),
                    p.duration("expiresIn"),
                    p.string("contentType"),
                    p.string("fileName"));
            Map<String, Object> out = new HashMap<>();
            out.put("bucket", r.bucket());
            out.put("key", r.key());
            out.put("method", r.method());
            out.put("url", r.url());
            out.put("expiresAt", iso(r.expiresAt()));
            out.put("requiredHeaders", r.requiredHeaders());
            out.put("requiredHeadersJson", Json.object(r.requiredHeaders()));
            out.put("signedBy", r.signedBy());
            return out;
        }
    };

    final String id;

    GcsAction(String id) {
        this.id = id;
    }

    /** Whether the operation changes something in Google Cloud Storage (put, copy and delete; a signed URL only signs). */
    public boolean changesObjects() {
        return this == PUT || this == COPY || this == DELETE;
    }

    /** The connector id, for example {@code gcs-put}. */
    public String id() {
        return id;
    }

    /** The action behind a connector id. */
    public static GcsAction byId(String id) {
        for (GcsAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown Google Cloud Storage connector id '" + id + "'");
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(GcsStoreRegistry.current(), parameters);
    }

    /** Runs the action against {@code registry}; the store comes from the {@code store} parameter. */
    public Map<String, Object> execute(GcsStoreRegistry registry, Map<String, Object> parameters) {
        GcsParams params = new GcsParams(id, parameters);
        return run(registry.store(params.string("store")), params);
    }

    abstract Map<String, Object> run(GcsStore store, GcsParams params);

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
