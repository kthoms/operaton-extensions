/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.internal;

import io.github.kthoms.operaton.connector.confluence.ConfluenceApiException;
import io.github.kthoms.operaton.connector.confluence.ConfluenceClient;
import io.github.kthoms.operaton.connector.confluence.ConfluenceException;
import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.ConfluenceResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations of the connector, one per connector id. Each reads its parameters with {@link
 * ConfluenceParams}, calls Confluence through the {@link ConfluenceClient} of the selected instance and returns the
 * response parameters. Not API apart from {@link #id()} and the {@code execute} methods.
 */
public enum ConfluenceAction {
    CREATE_PAGE("confluence-create-page", Set.of("space", "title", "body", "bodyFormat", "parentId")) {
        @Override
        Map<String, Object> run(ConfluenceClient client, ConfluenceParams p, IntConsumer guard) {
            String space = p.space("space");
            String title = p.requiredString("title");
            String body = storage(p, "body", true);
            String parentId = p.has("parentId") ? p.pageId("parentId") : null;
            Map<String, Object> request = new LinkedHashMap<>();
            String path;
            if (client.isCloud()) {
                request.put("spaceId", spaceId(client, space));
                request.put("status", "current");
                request.put("title", title);
                if (parentId != null) {
                    request.put("parentId", parentId);
                }
                request.put("body", Map.of("representation", "storage", "value", body));
                path = client.v2("/pages");
            } else {
                request.put("type", "page");
                request.put("title", title);
                request.put("space", Map.of("key", space));
                if (parentId != null) {
                    request.put("ancestors", List.of(Map.of("id", parentId)));
                }
                request.put("body", Map.of("storage", Map.of("representation", "storage", "value", body)));
                path = client.content("/content");
            }
            guardResult(guard, client, title, null);
            Map<String, Object> created = confirmed(client.post("page", path, request), id);
            Map<String, Object> out = new HashMap<>();
            put(out, "pageId", PageView.optText(created, "id"));
            put(out, "title", PageView.optText(created, "title"));
            put(out, "version", PageView.optVersion(created));
            put(out, "pageUrl", PageView.optUrl(client, created));
            return warnIfIncomplete(out, id, "pageId", "title", "version", "pageUrl");
        }
    },
    GET_PAGE("confluence-get-page", Set.of("pageId")) {
        @Override
        Map<String, Object> run(ConfluenceClient client, ConfluenceParams p, IntConsumer guard) {
            String pageId = p.pageId("pageId");
            return PageView.detail(client, fetch(client, pageId));
        }
    },
    UPDATE_PAGE(
            "confluence-update-page", Set.of("pageId", "title", "body", "bodyFormat", "version", "versionMessage")) {
        @Override
        Map<String, Object> run(ConfluenceClient client, ConfluenceParams p, IntConsumer guard) {
            String pageId = p.pageId("pageId");
            String title = p.has("title") ? p.requiredString("title") : null;
            String body = p.has("body") ? storage(p, "body", false) : null;
            Integer expected = p.intValue("version");
            if (title == null && body == null) {
                throw new ConfluenceException(id + ": no change; give at least one of 'title' and 'body'");
            }
            if (expected != null && expected < 1) {
                throw new ConfluenceException(id + ": parameter 'version' must be at least 1, was " + expected);
            }
            long current;
            if (title == null || body == null || expected == null) {
                Map<String, Object> page = fetch(client, pageId);
                current = PageView.version(page);
                if (expected != null && expected != current) {
                    throw new ConfluenceApiException(
                            id + " on Confluence instance '" + client.name() + "' (page " + pageId
                                    + "): version conflict: the page is at version " + current
                                    + ", not at the expected "
                                    + expected + "; read it again and apply the change to the current version",
                            409,
                            List.of(),
                            null);
                }
                if (title == null) {
                    title = PageView.text(page, "title", "the page");
                }
                if (body == null) {
                    body = PageView.storageBody(page);
                    if (body == null) {
                        throw new ConfluenceException("Confluence answered the page without 'body.storage.value'");
                    }
                }
            } else {
                current = expected;
            }
            Map<String, Object> version = new LinkedHashMap<>();
            version.put("number", current + 1);
            if (p.has("versionMessage")) {
                version.put("message", p.requiredString("versionMessage"));
            }
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("id", pageId);
            request.put("title", title);
            request.put("version", version);
            String path;
            if (client.isCloud()) {
                request.put("status", "current");
                request.put("body", Map.of("representation", "storage", "value", body));
                path = client.v2("/pages/" + Uris.segment(pageId));
            } else {
                request.put("type", "page");
                request.put("body", Map.of("storage", Map.of("representation", "storage", "value", body)));
                path = client.content("/content/" + Uris.segment(pageId));
            }
            guardResult(guard, client, title, pageId);
            Map<String, Object> updated;
            try {
                updated = confirmed(client.put("page " + pageId, path, request, Map.of()), id);
            } catch (ConfluenceApiException e) {
                if (e.getHttpStatus() == 409) {
                    throw new ConfluenceApiException(
                            id + " on Confluence instance '" + client.name() + "' (page " + pageId
                                    + "): version conflict (HTTP 409): the page was changed in the meantime;"
                                    + " read the page again and retry with its current version",
                            409,
                            e.getErrorCodes(),
                            e.getRetryAfter(),
                            e);
                }
                throw e;
            }
            Map<String, Object> out = new HashMap<>();
            out.put("pageId", pageId);
            put(out, "title", PageView.optText(updated, "title"));
            put(out, "version", PageView.optVersion(updated));
            put(out, "pageUrl", PageView.optUrl(client, updated));
            out.put("updated", true);
            return warnIfIncomplete(out, id, "title", "version", "pageUrl");
        }
    },
    SEARCH("confluence-search", Set.of("cql", "cqlParameters", "maxResults")) {
        @Override
        Map<String, Object> run(ConfluenceClient client, ConfluenceParams p, IntConsumer guard) {
            String cql = Cql.bind(p.requiredString("cql"), p.map("cqlParameters"));
            Integer requestedMax = p.intValue("maxResults");
            int max = requestedMax == null ? DEFAULT_MAX_RESULTS : requestedMax;
            if (max < 1 || max > MAX_RESULTS_LIMIT) {
                throw new ConfluenceException(
                        id + ": parameter 'maxResults' must be between 1 and " + MAX_RESULTS_LIMIT + ", was " + max);
            }
            List<Map<String, Object>> results = new ArrayList<>();
            if (client.isCloud()) {
                return searchOutput(results, searchCloud(client, cql, max, results));
            }
            boolean truncated;
            while (true) {
                // Once max results are read one more entry is asked for when Confluence did not say whether there
                // are more: the answer of a full page does not tell, a probe of one entry does.
                boolean probe = results.size() >= max;
                int want = probe ? 1 : Math.min(PAGE_SIZE, max - results.size());
                Map<String, String> query = new LinkedHashMap<>();
                query.put("cql", cql);
                query.put("expand", "space,version");
                query.put("start", String.valueOf(results.size()));
                query.put("limit", String.valueOf(want));
                Map<String, Object> page = client.get("search", client.content("/content/search"), query)
                        .object();
                if (!(page.get("results") instanceof List<?> list)) {
                    throw new ConfluenceException("Confluence answered the search without a 'results' list");
                }
                if (probe) {
                    truncated = !list.isEmpty();
                    break;
                }
                for (Object entry : list) {
                    if (!(entry instanceof Map<?, ?>)) {
                        throw new ConfluenceException(
                                "Confluence answered the search with an entry that is not content");
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> content = (Map<String, Object>) entry;
                    results.add(PageView.brief(client, content));
                }
                if (list.isEmpty()) {
                    truncated = false;
                    break;
                }
                // Data Center answers with start, limit, size and _links.next (present only when more
                // results follow); totalSize is there on some. Either says whether there is more. Without either, a
                // page shorter than asked is the last one, a full page is followed up (at max by a probe).
                boolean hasNext = page.get("_links") instanceof Map<?, ?> links
                        && links.get("next") instanceof String next
                        && !next.isBlank();
                Object total = page.get("totalSize");
                boolean known = hasNext || total instanceof Number;
                boolean more = hasNext || total instanceof Number n && n.longValue() > results.size();
                if (known && !more) {
                    truncated = false;
                    break;
                }
                if (!known && list.size() < want) {
                    truncated = false;
                    break;
                }
                if (results.size() >= max && known) {
                    truncated = true;
                    break;
                }
            }
            return searchOutput(results, truncated);
        }
    },
    ADD_COMMENT("confluence-add-comment", Set.of("pageId", "comment", "bodyFormat")) {
        @Override
        Map<String, Object> run(ConfluenceClient client, ConfluenceParams p, IntConsumer guard) {
            String pageId = p.pageId("pageId");
            String body = Storage.toStorage(id, p.string("bodyFormat"), p.requiredString("comment"));
            Map<String, Object> request = new LinkedHashMap<>();
            String path;
            if (client.isCloud()) {
                request.put("pageId", pageId);
                request.put("body", Map.of("representation", "storage", "value", body));
                path = client.v2("/footer-comments");
            } else {
                request.put("type", "comment");
                request.put("container", Map.of("id", pageId, "type", "page"));
                request.put("body", Map.of("storage", Map.of("representation", "storage", "value", body)));
                path = client.content("/content");
            }
            guardShortResult(guard, pageId, null);
            Map<String, Object> created = confirmed(client.post("page comment " + pageId, path, request), id);
            Map<String, Object> out = new HashMap<>();
            out.put("pageId", pageId);
            put(out, "commentId", PageView.optText(created, "id"));
            return warnIfIncomplete(out, id, "commentId");
        }
    },
    ADD_ATTACHMENT(
            "confluence-add-attachment",
            Set.of("pageId", "fileName", "content", "contentType", "comment", "minorEdit")) {
        @Override
        Map<String, Object> run(ConfluenceClient client, ConfluenceParams p, IntConsumer guard) {
            String pageId = p.pageId("pageId");
            String fileName = p.requiredString("fileName");
            if (fileName.length() > 255 || fileName.contains("/") || fileName.contains("\\")) {
                throw new ConfluenceException(
                        id + ": parameter 'fileName' must be a file name of at most 255 characters without a path");
            }
            String contentType = p.has("contentType") ? p.requiredString("contentType") : "application/octet-stream";
            if (!MEDIA_TYPE.matcher(contentType).matches()) {
                throw new ConfluenceException(
                        id + ": parameter 'contentType' is not a media type such as application/pdf");
            }
            byte[] content = p.bytes("content", MAX_ATTACHMENT_BYTES);
            Map<String, String> fields = new LinkedHashMap<>();
            if (p.has("comment")) {
                fields.put("comment", p.requiredString("comment"));
            }
            if (p.has("minorEdit")) {
                fields.put("minorEdit", String.valueOf(p.bool("minorEdit", true)));
            }
            guardShortResult(guard, pageId, fileName);
            Map<String, Object> answer = confirmed(
                    client.upload(
                            "page attachment " + pageId,
                            client.content("/content/" + Uris.segment(pageId) + "/child/attachment"),
                            fileName,
                            contentType,
                            content,
                            fields),
                    id);
            Map<String, Object> attachment = Map.of();
            if (answer.get("results") instanceof List<?> results
                    && results.size() == 1
                    && results.get(0) instanceof Map<?, ?> first) {
                attachment = castObject(first);
            }
            Map<String, Object> out = new HashMap<>();
            out.put("pageId", pageId);
            out.put("size", content.length);
            put(out, "attachmentId", PageView.optText(attachment, "id"));
            put(out, "fileName", PageView.optText(attachment, "title"));
            return warnIfIncomplete(out, id, "attachmentId", "fileName");
        }
    };

    private static final Logger LOG = LoggerFactory.getLogger(ConfluenceAction.class);
    private static final int DEFAULT_MAX_RESULTS = 50;
    private static final int MAX_RESULTS_LIMIT = 1000;
    private static final int PAGE_SIZE = 50;
    /** The path a Cloud search's {@code _links.next} must address (below the web root {@code /wiki}). */
    private static final String SEARCH_LINK = "/rest/api/content/search";
    /** The largest attachment the connector uploads: the content is held in memory. */
    public static final int MAX_ATTACHMENT_BYTES = 25 * 1024 * 1024;

    private static final Pattern MEDIA_TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+");
    private static final Set<String> BPMN_ERROR_KINDS = Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT");

    /** Holder, because enum constants are constructed before the static fields of the enum itself are set. */
    private static final class Common {
        static final Set<String> PARAMETERS = Set.of("instance", "bpmnErrorOn");
    }

    final String id;
    private final Set<String> parameters;

    ConfluenceAction(String id, Set<String> parameters) {
        this.id = id;
        Set<String> all = new LinkedHashSet<>(parameters);
        all.addAll(Common.PARAMETERS);
        this.parameters = Set.copyOf(all);
    }

    /** The connector id, for example {@code confluence-create-page}. */
    public String id() {
        return id;
    }

    /** Whether the operation changes something in Confluence (everything except reading a page and searching). */
    public boolean changesConfluence() {
        return this != GET_PAGE && this != SEARCH;
    }

    /** The parameter names this operation accepts (its own and the common ones). */
    public Set<String> parameters() {
        return parameters;
    }

    /** Runs the action against the registry of the current engine, as a connector: unknown parameters fail. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        ConfluenceInstanceRegistry registry = ConfluenceInstanceRegistry.current();
        int limit = registry.stringVariableLimit();
        // A connector cannot convert a long text (see the README): a result that might exceed the limit would fail
        // the job after Confluence applied the change, and the retry would repeat it. Refused before the call.
        return execute(registry, parameters, true, longest -> {
            if (longest > limit) {
                throw new ConfluenceException("Refused the Confluence operation '" + id + "' before the call: the"
                        + " result may hold a text of up to " + longest + " characters and the string-variable-limit"
                        + " is only " + limit + "; a connector cannot store a longer text, and a failure to store the"
                        + " result after Confluence changed something would make every retry repeat the change. Use"
                        + " the delegate, or raise the string-variable-limit to at least " + longest
                        + " (at most " + LongText.MAX_STRING_VARIABLE_LIMIT + ").");
            }
        });
    }

    /**
     * Runs the action against {@code registry}; the instance comes from the {@code instance} parameter.
     *
     * @param strict whether names outside {@link #parameters()} fail the call: connectors are strict, a
     *     delegate reads from all local variables and is not
     * @throws BpmnError when Confluence answers with a failure that {@code bpmnErrorOn} selects
     * @throws ConfluenceException for every other failure
     */
    public Map<String, Object> execute(
            ConfluenceInstanceRegistry registry, Map<String, Object> parameters, boolean strict) {
        return execute(registry, parameters, strict, longest -> {});
    }

    /**
     * Runs the action; {@code guard} is called with an upper bound of the longest text the result may hold, right
     * before an operation sends its change to Confluence (never for a read, never after the change), and refuses by
     * throwing.
     */
    public Map<String, Object> execute(
            ConfluenceInstanceRegistry registry, Map<String, Object> parameters, boolean strict, IntConsumer guard) {
        ConfluenceParams params = new ConfluenceParams(id, parameters);
        params.check(this.parameters, strict);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        ConfluenceClient client = registry.instance(params.string("instance")).forOperation();
        try {
            return run(client, params, guard);
        } catch (ConfluenceApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        } catch (ConfluenceException e) {
            if (e.getMessage() == null
                    || e.getMessage().startsWith(id)
                    || e.getMessage().startsWith("Confluence instance")
                    || e.getMessage().contains("Confluence instance '" + client.name() + "'")) {
                throw e;
            }
            Object pageId = parameters.get("pageId");
            String page = this.parameters.contains("pageId") && pageId != null ? " (page " + pageId + ")" : "";
            throw new ConfluenceException(
                    id + " on Confluence instance '" + client.name() + "'" + page + ": " + e.getMessage(), e);
        }
    }

    abstract Map<String, Object> run(ConfluenceClient client, ConfluenceParams params, IntConsumer guard);

    private Set<String> bpmnErrorOn(ConfluenceParams params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new ConfluenceException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    /**
     * The answer of a call that Confluence accepted. The change is applied once the answer is 2xx, so an answer
     * that cannot be read must not fail the job (a retry would repeat the change): it is logged and the result
     * variables stay unset.
     */
    static Map<String, Object> confirmed(ConfluenceResult result, String operation) {
        try {
            return result.object();
        } catch (ConfluenceException e) {
            LOG.warn(
                    "{}: Confluence confirmed the change (HTTP {}) but the answer cannot be read; the result"
                            + " variables stay unset: {}",
                    operation,
                    result.status(),
                    e.getMessage());
            return Map.of();
        }
    }

    private static void put(Map<String, Object> out, String name, Object value) {
        if (value != null) {
            out.put(name, value);
        }
    }

    private static Map<String, Object> searchOutput(List<Map<String, Object>> results, boolean truncated) {
        List<String> ids = results.stream().map(r -> (String) r.get("id")).toList();
        Map<String, Object> out = new HashMap<>();
        out.put("count", results.size());
        out.put("truncated", truncated);
        out.put("ids", ids);
        out.put("idsJson", Json.write(ids));
        out.put("results", results);
        out.put("resultsJson", Json.write(results));
        return out;
    }

    /**
     * Cloud pages a search by cursor: the first request has {@code cql}, {@code expand} and {@code limit}, every
     * further one is the {@code _links.next} link of the answer before (it carries the cursor and the rest of the
     * query), and no {@code _links.next} is the end. A computed {@code start} is not used: Cloud's cursor is what
     * keeps the pages free of duplicates and gaps while content changes. Entries beyond {@code max} are dropped.
     *
     * @return whether Confluence has more results than {@code max}
     */
    private static boolean searchCloud(
            ConfluenceClient client, String cql, int max, List<Map<String, Object>> results) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("cql", cql);
        query.put("expand", "space,version");
        query.put("limit", String.valueOf(Math.min(PAGE_SIZE, max)));
        String link = null;
        while (true) {
            Map<String, Object> page = (link == null
                            ? client.get("search", client.content("/content/search"), query)
                            : client.getLink("search", link, SEARCH_LINK))
                    .object();
            if (!(page.get("results") instanceof List<?> list)) {
                throw new ConfluenceException("Confluence answered the search without a 'results' list");
            }
            for (Object entry : list) {
                if (!(entry instanceof Map<?, ?>)) {
                    throw new ConfluenceException("Confluence answered the search with an entry that is not content");
                }
                if (results.size() >= max) {
                    return true;
                }
                results.add(PageView.brief(client, castObject((Map<?, ?>) entry)));
            }
            String next = page.get("_links") instanceof Map<?, ?> links
                            && links.get("next") instanceof String n
                            && !n.isBlank()
                    ? n
                    : null;
            if (next == null || list.isEmpty()) {
                return false;
            }
            if (results.size() >= max) {
                return true;
            }
            if (next.equals(link)) {
                throw new ConfluenceException(
                        "Confluence answered the search with the same next link twice; stopped instead of looping");
            }
            link = next;
        }
    }

    private static Map<String, Object> warnIfIncomplete(Map<String, Object> out, String operation, String... names) {
        List<String> missing = new ArrayList<>();
        for (String name : names) {
            if (!out.containsKey(name)) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            LOG.warn(
                    "{}: Confluence confirmed the change but its answer lacks {}; these result variables stay unset",
                    operation,
                    missing);
        }
        return out;
    }

    /**
     * Calls {@code guard} with an upper bound of the longest text a change returns, before the change is sent: the
     * texts Confluence answers (ids, titles, file names; 255 characters each), the page URL (the web root of the
     * instance, a space key of up to 255 characters, the page id, and the percent-encoded title: at most three
     * characters per UTF-8 byte of {@code title}, or 3 times 255 when the result has no page URL) and the page id,
     * which is echoed. Free text such as {@code comment} or {@code body} never comes back, so it does not count.
     */
    static void guardResult(IntConsumer guard, ConfluenceClient client, String title, String pageId) {
        int encodedTitle = title == null ? 3 * 255 : 3 * title.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        guard.accept(
                255 + client.webUrl("/").length() + 255 + 20 + encodedTitle + (pageId == null ? 0 : pageId.length()));
    }

    /**
     * The bound for add-comment and add-attachment, whose results hold only the page id (echoed), the comment or
     * attachment id and the attachment's file name, no URL and no title: 255 characters for an answered id or text,
     * or the length of the page id or of the file name sent when longer.
     */
    static void guardShortResult(IntConsumer guard, String pageId, String fileName) {
        guard.accept(Math.max(255, Math.max(pageId.length(), fileName == null ? 0 : fileName.length())));
    }

    /** The body of {@code name} in storage format; an absent body is empty when {@code allowEmpty}. */
    String storage(ConfluenceParams p, String name, boolean allowEmpty) {
        if (!p.has(name)) {
            if (allowEmpty) {
                return "";
            }
            throw new ConfluenceException(id + ": parameter '" + name + "' is required");
        }
        return Storage.toStorage(id, p.string("bodyFormat"), p.requiredString(name));
    }

    /** The page with its storage body and version. */
    static Map<String, Object> fetch(ConfluenceClient client, String pageId) {
        if (client.isCloud()) {
            return client.get(
                            "page " + pageId,
                            client.v2("/pages/" + Uris.segment(pageId)),
                            Map.of("body-format", "storage"))
                    .object();
        }
        return client.get(
                        "page " + pageId,
                        client.content("/content/" + Uris.segment(pageId)),
                        Map.of("expand", "body.storage,version,space,ancestors"))
                .object();
    }

    /** Cloud wants a numeric space id; a space key is resolved to it. */
    static String spaceId(ConfluenceClient client, String space) {
        if (space.chars().allMatch(Character::isDigit)) {
            return space;
        }
        Map<String, Object> answer = client.get("space", client.v2("/spaces"), Map.of("keys", space, "limit", "1"))
                .object();
        if (answer.get("results") instanceof List<?> results
                && results.size() == 1
                && results.get(0) instanceof Map<?, ?> found
                && found.get("id") != null) {
            return PageView.text(castObject(found), "id", "the space");
        }
        throw new ConfluenceException("The space key given to the call matches no space of the instance");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castObject(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
