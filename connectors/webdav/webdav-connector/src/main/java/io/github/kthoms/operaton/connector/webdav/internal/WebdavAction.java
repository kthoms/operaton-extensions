/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.WebdavDownload;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.GetResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.ListResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.PutResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.TransferResult;
import io.github.kthoms.operaton.connector.webdav.WebdavServer;
import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.WebdavSession;
import io.github.kthoms.operaton.connector.webdav.WebdavSession.ListOptions;
import java.net.URLConnection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The seven operations, shared by the connectors and the delegates: request parameters in,
 * response parameters out. A response parameter without a value (an entity tag the server did not
 * send, say) is left out of the result. Not API; the parameters and results are documented in the
 * README.
 */
public enum WebdavAction {
    PUT("webdav-put", "server", "path", "content", "createParents", "overwrite") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            WebdavContent content = WebdavContent.of(
                    id, p.raw("content"), session.server().config().getMaxUploadBytes());
            PutResult r = session.put(
                    p.requiredString("path"),
                    content.bytes(),
                    p.bool("createParents", false),
                    p.bool("overwrite", true));
            Map<String, Object> out = new HashMap<>();
            out.put("path", r.path());
            out.put("size", r.size());
            putIfPresent(out, "created", r.created());
            putIfPresent(out, "etag", r.etag());
            return out;
        }
    },
    GET("webdav-get", "server", "path", "maxSize", "deleteAfter") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            Long maxSize = p.longValue("maxSize");
            if (maxSize != null && maxSize < 1) {
                throw new WebdavConnectorException(id + ": parameter 'maxSize' must be at least 1");
            }
            GetResult r = session.get(
                    p.requiredString("path"), maxSize == null ? Long.MAX_VALUE : maxSize, p.bool("deleteAfter", false));
            String fileName = lastSegment(r.path());
            Map<String, Object> out = new HashMap<>();
            out.put(
                    "download",
                    new WebdavDownload(r.content(), fileName, URLConnection.guessContentTypeFromName(fileName)));
            out.put("path", r.path());
            out.put("fileName", fileName);
            out.put("size", (long) r.content().length);
            putIfPresent(out, "modifiedTime", iso(r.modifiedTime()));
            putIfPresent(out, "etag", r.etag());
            out.put("deleted", r.deleted());
            return out;
        }
    },
    LIST("webdav-list", "server", "path", "glob", "regex", "depth", "types", "maxEntries") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            Integer depth = p.intValue("depth");
            Integer maxEntries = p.intValue("maxEntries");
            if (maxEntries != null && maxEntries < 1) {
                throw new WebdavConnectorException(id + ": parameter 'maxEntries' must be at least 1");
            }
            ListOptions options = new ListOptions(
                    NameFilters.of(p.string("glob"), p.string("regex")),
                    depth == null ? 1 : depth,
                    types(id, p.stringList("types")),
                    maxEntries == null ? Integer.MAX_VALUE : maxEntries);
            ListResult r = session.list(p.requiredString("path"), options);
            List<Map<String, Object>> entries = new ArrayList<>();
            List<String> names = new ArrayList<>();
            List<String> paths = new ArrayList<>();
            for (Entry e : r.entries()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("name", e.name());
                entry.put("path", e.path());
                entry.put("relativePath", e.relativePath());
                entry.put("type", e.type().id());
                entry.put("size", e.size());
                entry.put("modifiedTime", iso(e.modifiedTime()));
                entry.put("etag", e.etag());
                entry.put("contentType", e.contentType());
                entries.add(entry);
                names.add(e.name());
                paths.add(e.path());
            }
            Map<String, Object> out = new HashMap<>();
            out.put("path", r.path());
            out.put("entries", entries);
            out.put("entriesJson", Json.arrayOfObjects(entries));
            out.put("names", names);
            out.put("namesJson", Json.array(names));
            out.put("paths", paths);
            out.put("pathsJson", Json.array(paths));
            out.put("count", entries.size());
            out.put("truncated", r.truncated());
            return out;
        }
    },
    MKCOL("webdav-mkcol", "server", "path", "parents") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            String path = p.requiredString("path");
            boolean created = session.mkcol(path, p.bool("parents", true));
            Map<String, Object> out = new HashMap<>();
            out.put("path", WebdavPaths.withoutTrailingSlash(WebdavPaths.normalize(id, "path", path)));
            out.put("created", created);
            return out;
        }
    },
    MOVE("webdav-move", "server", "source", "target", "createParents", "overwrite") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            TransferResult r = session.move(
                    p.requiredString("source"),
                    p.requiredString("target"),
                    p.bool("createParents", false),
                    p.bool("overwrite", false));
            return transfer(r);
        }
    },
    COPY("webdav-copy", "server", "source", "target", "createParents", "overwrite") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            TransferResult r = session.copy(
                    p.requiredString("source"),
                    p.requiredString("target"),
                    p.bool("createParents", false),
                    p.bool("overwrite", false));
            return transfer(r);
        }
    },
    DELETE("webdav-delete", "server", "path", "recursive", "ignoreMissing") {
        @Override
        Map<String, Object> run(WebdavSession session, WebdavParams p) {
            String path = p.requiredString("path");
            boolean deleted = session.delete(path, p.bool("recursive", false), p.bool("ignoreMissing", false));
            Map<String, Object> out = new HashMap<>();
            out.put("path", WebdavPaths.withoutTrailingSlash(WebdavPaths.normalize(id, "path", path)));
            out.put("deleted", deleted);
            return out;
        }
    };

    /** The longest {@code etag} a result carries; see {@code WebdavSession}. */
    private static final int ETAG_LENGTH = 128;

    final String id;
    private final Set<String> parameterNames;

    WebdavAction(String id, String... parameterNames) {
        this.id = id;
        this.parameterNames = Set.of(parameterNames);
    }

    /**
     * The parameters of a delegate call, taken from the local variables of its scope: a local
     * variable named like a credential or an endpoint is refused, every other local variable that
     * is not a parameter of this operation is left alone (it belongs to the modeller).
     */
    public Map<String, Object> delegateParameters(Map<String, Object> locals) {
        new WebdavParams(id, locals).rejectConnectionSettings();
        Map<String, Object> parameters = new HashMap<>();
        for (Map.Entry<String, Object> local : locals.entrySet()) {
            if (parameterNames.contains(local.getKey())) {
                parameters.put(local.getKey(), local.getValue());
            }
        }
        return parameters;
    }

    /** The parameters this operation accepts; any other name on a call fails it. */
    public Set<String> parameterNames() {
        return parameterNames;
    }

    /** The connector id, for example {@code webdav-put}. */
    public String id() {
        return id;
    }

    /** The action behind a connector id. */
    public static WebdavAction byId(String id) {
        for (WebdavAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown WebDAV connector id");
    }

    /**
     * Whether a call with these parameters changes something on the server: everything except
     * listing, and except downloading a file without {@code deleteAfter}.
     */
    public boolean changesServer(Map<String, Object> parameters) {
        return switch (this) {
            case PUT, MKCOL, MOVE, COPY, DELETE -> true;
            case GET -> new WebdavParams(id, parameters).bool("deleteAfter", false);
            case LIST -> false;
        };
    }

    /**
     * The longest text a call that changes the server returns as a variable, counted from what the
     * call really echoes: the normalized path (the given one plus a leading {@code /}), the longer
     * of {@code source} and {@code target} for a move and a copy, and for the calls that return an
     * entity tag or a modification time, {@value #ETAG_LENGTH} characters for those. Reads are
     * never refused and are not counted.
     */
    public int longestWriteResult(Map<String, Object> parameters) {
        return switch (this) {
            case PUT, GET, MOVE, COPY ->
                Math.max(
                        ETAG_LENGTH,
                        1
                                + Math.max(
                                        Math.max(length(parameters.get("path")), length(parameters.get("source"))),
                                        length(parameters.get("target"))));
            case MKCOL, DELETE -> 1 + length(parameters.get("path"));
            case LIST -> 0;
        };
    }

    private static int length(Object value) {
        return value instanceof CharSequence text ? text.length() : 0;
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(WebdavServerRegistry.current(), parameters);
    }

    /** Runs the action against {@code registry}; the server comes from the {@code server} parameter. */
    public Map<String, Object> execute(WebdavServerRegistry registry, Map<String, Object> parameters) {
        WebdavParams params = new WebdavParams(id, parameters);
        params.rejectConnectionSettings();
        params.rejectUnknown(parameterNames);
        if (this == PUT) {
            // refuse a host file before any request is made
            WebdavContent.rejectHostFile(id, params.raw("content"));
        }
        WebdavServer server = registry.server(params.string("server"));
        return run(server.open(), params);
    }

    abstract Map<String, Object> run(WebdavSession session, WebdavParams params);

    private static Map<String, Object> transfer(TransferResult r) {
        Map<String, Object> out = new HashMap<>();
        out.put("source", r.source());
        out.put("target", r.target());
        putIfPresent(out, "created", r.created());
        putIfPresent(out, "etag", r.etag());
        return out;
    }

    private static void putIfPresent(Map<String, Object> out, String name, Object value) {
        if (value != null) {
            out.put(name, value);
        }
    }

    private static Set<EntryType> types(String id, List<String> names) {
        if (names == null) {
            return EnumSet.of(EntryType.FILE);
        }
        Set<EntryType> types = EnumSet.noneOf(EntryType.class);
        for (String name : names) {
            try {
                types.add(EntryType.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new WebdavConnectorException(id + ": parameter 'types' must contain file or directory");
            }
        }
        return types;
    }

    private static String lastSegment(String path) {
        return WebdavPaths.name(path);
    }

    private static String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    @Override
    public String toString() {
        return id.toLowerCase(Locale.ROOT);
    }
}
