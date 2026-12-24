/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import io.github.kthoms.operaton.connector.webdav.WebdavResults.Entry;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.EntryType;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.GetResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.ListResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.PutResult;
import io.github.kthoms.operaton.connector.webdav.WebdavResults.TransferResult;
import io.github.kthoms.operaton.connector.webdav.internal.BoundedBodyHandler;
import io.github.kthoms.operaton.connector.webdav.internal.MultiStatusParser;
import io.github.kthoms.operaton.connector.webdav.internal.MultiStatusParser.DavResponse;
import io.github.kthoms.operaton.connector.webdav.internal.RedactedCause;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavPaths;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations of one WebDAV call. A session owns the deadline of the call ({@code
 * max-call-duration}) that covers every request it makes; use a new session per call. Paths are
 * relative to the server's base URL (see {@link WebdavServerConfig}).
 *
 * <p>Failures are {@link WebdavConnectorException}s whose messages name the operation, the
 * server's configured name and the HTTP status, never a path, a URL, a credential or text from the
 * server's answer. Redirects are followed only within the same scheme, host and port. Not
 * thread-safe: one call at a time, as a session lives for one call.
 *
 * <p>Once the server confirmed a change (a 2xx answer to a PUT, MKCOL, MOVE, COPY or DELETE), the
 * session reads what else it reports (the entity tag, whether the target was created) leniently: an
 * unreadable value is logged at WARN, without the value, and left out of the result, because
 * failing the job after the change would make every retry repeat it.
 */
public final class WebdavSession {

    private static final Logger LOG = LoggerFactory.getLogger(WebdavSession.class);

    /** Longest {@code ETag} that is reported; a longer or non-printable one counts as unreadable. */
    static final int MAX_ETAG_LENGTH = 128;

    private static final String PROPFIND_BODY = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/>"
            + "<d:getlastmodified/><d:getetag/><d:getcontenttype/></d:prop></d:propfind>";

    /** Options of a listing. */
    public record ListOptions(
            Predicate<Entry> filter, Predicate<Entry> descend, int depth, Set<EntryType> types, int maxEntries) {

        /** Lists everything of the given types, descending into every directory. */
        public ListOptions(Predicate<Entry> filter, int depth, Set<EntryType> types, int maxEntries) {
            this(filter, entry -> true, depth, types, maxEntries);
        }
    }

    private record Response(int status, HttpHeaders headers, byte[] body) {}

    private final WebdavServer server;
    private final long deadlineNanos;

    /** Entries the current listing left out because of their names; reset by every {@link #list}. */
    private int skipped;

    WebdavSession(WebdavServer server) {
        this.server = server;
        this.deadlineNanos = System.nanoTime() + server.maxCallDuration().toNanos();
    }

    /** The server this session talks to. */
    public WebdavServer server() {
        return server;
    }

    // ---- operations -------------------------------------------------------------------------------

    /**
     * Uploads a file.
     *
     * @param createParents create missing parent collections
     * @param overwrite {@code false}: fail when the target exists
     */
    public PutResult put(String path, byte[] content, boolean createParents, boolean overwrite) {
        String op = "webdav-put";
        String target = WebdavPaths.normalize(op, "path", path);
        if (target.endsWith("/")) {
            throw new WebdavConnectorException(op + ": parameter 'path' names a collection, a file path is needed");
        }
        if (content.length > server.settings().getMaxUploadBytes()) {
            throw new WebdavFileTooLargeException(op + ": the content is larger than max-upload-bytes ("
                    + server.settings().getMaxUploadBytes() + "), nothing was sent");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (!overwrite) {
            if (stat(op, target) != null) {
                throw new WebdavConnectorException(
                        op + " on server '" + server.name() + "': the target exists and overwrite is false", 412, null);
            }
            // the server enforces it where it honours the header; the check above covers the rest
            headers.put("If-None-Match", "*");
        }
        if (createParents) {
            ensureParents(op, target);
        }
        Response response =
                request(op, "PUT", target, headers, content, server.settings().getMaxResponseBytes());
        requireConfirmed(op, response, 200, 201, 204);
        return new PutResult(target, content.length, created(op, response), etag(op, response));
    }

    /**
     * Downloads a file.
     *
     * @param maxSize the largest size accepted; can only lower the server's {@code max-download-bytes}
     * @param deleteAfter delete the file after it was read completely
     * @throws WebdavFileTooLargeException when the file is larger than the limit
     */
    public GetResult get(String path, long maxSize, boolean deleteAfter) {
        String op = "webdav-get";
        String source = WebdavPaths.normalize(op, "path", path);
        if (source.endsWith("/")) {
            throw new WebdavConnectorException(op + ": parameter 'path' names a collection, a file path is needed");
        }
        long limit = Math.min(maxSize, server.settings().getMaxDownloadBytes());
        Response response = request(op, "GET", source, Map.of(), null, limit);
        requireExactly(op, response, 200);
        Instant modified = lastModified(op, response.headers);
        String etag = readableEtag(response.headers);
        boolean deleted = false;
        if (deleteAfter) {
            Map<String, String> headers = new LinkedHashMap<>();
            if (etag != null && !etag.startsWith("W/")) {
                // only delete what was read: a changed file fails the call
                headers.put("If-Match", etag);
            } else {
                // no strong entity tag to hold the server to: compare what the file looks like now with what was read
                Entry now = stat(op, source);
                boolean sizeKnown = now != null && now.size() != null;
                boolean timeKnown = now != null && modified != null && now.modifiedTime() != null;
                // a file the server describes with neither size nor time cannot be compared: it is not deleted
                if (now == null
                        || (!sizeKnown && !timeKnown)
                        || (sizeKnown && now.size() != response.body.length)
                        || (timeKnown && !modified.equals(now.modifiedTime()))) {
                    throw new WebdavConnectorException(
                            op + " on server '" + server.name()
                                    + "': the file changed after it was read; it was not deleted",
                            412,
                            null);
                }
            }
            Response removal = request(
                    op, "DELETE", source, headers, null, server.settings().getMaxResponseBytes());
            requireConfirmed(op, removal, 200, 204);
            deleted = true;
        }
        return new GetResult(source, response.body, modified, etag, deleted);
    }

    /**
     * Lists a collection with {@code PROPFIND}, descending up to {@code options.depth()} levels.
     * {@code max-list-entries} bounds the entries inspected, directories descended into included;
     * {@code truncated} tells that more matched than were returned.
     *
     * @throws WebdavConnectorException when the path does not exist, is not a collection, or the
     *     answer is invalid
     */
    public ListResult list(String path, ListOptions options) {
        String op = "webdav-list";
        String root = WebdavPaths.withoutTrailingSlash(WebdavPaths.normalize(op, "path", path));
        if (options.depth() < 1 || options.depth() > server.settings().getMaxListDepth()) {
            throw new WebdavConnectorException(op + ": parameter 'depth' must be between 1 and "
                    + server.settings().getMaxListDepth() + " (max-list-depth)");
        }
        int cap = (int) Math.min(options.maxEntries(), server.settings().getMaxListEntries());
        List<Entry> entries = new ArrayList<>();
        Deque<String[]> queue = new ArrayDeque<>();
        queue.add(new String[] {root, "1"});
        int counted = 0;
        boolean truncated = false;
        boolean first = true;
        skipped = 0;
        scan:
        while (!queue.isEmpty()) {
            String[] next = queue.poll();
            String directory = next[0];
            int level = Integer.parseInt(next[1]);
            List<Entry> children = children(op, directory, first, root);
            first = false;
            for (Entry child : children) {
                boolean descend = child.type() == EntryType.DIRECTORY
                        && level < options.depth()
                        && options.descend().test(child);
                boolean matches = options.types().contains(child.type())
                        && options.filter().test(child);
                if (!descend && !matches) {
                    continue;
                }
                if (counted >= cap) {
                    truncated = true;
                    break scan;
                }
                counted++;
                if (matches) {
                    entries.add(child);
                }
                if (descend) {
                    queue.add(new String[] {child.path(), Integer.toString(level + 1)});
                }
            }
        }
        if (skipped > 0) {
            LOG.warn(
                    "{} on server '{}': {} entries were left out because their names have control characters, "
                            + "backslashes or an encoded slash",
                    op,
                    server.name(),
                    skipped);
        }
        return new ListResult(root, entries, truncated, skipped);
    }

    /**
     * Describes one entry.
     *
     * @return the entry, or {@code null} when it does not exist
     */
    public Entry stat(String path) {
        return stat("webdav-stat", WebdavPaths.normalize("webdav-stat", "path", path));
    }

    /** Whether the path exists. */
    public boolean exists(String path) {
        return stat(path) != null;
    }

    /**
     * Creates a collection.
     *
     * @param parents create missing ancestors too
     * @return {@code true} if it was created, {@code false} if the collection existed already
     */
    public boolean mkcol(String path, boolean parents) {
        String op = "webdav-mkcol";
        return mkcol(op, WebdavPaths.withoutTrailingSlash(WebdavPaths.normalize(op, "path", path)), parents);
    }

    /** Moves (renames) a file or collection. */
    public TransferResult move(String source, String target, boolean createParents, boolean overwrite) {
        return transfer("webdav-move", "MOVE", source, target, createParents, overwrite);
    }

    /** Copies a file or collection. */
    public TransferResult copy(String source, String target, boolean createParents, boolean overwrite) {
        return transfer("webdav-copy", "COPY", source, target, createParents, overwrite);
    }

    /**
     * Deletes a file or a collection with everything below it.
     *
     * @param recursive must be {@code true} to delete a collection
     * @param ignoreMissing a missing path is not a failure
     * @return {@code true} if something was deleted, {@code false} if the path was missing
     */
    public boolean delete(String path, boolean recursive, boolean ignoreMissing) {
        return delete(path, recursive, ignoreMissing, null);
    }

    /**
     * Like {@link #delete(String, boolean, boolean)}, and only if the entity tag is still {@code ifMatch} (a
     * strong tag; {@code null} for no condition). A changed file fails the call with status 412.
     */
    public boolean delete(String path, boolean recursive, boolean ignoreMissing, String ifMatch) {
        String op = "webdav-delete";
        String target = WebdavPaths.withoutTrailingSlash(WebdavPaths.normalize(op, "path", path));
        if (target.equals("/")) {
            throw new WebdavConnectorException(op + ": the base collection itself cannot be deleted");
        }
        Entry existing = stat(op, target);
        if (existing == null) {
            return missing(op, ignoreMissing);
        }
        if (existing.type() == EntryType.DIRECTORY && !recursive) {
            throw new WebdavConnectorException(op + " on server '" + server.name()
                    + "': the path is a collection; set recursive=true to delete it with everything below");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (ifMatch != null) {
            headers.put("If-Match", ifMatch);
        }
        Response response =
                request(op, "DELETE", target, headers, null, server.settings().getMaxResponseBytes());
        if (response.status == 404) {
            return missing(op, ignoreMissing);
        }
        requireConfirmed(op, response, 200, 204);
        return true;
    }

    // ---- building blocks --------------------------------------------------------------------------

    private WebdavConnectorException missingSource(String op) {
        return new WebdavConnectorException(op + " on server '" + server.name() + "': not found (HTTP 404)", 404, null);
    }

    private boolean missing(String op, boolean ignoreMissing) {
        if (ignoreMissing) {
            return false;
        }
        throw new WebdavConnectorException(op + " on server '" + server.name() + "': not found (HTTP 404)", 404, null);
    }

    private Entry stat(String op, String path) {
        String normalized = WebdavPaths.withoutTrailingSlash(path);
        Response response = propfind(op, normalized, "0", false);
        if (response.status == 404) {
            return null;
        }
        requireExactly(op, response, 207);
        List<Entry> entries = entries(op, URI.create(urlOf(normalized, false)), response, normalized);
        for (Entry entry : entries) {
            if (entry.path().equals(normalized)) {
                return entry;
            }
        }
        throw new WebdavConnectorException(
                op + " on server '" + server.name() + "': the server's answer does not describe the requested entry");
    }

    /** The entries below {@code directory}; {@code root} is the listed path, for the relative paths. */
    private List<Entry> children(String op, String directory, boolean isRoot, String root) {
        Response response = propfind(op, directory, "1", true);
        if (response.status == 400 || response.status == 404) {
            // a file requested as a collection is answered like a missing path: ask what it is
            Entry existing = stat(op, directory);
            if (existing == null) {
                throw new WebdavConnectorException(
                        op + " on server '" + server.name() + "': not found (HTTP 404)", 404, null);
            }
            if (existing.type() != EntryType.DIRECTORY) {
                throw new WebdavConnectorException(
                        op + " on server '" + server.name() + "': the path is not a collection");
            }
        }
        requireExactly(op, response, 207);
        List<Entry> all = entries(op, URI.create(urlOf(directory, true)), response, root);
        List<Entry> children = new ArrayList<>();
        boolean sawSelf = false;
        for (Entry entry : all) {
            if (entry.path().equals(directory)) {
                sawSelf = true;
                if (entry.type() != EntryType.DIRECTORY) {
                    throw new WebdavConnectorException(
                            op + " on server '" + server.name() + "': the path is not a collection");
                }
            } else {
                String prefix = directory.equals("/") ? "/" : directory + "/";
                if (!entry.path().startsWith(prefix)) {
                    throw new WebdavConnectorException(op + " on server '" + server.name()
                            + "': the server's answer lists an entry that is not below the requested collection");
                }
                children.add(entry);
            }
        }
        if (!sawSelf && isRoot && children.isEmpty()) {
            // an answer without the collection itself and without children is not a listing
            throw new WebdavConnectorException(op + " on server '" + server.name()
                    + "': the server's answer does not describe the requested collection");
        }
        return children;
    }

    private Response propfind(String op, String path, String depth, boolean collection) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Depth", depth);
        headers.put("Content-Type", "application/xml; charset=utf-8");
        return follow(
                op,
                "PROPFIND",
                urlOf(path, collection),
                headers,
                PROPFIND_BODY.getBytes(StandardCharsets.UTF_8),
                server.settings().getMaxResponseBytes());
    }

    private List<Entry> entries(String op, URI requestUri, Response response, String listedRoot) {
        List<DavResponse> parsed;
        try {
            parsed = MultiStatusParser.parse(response.body, server.settings().getMaxXmlDepth());
        } catch (WebdavConnectorException e) {
            throw new WebdavConnectorException(op + " on server '" + server.name() + "': " + e.getMessage(), e);
        }
        String basePath = server.base().getPath();
        List<Entry> entries = new ArrayList<>();
        for (DavResponse item : parsed) {
            if (item.status() >= 300) {
                throw new WebdavConnectorException(
                        op + " on server '" + server.name() + "': the listing reports an error (HTTP " + item.status()
                                + ")",
                        item.status(),
                        null);
            }
            URI resolved;
            try {
                resolved = requestUri.resolve(item.href());
            } catch (IllegalArgumentException e) {
                // an unencoded backslash, space or control character: a name no operation can address
                skipped++;
                continue;
            }
            if (!sameOrigin(server.base(), resolved)) {
                throw new WebdavConnectorException(
                        op + " on server '" + server.name() + "': the server's answer lists an entry of another host");
            }
            String rawPath = resolved.getRawPath();
            // strict: URI.getPath() would turn bad UTF-8 (a Latin-1 name) into U+FFFD, a different name
            String path = rawPath == null ? null : WebdavPaths.decodeStrict(rawPath);
            if (rawPath != null && path == null) {
                skipped++;
                continue;
            }
            if (path == null || !(path.startsWith(basePath) || (path + "/").equals(basePath))) {
                throw new WebdavConnectorException(op + " on server '" + server.name()
                        + "': the server's answer lists an entry outside the base URL");
            }
            String relative = path.length() < basePath.length() ? "" : path.substring(basePath.length());
            if (relative.contains("//") || hasDotSegment(relative)) {
                throw new WebdavConnectorException(op + " on server '" + server.name()
                        + "': the server's answer lists an entry with an unusable path");
            }
            String baseRaw = server.base().getRawPath();
            String rawRelative =
                    baseRaw != null && rawPath.startsWith(baseRaw) ? rawPath.substring(baseRaw.length()) : rawPath;
            if (WebdavPaths.hasUnusableCharacter(relative)
                    || rawRelative.toLowerCase(Locale.ROOT).contains("%2f")) {
                // a name that no operation of this connector can address: left out, counted, never reported
                skipped++;
                continue;
            }
            String entryPath = WebdavPaths.withoutTrailingSlash("/" + relative);
            boolean directory = item.collection() || path.endsWith("/");
            String name = WebdavPaths.name(entryPath);
            String rootPrefix = listedRoot.equals("/") ? "/" : listedRoot + "/";
            String relativeToRoot = entryPath.startsWith(rootPrefix) ? entryPath.substring(rootPrefix.length()) : name;
            Map<String, String> props = item.props();
            entries.add(new Entry(
                    name,
                    entryPath,
                    relativeToRoot,
                    directory ? EntryType.DIRECTORY : EntryType.FILE,
                    directory ? Long.valueOf(0L) : size(op, props.get("getcontentlength")),
                    modified(op, props.get("getlastmodified")),
                    validEtag(props.get("getetag")),
                    props.get("getcontenttype")));
        }
        return entries;
    }

    /**
     * The entity tag if it has the syntax of RFC 7232 section 2.3 (optional {@code W/}, then a quoted string of
     * visible ASCII) and at most {@value #MAX_ETAG_LENGTH} characters, else {@code null}. A value that is not
     * checked can carry a line break into an {@code If-Match} header.
     */
    static String validEtag(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_ETAG_LENGTH) {
            return null;
        }
        int start = value.startsWith("W/") ? 2 : 0;
        int end = value.length() - 1;
        if (end - start < 1 || value.charAt(start) != '"' || value.charAt(end) != '"') {
            return null;
        }
        for (int i = start + 1; i < end; i++) {
            char c = value.charAt(i);
            if (c == 0x21 || (c >= 0x23 && c <= 0x7e)) {
                continue;
            }
            return null;
        }
        return value;
    }

    private static boolean hasDotSegment(String relative) {
        for (String segment : relative.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /** The reported size, {@code null} when the server reports none (a size is never guessed). */
    private Long size(String op, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            long size = Long.parseLong(text);
            if (size < 0) {
                throw new NumberFormatException();
            }
            return size;
        } catch (NumberFormatException e) {
            throw new WebdavConnectorException(
                    op + " on server '" + server.name() + "': the server's answer has a size that is no number");
        }
    }

    private Instant modified(String op, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant();
        } catch (DateTimeParseException e) {
            throw new WebdavConnectorException(op + " on server '" + server.name()
                    + "': the server's answer has a modification time that is no RFC 1123 date");
        }
    }

    private Instant lastModified(String op, HttpHeaders headers) {
        return headers.firstValue("Last-Modified")
                .map(value -> modified(op, value))
                .orElse(null);
    }

    private boolean mkcol(String op, String path, boolean parents) {
        if (path.equals("/")) {
            return false;
        }
        Response response = request(
                op, "MKCOL", path + "/", Map.of(), null, server.settings().getMaxResponseBytes());
        if (response.status == 409 && parents) {
            createAncestors(op, path);
            response = request(
                    op, "MKCOL", path + "/", Map.of(), null, server.settings().getMaxResponseBytes());
        }
        if (response.status == 201) {
            return true;
        }
        if (response.status == 405 || response.status == 400) {
            // an existing collection answers 405; a file requested as a collection may answer 400
            Entry existing = stat(op, path);
            if (existing != null && existing.type() == EntryType.DIRECTORY) {
                return false;
            }
            throw new WebdavConnectorException(
                    op + " on server '" + server.name() + "': the path exists and is not a collection, or the server "
                            + "does not allow MKCOL here (HTTP " + response.status + ")",
                    response.status,
                    null);
        }
        requireConfirmed(op, response, 201);
        return true;
    }

    /**
     * Makes sure the parent collection of {@code target} exists, creating missing ancestors. Done up
     * front because servers differ in how they answer a MOVE or COPY into a missing parent (Apache
     * mod_dav answers 500, RFC 4918 asks for 409). A parent that exists answers 405 to MKCOL, which is
     * accepted; a file in its place makes the following request fail.
     */
    private void ensureParents(String op, String target) {
        String parent = WebdavPaths.parent(target);
        if (parent.equals("/")) {
            return;
        }
        Response response = request(
                op, "MKCOL", parent + "/", Map.of(), null, server.settings().getMaxResponseBytes());
        if (response.status == 409) {
            createAncestors(op, parent);
            response = request(
                    op, "MKCOL", parent + "/", Map.of(), null, server.settings().getMaxResponseBytes());
        }
        if (response.status != 405) {
            requireConfirmed(op, response, 201);
        }
    }

    /** Creates the ancestors of {@code path} (not {@code path} itself), those that exist are left alone. */
    private void createAncestors(String op, String path) {
        List<String> segments = WebdavPaths.segments(path);
        String current = "";
        for (int i = 0; i < segments.size() - 1; i++) {
            current = current + "/" + segments.get(i);
            ensureCollection(op, current);
        }
    }

    private void ensureCollection(String op, String path) {
        Response response = request(
                op, "MKCOL", path + "/", Map.of(), null, server.settings().getMaxResponseBytes());
        if (response.status != 405) {
            requireConfirmed(op, response, 201);
        }
    }

    private TransferResult transfer(
            String op, String method, String source, String target, boolean createParents, boolean overwrite) {
        String from = WebdavPaths.normalize(op, "source", source);
        String to = WebdavPaths.normalize(op, "target", target);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Destination", urlOf(to, false));
        headers.put("Overwrite", overwrite ? "T" : "F");
        if (createParents) {
            // a missing source must not leave empty parent collections behind
            if (stat(op, from) == null) {
                throw missingSource(op);
            }
            ensureParents(op, to);
        }
        Response response =
                request(op, method, from, headers, null, server.settings().getMaxResponseBytes());
        if (response.status == 207) {
            throw new WebdavConnectorException(
                    op + " on server '" + server.name() + "': the server could not " + method.toLowerCase(Locale.ROOT)
                            + " every resource (HTTP 207 multi-status); the target may be incomplete",
                    207,
                    null);
        }
        requireConfirmed(op, response, 200, 201, 204);
        return new TransferResult(from, to, created(op, response), etag(op, response));
    }

    // ---- reading what a confirmed change reports (ERR-9) -------------------------------------------

    private Boolean created(String op, Response response) {
        if (response.status == 201) {
            return Boolean.TRUE;
        }
        if (response.status == 200 || response.status == 204) {
            return Boolean.FALSE;
        }
        LOG.warn(
                "{} on server '{}': the change was confirmed with HTTP {}, which does not say whether the target was "
                        + "created; result 'created' is set to null",
                op,
                server.name(),
                response.status);
        return null;
    }

    private String etag(String op, Response response) {
        String raw = response.headers.firstValue("ETag").orElse(null);
        if (raw == null) {
            return null;
        }
        String etag = readableEtag(response.headers);
        if (etag == null) {
            LOG.warn(
                    "{} on server '{}': the change was confirmed but its ETag header cannot be read (longer than {} "
                            + "characters or not printable ASCII); result 'etag' is set to null",
                    op,
                    server.name(),
                    MAX_ETAG_LENGTH);
        }
        return etag;
    }

    /** The {@code ETag} header if it is printable ASCII of at most {@value #MAX_ETAG_LENGTH} characters. */
    private static String readableEtag(HttpHeaders headers) {
        return validEtag(headers.firstValue("ETag").orElse(null));
    }

    // ---- HTTP -------------------------------------------------------------------------------------

    /** The absolute URL of a normalized path; a collection URL ends in {@code /}. */
    private String urlOf(String normalizedPath, boolean collection) {
        String encoded = WebdavPaths.encode(normalizedPath);
        if (encoded.isEmpty()) {
            return server.base().toString();
        }
        if (collection && !encoded.endsWith("/")) {
            encoded = encoded + "/";
        }
        return server.base().toString() + encoded;
    }

    private Response request(
            String op, String method, String path, Map<String, String> headers, byte[] body, long maxBody) {
        return follow(op, method, urlOf(path, path.endsWith("/")), headers, body, maxBody);
    }

    /** Sends the request and follows redirects within the same origin, at most {@code max-redirects}. */
    private Response follow(
            String op, String method, String url, Map<String, String> headers, byte[] body, long maxBody) {
        URI current = URI.create(url);
        for (int redirects = 0; ; redirects++) {
            Response response = send(op, method, current, headers, body, maxBody);
            if (response.status == 301 || response.status == 302 || response.status == 307 || response.status == 308) {
                if (redirects >= server.settings().getMaxRedirects()) {
                    throw new WebdavConnectorException(
                            op + " on server '" + server.name() + "': too many redirects (max-redirects)",
                            response.status,
                            null);
                }
                String location = response.headers.firstValue("Location").orElse(null);
                URI target = null;
                if (location != null) {
                    try {
                        target = current.resolve(location);
                    } catch (IllegalArgumentException e) {
                        target = null;
                    }
                }
                if (target == null) {
                    throw new WebdavConnectorException(
                            op + " on server '" + server.name() + "': the server sent a redirect without a usable "
                                    + "Location (HTTP " + response.status + ")",
                            response.status,
                            null);
                }
                if (!sameOrigin(current, target)) {
                    throw new WebdavConnectorException(
                            op + " on server '" + server.name() + "': the server redirected to another scheme, host "
                                    + "or port, which is refused (HTTP " + response.status + ")",
                            response.status,
                            null);
                }
                current = target;
                continue;
            }
            return response;
        }
    }

    private Response send(String op, String method, URI uri, Map<String, String> headers, byte[] body, long maxBody) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw WebdavConnectorException.transientFailure(
                    op + " on server '" + server.name() + "': the operation exceeded max-call-duration", null);
        }
        Duration timeout =
                Duration.ofNanos(Math.min(remaining, server.requestTimeout().toNanos()));
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Authorization", server.authorization())
                .method(
                        method,
                        body == null
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(builder::header);
        CompletableFuture<HttpResponse<byte[]>> future =
                server.client().sendAsync(builder.build(), new BoundedBodyHandler(maxBody));
        try {
            HttpResponse<byte[]> response = future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw WebdavConnectorException.transientFailure(
                    op + " on server '" + server.name()
                            + "': no complete answer within request-timeout or max-call-duration",
                    null);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new WebdavConnectorException(op + " on server '" + server.name() + "': interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BoundedBodyHandler.TooLarge) {
                throw new WebdavFileTooLargeException(op + " on server '" + server.name()
                        + "': the answer is larger than the limit (max-download-bytes, the call's maxSize, or "
                        + "max-response-bytes), nothing was read beyond it");
            }
            if (cause instanceof HttpTimeoutException) {
                throw WebdavConnectorException.transientFailure(
                        op + " on server '" + server.name()
                                + "': no complete answer within request-timeout or max-call-duration",
                        null);
            }
            // the cause's message can carry the URL or text of the answer: only its class and stack trace are chained
            throw WebdavConnectorException.transientFailure(
                    op + " on server '" + server.name() + "': the request failed ("
                            + (cause == null ? "unknown" : cause.getClass().getSimpleName()) + ")",
                    new RedactedCause(cause));
        }
    }

    /** The answer must be one of {@code accepted}. Used where a different 2xx would be a different result. */
    private void requireExactly(String op, Response response, int... accepted) {
        for (int status : accepted) {
            if (response.status == status) {
                return;
            }
        }
        throw failure(op, response);
    }

    /**
     * The server confirmed the change: one of {@code expected}, or any other 2xx except 207, which
     * reports per-resource results and so does not confirm that every resource was changed. An
     * unexpected 2xx is a confirmation too: the call is not failed after the change.
     */
    private void requireConfirmed(String op, Response response, int... expected) {
        for (int status : expected) {
            if (response.status == status) {
                return;
            }
        }
        if (response.status >= 200 && response.status < 300 && response.status != 207) {
            return;
        }
        throw failure(op, response);
    }

    private WebdavConnectorException failure(String op, Response response) {
        return new WebdavConnectorException(
                op + " on server '" + server.name() + "': HTTP " + response.status + " " + reason(response.status),
                response.status,
                null);
    }

    private static String reason(int status) {
        return switch (status) {
            case 207 -> "(multi-status: not every resource was changed)";
            case 400 -> "(bad request)";
            case 401 -> "(authentication failed)";
            case 403 -> "(forbidden)";
            case 404 -> "(not found)";
            case 405 -> "(method not allowed: the path exists, or the server does not offer WebDAV here)";
            case 409 -> "(conflict: a parent collection is missing)";
            case 412 -> "(precondition failed: the target exists or the file changed)";
            case 413 -> "(the server refuses a body this large)";
            case 415 -> "(unsupported media type)";
            case 423 -> "(locked)";
            case 424 -> "(failed dependency)";
            case 429 -> "(too many requests)";
            case 500 -> "(server error)";
            case 501 -> "(not implemented by the server)";
            case 502 -> "(bad gateway)";
            case 503 -> "(service unavailable)";
            case 504 -> "(gateway timeout)";
            case 507 -> "(insufficient storage)";
            default -> "(unexpected status)";
        };
    }

    private static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost() != null
                && b.getHost() != null
                && a.getHost().equalsIgnoreCase(b.getHost())
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
}
