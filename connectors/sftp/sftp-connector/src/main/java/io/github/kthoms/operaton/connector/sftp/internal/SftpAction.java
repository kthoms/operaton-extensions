/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.internal;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import io.github.kthoms.operaton.connector.sftp.SftpDownload;
import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import io.github.kthoms.operaton.connector.sftp.SftpResults.GetResult;
import io.github.kthoms.operaton.connector.sftp.SftpResults.ListResult;
import io.github.kthoms.operaton.connector.sftp.SftpResults.PutResult;
import io.github.kthoms.operaton.connector.sftp.SftpServer;
import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.SftpSession;
import io.github.kthoms.operaton.connector.sftp.SftpSession.ListOptions;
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
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The six operations, shared by the connectors and the delegates: request parameters in, response
 * parameters out. Not API; the parameters and results are documented in the README.
 */
public enum SftpAction {
    PUT("sftp-put", "server", "path", "content", "createParents", "atomic", "overwrite", "permissions") {
        @Override
        Map<String, Object> run(SftpSession session, SftpParams p) {
            SftpContent content = SftpContent.of(id, p.raw("content"));
            String path = p.requiredString("path");
            if (path.endsWith("/")) {
                if (content.fileName() == null) {
                    throw new SftpConnectorException(id + ": 'path' ends with '/' but the content has no file name; "
                            + "give the complete remote path");
                }
                path = path + content.fileName();
            }
            PutResult r = session.put(
                    path,
                    content.bytes(),
                    p.bool("createParents", false),
                    p.bool("atomic", true),
                    p.bool("overwrite", true),
                    p.permissions("permissions"));
            Map<String, Object> out = new HashMap<>();
            out.put("path", r.path());
            out.put("size", r.size());
            out.put("atomic", r.atomic());
            return out;
        }
    },
    GET("sftp-get", "server", "path", "maxSize", "deleteAfter") {
        @Override
        Map<String, Object> run(SftpSession session, SftpParams p) {
            Long maxSize = p.longValue("maxSize");
            GetResult r = session.get(
                    p.requiredString("path"), maxSize == null ? Long.MAX_VALUE : maxSize, p.bool("deleteAfter", false));
            String fileName = lastSegment(r.path());
            Map<String, Object> out = new HashMap<>();
            out.put(
                    "download",
                    new SftpDownload(r.content(), fileName, URLConnection.guessContentTypeFromName(fileName)));
            out.put("path", r.path());
            out.put("fileName", fileName);
            out.put("size", (long) r.content().length);
            out.put("modifiedTime", iso(r.modifiedTime()));
            out.put("deleted", r.deleted());
            return out;
        }
    },
    LIST("sftp-list", "server", "path", "glob", "regex", "depth", "types", "maxEntries") {
        @Override
        Map<String, Object> run(SftpSession session, SftpParams p) {
            Integer depth = p.intValue("depth");
            Integer maxEntries = p.intValue("maxEntries");
            ListOptions options = new ListOptions(
                    NameFilters.of(p.string("glob"), p.string("regex")),
                    depth == null ? 1 : depth,
                    types(p.stringList("types")),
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
                entry.put("permissions", e.permissions());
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
    MOVE("sftp-move", "server", "source", "target", "createParents", "overwrite") {
        @Override
        Map<String, Object> run(SftpSession session, SftpParams p) {
            String source = p.requiredString("source");
            String target = p.requiredString("target");
            session.move(source, target, p.bool("createParents", false), p.bool("overwrite", false));
            Map<String, Object> out = new HashMap<>();
            out.put("source", source);
            out.put("target", target);
            return out;
        }
    },
    DELETE("sftp-delete", "server", "path", "recursive", "ignoreMissing") {
        @Override
        Map<String, Object> run(SftpSession session, SftpParams p) {
            String path = p.requiredString("path");
            boolean deleted = session.delete(path, p.bool("recursive", false), p.bool("ignoreMissing", false));
            Map<String, Object> out = new HashMap<>();
            out.put("path", path);
            out.put("deleted", deleted);
            return out;
        }
    },
    MKDIR("sftp-mkdir", "server", "path", "parents", "permissions") {
        @Override
        Map<String, Object> run(SftpSession session, SftpParams p) {
            String path = p.requiredString("path");
            boolean created = session.mkdir(path, p.bool("parents", true), p.permissions("permissions"));
            Map<String, Object> out = new HashMap<>();
            out.put("path", path);
            out.put("created", created);
            return out;
        }
    };

    final String id;
    private final Set<String> parameterNames;

    SftpAction(String id, String... parameterNames) {
        this.id = id;
        this.parameterNames = Set.of(parameterNames);
    }

    /**
     * The parameters of a delegate call, taken from the local variables of its scope: a local variable named like a
     * credential or an endpoint is refused, every other local variable that is not a parameter of this operation is
     * left alone (it belongs to the modeller).
     */
    public Map<String, Object> delegateParameters(Map<String, Object> locals) {
        new SftpParams(id, locals).rejectConnectionSettings();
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

    /** The connector id, for example {@code sftp-put}. */
    public String id() {
        return id;
    }

    /** The action behind a connector id. */
    public static SftpAction byId(String id) {
        for (SftpAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown SFTP connector id '" + id + "'");
    }

    /**
     * Whether a call with these parameters changes something on the server: everything except listing, and
     * except downloading a file without {@code deleteAfter}.
     */
    public boolean changesServer(Map<String, Object> parameters) {
        return switch (this) {
            case PUT, MOVE, DELETE, MKDIR -> true;
            case GET -> new SftpParams(id, parameters).bool("deleteAfter", false);
            case LIST -> false;
        };
    }

    /**
     * The longest text a call that changes the server returns as a variable, counted per action from what the call
     * really echoes: {@code put} the path (plus the file name of a file variable when the path ends in {@code /}),
     * {@code get} with {@code deleteAfter} the path (the file name is part of it) plus 30 characters for the ISO
     * modification time, {@code move} the longer of source and target, {@code delete} and {@code mkdir} the path.
     * Reads are never refused and are not counted.
     */
    public int longestWriteResult(Map<String, Object> parameters) {
        return switch (this) {
            case PUT -> {
                int path = length(parameters.get("path"));
                Object content = parameters.get("content");
                boolean directory = parameters.get("path") instanceof CharSequence text
                        && text.toString().endsWith("/");
                yield directory && content instanceof FileValue file && file.getFilename() != null
                        ? path + file.getFilename().length()
                        : path;
            }
            case GET -> length(parameters.get("path")) + 30;
            case MOVE -> Math.max(length(parameters.get("source")), length(parameters.get("target")));
            case DELETE, MKDIR -> length(parameters.get("path"));
            case LIST -> 0;
        };
    }

    private static int length(Object value) {
        return value instanceof CharSequence text ? text.length() : 0;
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(SftpServerRegistry.current(), parameters);
    }

    /** Runs the action against {@code registry}; the server comes from the {@code server} parameter. */
    public Map<String, Object> execute(SftpServerRegistry registry, Map<String, Object> parameters) {
        SftpParams params = new SftpParams(id, parameters);
        params.rejectConnectionSettings();
        params.rejectUnknown(parameterNames);
        if (this == PUT) {
            // refuse a host file before any connection is made
            SftpContent.rejectHostFile(id, params.raw("content"));
        }
        SftpServer server = registry.server(params.string("server"));
        try (SftpSession session = server.open()) {
            return run(session, params);
        }
    }

    abstract Map<String, Object> run(SftpSession session, SftpParams params);

    private static Set<EntryType> types(List<String> names) {
        if (names == null) {
            return EnumSet.of(EntryType.FILE);
        }
        Set<EntryType> types = EnumSet.noneOf(EntryType.class);
        for (String name : names) {
            try {
                types.add(EntryType.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new SftpConnectorException(
                        "sftp-list: parameter 'types' must contain file, directory, symlink or other, was '" + name
                                + "'",
                        e);
            }
        }
        return types;
    }

    private static String lastSegment(String path) {
        String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        return trimmed.substring(trimmed.lastIndexOf('/') + 1);
    }

    private static String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    @Override
    public String toString() {
        return id.toLowerCase(Locale.ROOT);
    }
}
