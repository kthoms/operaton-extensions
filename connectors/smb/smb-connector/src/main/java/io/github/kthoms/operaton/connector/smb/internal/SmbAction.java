/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.internal;

import io.github.kthoms.operaton.connector.smb.SmbConnectorException;
import io.github.kthoms.operaton.connector.smb.SmbDownload;
import io.github.kthoms.operaton.connector.smb.SmbPaths;
import io.github.kthoms.operaton.connector.smb.SmbResults.Entry;
import io.github.kthoms.operaton.connector.smb.SmbResults.EntryType;
import io.github.kthoms.operaton.connector.smb.SmbResults.GetResult;
import io.github.kthoms.operaton.connector.smb.SmbResults.ListResult;
import io.github.kthoms.operaton.connector.smb.SmbResults.PutResult;
import io.github.kthoms.operaton.connector.smb.SmbServer;
import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.SmbSession;
import io.github.kthoms.operaton.connector.smb.SmbSession.ListOptions;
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
public enum SmbAction {
    PUT("smb-put", "path", "content", "createParents", "atomic", "overwrite") {
        @Override
        Map<String, Object> run(SmbSession session, SmbParams p) {
            SmbContent content = SmbContent.of(id, p.raw("content"));
            String path = p.requiredString("path");
            if (endsWithSeparator(path)) {
                if (content.fileName() == null) {
                    throw new SmbConnectorException(id + ": 'path' ends with '/' but the content has no file name; "
                            + "give the complete path");
                }
                path = path + content.fileName();
            }
            PutResult r = session.put(
                    path,
                    content.bytes(),
                    p.bool("createParents", false),
                    p.bool("atomic", true),
                    p.bool("overwrite", true));
            Map<String, Object> out = new HashMap<>();
            out.put("path", r.path());
            out.put("size", r.size());
            out.put("atomic", r.atomic());
            return out;
        }
    },
    GET("smb-get", "path", "maxSize", "deleteAfter") {
        @Override
        Map<String, Object> run(SmbSession session, SmbParams p) {
            Long maxSize = p.longValue("maxSize");
            GetResult r = session.get(
                    p.requiredString("path"), maxSize == null ? Long.MAX_VALUE : maxSize, p.bool("deleteAfter", false));
            String fileName = lastSegment(r.path());
            Map<String, Object> out = new HashMap<>();
            out.put(
                    "download",
                    new SmbDownload(r.content(), fileName, URLConnection.guessContentTypeFromName(fileName)));
            out.put("path", r.path());
            out.put("fileName", fileName);
            out.put("size", (long) r.content().length);
            out.put("modifiedTime", iso(r.modifiedTime()));
            out.put("deleted", r.deleted());
            return out;
        }
    },
    LIST("smb-list", "path", "glob", "regex", "depth", "types", "maxEntries") {
        @Override
        Map<String, Object> run(SmbSession session, SmbParams p) {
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
                entry.put("attributes", e.attributes());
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
    MOVE("smb-move", "source", "target", "createParents", "overwrite") {
        @Override
        Map<String, Object> run(SmbSession session, SmbParams p) {
            String source = p.requiredString("source");
            String target = p.requiredString("target");
            session.move(source, target, p.bool("createParents", false), p.bool("overwrite", false));
            Map<String, Object> out = new HashMap<>();
            out.put("source", SmbPaths.normalize(source));
            out.put("target", SmbPaths.normalize(target));
            return out;
        }
    },
    DELETE("smb-delete", "path", "recursive", "ignoreMissing") {
        @Override
        Map<String, Object> run(SmbSession session, SmbParams p) {
            String path = p.requiredString("path");
            boolean deleted = session.delete(path, p.bool("recursive", false), p.bool("ignoreMissing", false));
            Map<String, Object> out = new HashMap<>();
            out.put("path", SmbPaths.normalize(path));
            out.put("deleted", deleted);
            return out;
        }
    },
    MKDIR("smb-mkdir", "path", "parents") {
        @Override
        Map<String, Object> run(SmbSession session, SmbParams p) {
            String path = p.requiredString("path");
            boolean created = session.mkdir(path, p.bool("parents", true));
            Map<String, Object> out = new HashMap<>();
            out.put("path", SmbPaths.normalize(path));
            out.put("created", created);
            return out;
        }
    };

    final String id;
    private final Set<String> parameters;

    SmbAction(String id, String... parameters) {
        this.id = id;
        this.parameters = Set.of(parameters);
    }

    /**
     * For connectors: refuses a parameter that this action does not know (a typo would leave a default in
     * force) and every connection setting. Delegates read their parameters from local variables, which belong
     * to the modeller, and only refuse connection settings.
     */
    public void rejectUnknownParameters(Map<String, Object> request) {
        new SmbParams(id, request).rejectUnknown(parameters);
    }

    /** The connector id, for example {@code smb-put}. */
    public String id() {
        return id;
    }

    /** The action behind a connector id. */
    public static SmbAction byId(String id) {
        for (SmbAction action : values()) {
            if (action.id.equals(id)) {
                return action;
            }
        }
        throw new IllegalArgumentException("Unknown SMB connector id '" + id + "'");
    }

    /**
     * Whether a call with these parameters changes something on the server: everything except listing, and
     * except downloading a file without {@code deleteAfter}.
     */
    public boolean changesServer(Map<String, Object> parameters) {
        return switch (this) {
            case PUT, MOVE, DELETE, MKDIR -> true;
            case GET -> new SmbParams(id, parameters).bool("deleteAfter", false);
            case LIST -> false;
        };
    }

    /**
     * The longest text a call that changes the server returns as a variable, counted per action from what the call
     * really echoes: {@code put} the normalised path (plus a slash and the file name of a file variable when the path ends in {@code /} or {@code \}),
     * {@code get} with {@code deleteAfter} the path (the file name is part of it) plus 30 characters for the ISO
     * modification time, {@code move} the longer of source and target, {@code delete} and {@code mkdir} the path.
     * Reads are never refused and are not counted.
     */
    public int longestWriteResult(Map<String, Object> parameters) {
        return switch (this) {
            case PUT -> {
                int path = length(parameters.get("path"));
                Object content = parameters.get("content");
                boolean directory = parameters.get("path") instanceof CharSequence text && endsWithSeparator(text);
                yield directory && content instanceof FileValue file && file.getFilename() != null
                        ? path + (path == 0 ? 0 : 1) + file.getFilename().length()
                        : path;
            }
            case GET -> length(parameters.get("path")) + 30;
            case MOVE -> Math.max(length(parameters.get("source")), length(parameters.get("target")));
            case DELETE, MKDIR -> length(parameters.get("path"));
            case LIST -> 0;
        };
    }

    private static boolean endsWithSeparator(CharSequence path) {
        return path.length() > 0 && (path.charAt(path.length() - 1) == '/' || path.charAt(path.length() - 1) == '\\');
    }

    /** The length of a path as the call echoes it: normalised, so without the leading slash. */
    private static int length(Object value) {
        if (!(value instanceof CharSequence text)) {
            return 0;
        }
        try {
            return SmbPaths.normalize(text.toString()).length();
        } catch (SmbConnectorException e) {
            // a path that is refused fails the call before anything is echoed; the raw length is the safe bound
            return text.length();
        }
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(SmbServerRegistry.current(), parameters);
    }

    /** Runs the action against {@code registry}; the server comes from the {@code server} parameter. */
    public Map<String, Object> execute(SmbServerRegistry registry, Map<String, Object> parameters) {
        SmbParams params = new SmbParams(id, parameters);
        params.rejectConnectionSettings();
        if (this == PUT) {
            // refuse a host file before any connection is made
            SmbContent.rejectHostFile(id, params.raw("content"));
        }
        SmbServer server = registry.server(params.string("server"));
        try (SmbSession session = server.open()) {
            return run(session, params);
        }
    }

    abstract Map<String, Object> run(SmbSession session, SmbParams params);

    private static Set<EntryType> types(List<String> names) {
        if (names == null) {
            return EnumSet.of(EntryType.FILE);
        }
        Set<EntryType> types = EnumSet.noneOf(EntryType.class);
        for (String name : names) {
            try {
                types.add(EntryType.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new SmbConnectorException(
                        "smb-list: parameter 'types' must contain file, directory, symlink or other, was '" + name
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
