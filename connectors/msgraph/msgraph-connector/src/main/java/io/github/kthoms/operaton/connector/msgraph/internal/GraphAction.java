/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.internal;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountConfig;
import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.GraphApiException;
import io.github.kthoms.operaton.connector.msgraph.GraphClient;
import io.github.kthoms.operaton.connector.msgraph.GraphDownload;
import io.github.kthoms.operaton.connector.msgraph.GraphException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The operations, shared by the connectors and the delegates: request parameters in, response
 * parameters out. Not API; the parameters and results are documented in the README, the Graph
 * requests follow the pages cited in the comments.
 */
public enum GraphAction {

    /** https://learn.microsoft.com/en-us/graph/api/user-sendmail?view=graph-rest-1.0 */
    MAIL_SEND(
            "msgraph-mail-send",
            "account",
            "bpmnErrorOn",
            "user",
            "to",
            "cc",
            "bcc",
            "replyTo",
            "subject",
            "body",
            "contentType",
            "importance",
            "saveToSentItems",
            "attachment",
            "attachmentName",
            "attachmentContentType",
            "attachments") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            GraphAccountConfig config = client.config();
            String user = user(config, p);
            List<String> to = p.stringList("to");
            if (to.size() + p.stringList("cc").size() + p.stringList("bcc").size() > MAX_RECIPIENTS) {
                throw new GraphException(id + ": more than " + MAX_RECIPIENTS + " recipients in to, cc and bcc");
            }
            if (to.isEmpty()) {
                throw new GraphException(id + ": parameter 'to' needs at least one recipient");
            }
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("subject", p.requiredString("subject"));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("contentType", p.string("contentType") == null ? "Text" : bodyType(p.string("contentType")));
            body.put("content", p.requiredString("body"));
            message.put("body", body);
            message.put("toRecipients", recipients("to", to));
            List<String> cc = p.stringList("cc");
            if (!cc.isEmpty()) {
                message.put("ccRecipients", recipients("cc", cc));
            }
            List<String> bcc = p.stringList("bcc");
            if (!bcc.isEmpty()) {
                message.put("bccRecipients", recipients("bcc", bcc));
            }
            List<String> replyTo = p.stringList("replyTo");
            if (!replyTo.isEmpty()) {
                message.put("replyTo", recipients("replyTo", replyTo));
            }
            if (p.string("importance") != null) {
                message.put(
                        "importance", choice("importance", p.string("importance"), Set.of("low", "normal", "high")));
            }
            List<Map<String, Object>> attachments = attachments(config, p);
            if (!attachments.isEmpty()) {
                message.put("attachments", attachments);
            }
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("message", message);
            if (!p.bool("saveToSentItems", true)) {
                request.put("saveToSentItems", false);
            }
            GraphClient.Response response = client.post("/users/" + Uris.segment("user", user) + "/sendMail", request);
            Map<String, Object> out = new HashMap<>();
            out.put("user", user);
            out.put("accepted", true);
            out.put("recipientCount", to.size() + cc.size() + bcc.size());
            out.put("attachmentCount", attachments.size());
            out.put("requestId", response.header("request-id").orElse(null));
            return out;
        }
    },

    /** https://learn.microsoft.com/en-us/graph/api/driveitem-put-content?view=graph-rest-1.0 */
    DRIVE_UPLOAD(
            "msgraph-drive-upload",
            "account",
            "bpmnErrorOn",
            "driveId",
            "siteId",
            "user",
            "path",
            "content",
            "contentType",
            "conflictBehavior") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            GraphAccountConfig config = client.config();
            GraphContent content =
                    GraphContent.of(id, "parameter 'content'", p.raw("content"), config.getMaxUploadBytes());
            String path = uploadPath(p.requiredString("path"), content.fileName());
            String contentType = p.string("contentType") != null
                    ? p.string("contentType")
                    : content.contentType() != null ? content.contentType() : "application/octet-stream";
            String conflict = choice(
                    "conflictBehavior",
                    p.string("conflictBehavior") == null ? "replace" : p.string("conflictBehavior"),
                    Set.of("replace", "rename", "fail"));
            String target = drive(config, p) + "/root:/" + itemPath(path) + ":/content";
            Map<String, String> query = Map.of("@microsoft.graph.conflictBehavior", conflict);
            // only an overwriting PUT may be repeated after an unknown outcome (see GraphClient#put)
            Map<String, Object> item = client.put(
                            target, query, content.bytes(), contentType, conflict.equals("replace"))
                    .created(id + ": the uploaded item");
            return itemOut(item);
        }
    },

    /** https://learn.microsoft.com/en-us/graph/api/driveitem-get-content?view=graph-rest-1.0 */
    DRIVE_DOWNLOAD(
            "msgraph-drive-download",
            "account",
            "bpmnErrorOn",
            "driveId",
            "siteId",
            "user",
            "path",
            "itemId",
            "maxSize") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            GraphAccountConfig config = client.config();
            if (p.string("path") == null && p.string("itemId") == null) {
                throw new GraphException(id + ": one of 'path' or 'itemId' is required");
            }
            String ref = itemRef(config, p);
            // process data may only lower the operator's max-download-bytes, never raise it
            long limit = config.getMaxDownloadBytes();
            if (p.longValue("maxSize") != null) {
                if (p.longValue("maxSize") <= 0) {
                    throw new GraphException(id + ": parameter 'maxSize' must be positive");
                }
                limit = Math.min(limit, p.longValue("maxSize"));
            }
            Map<String, String> select = Map.of("$select", SELECT);
            Map<String, Object> item = client.get(ref, select).object(id + ": the item metadata");
            if (!(item.get("file") instanceof Map<?, ?> file)) {
                throw new GraphException(id + ": the item is not a file (it is a folder or another item type)");
            }
            if (item.get("size") instanceof Number size && size.longValue() > limit) {
                throw new GraphException(id + ": the file is " + size.longValue() + " bytes, more than the allowed "
                        + limit + " (maxSize / max-download-bytes)");
            }
            GraphClient.Response content = client.getContent(ref + "/content", limit);
            String mimeType = file.get("mimeType") instanceof String s ? s : null;
            Map<String, Object> out = itemOut(item);
            out.put("download", new GraphDownload(content.body(), (String) item.get("name"), mimeType));
            out.put("contentType", mimeType);
            return out;
        }
    },

    /** https://learn.microsoft.com/en-us/graph/api/driveitem-list-children?view=graph-rest-1.0 */
    DRIVE_LIST(
            "msgraph-drive-list", "account", "bpmnErrorOn", "driveId", "siteId", "user", "path", "itemId", "maxItems") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            GraphAccountConfig config = client.config();
            int maxItems = p.intValue("maxItems") == null ? 200 : p.intValue("maxItems");
            if (maxItems < 1 || maxItems > 5000) {
                throw new GraphException(id + ": parameter 'maxItems' must be between 1 and 5000, was " + maxItems);
            }
            String ref = itemRef(config, p);
            List<Map<String, Object>> items = new ArrayList<>();
            // "truncated": maxItems were collected and Graph announced a further page (@odata.nextLink);
            // that page is not fetched, so it can turn out empty (README, Lists)
            boolean truncated = false;
            Map<String, String> query = Map.of("$top", String.valueOf(Math.min(maxItems, 200)));
            GraphClient.Response page = client.get(ref + "/children", query);
            while (true) {
                Map<String, Object> json = page.object(id + ": a page of the folder listing");
                for (Map<String, Object> raw : GraphClient.list(json, "value")) {
                    if (items.size() == maxItems) {
                        truncated = true;
                        break;
                    }
                    items.add(listEntry(raw));
                }
                Object next = json.get("@odata.nextLink");
                if (truncated || !(next instanceof String link)) {
                    break;
                }
                if (items.size() == maxItems) {
                    truncated = true;
                    break;
                }
                page = client.getNextLink(link);
            }
            Map<String, Object> out = new HashMap<>();
            out.put("count", items.size());
            out.put("truncated", truncated);
            out.put("items", items);
            out.put("itemsJson", Json.write(items));
            return out;
        }
    },

    /** https://learn.microsoft.com/en-us/graph/api/chatmessage-post?view=graph-rest-1.0 */
    TEAMS_POST_MESSAGE(
            "msgraph-teams-post-message",
            "account",
            "bpmnErrorOn",
            "teamId",
            "channelId",
            "content",
            "contentType",
            "subject",
            "importance",
            "replyToId") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            String path = "/teams/" + Uris.segment("teamId", p.requiredString("teamId")) + "/channels/"
                    + Uris.segment("channelId", p.requiredString("channelId")) + "/messages";
            if (p.string("replyToId") != null) {
                path += "/" + Uris.segment("replyToId", p.string("replyToId")) + "/replies";
            }
            Map<String, Object> message = new LinkedHashMap<>();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put(
                    "contentType",
                    p.string("contentType") == null
                            ? "text"
                            : bodyType(p.string("contentType")).toLowerCase(Locale.ROOT));
            body.put("content", p.requiredString("content"));
            message.put("body", body);
            if (p.string("subject") != null) {
                message.put("subject", p.string("subject"));
            }
            if (p.string("importance") != null) {
                message.put(
                        "importance", choice("importance", p.string("importance"), Set.of("normal", "high", "urgent")));
            }
            Map<String, Object> created = client.post(path, message).created(id + ": the created message");
            Map<String, Object> out = new HashMap<>();
            out.put("messageId", created.get("id"));
            out.put("webUrl", created.get("webUrl"));
            out.put("createdDateTime", created.get("createdDateTime"));
            return out;
        }
    },

    /** https://learn.microsoft.com/en-us/graph/api/planner-post-tasks?view=graph-rest-1.0 */
    PLANNER_CREATE_TASK(
            "msgraph-planner-create-task",
            "account",
            "bpmnErrorOn",
            "planId",
            "title",
            "bucketId",
            "dueDateTime",
            "startDateTime",
            "assignees") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            Map<String, Object> task = new LinkedHashMap<>();
            task.put("planId", p.requiredString("planId"));
            if (p.string("bucketId") != null) {
                task.put("bucketId", p.string("bucketId"));
            }
            task.put("title", p.requiredString("title"));
            if (p.string("startDateTime") != null) {
                task.put("startDateTime", instant(p, "startDateTime"));
            }
            if (p.string("dueDateTime") != null) {
                task.put("dueDateTime", instant(p, "dueDateTime"));
            }
            List<String> assignees = p.stringList("assignees");
            if (!assignees.isEmpty()) {
                Map<String, Object> assignments = new LinkedHashMap<>();
                for (String user : assignees) {
                    Map<String, Object> assignment = new LinkedHashMap<>();
                    assignment.put("@odata.type", "#microsoft.graph.plannerAssignment");
                    assignment.put("orderHint", " !");
                    assignments.put(user, assignment);
                }
                task.put("assignments", assignments);
            }
            Map<String, Object> created = client.post("/planner/tasks", task).created(id + ": the created task");
            Map<String, Object> out = new HashMap<>();
            out.put("taskId", created.get("id"));
            out.put("planId", created.get("planId"));
            out.put("bucketId", created.get("bucketId"));
            out.put("title", created.get("title"));
            out.put("etag", created.get("@odata.etag"));
            return out;
        }
    },

    /** https://learn.microsoft.com/en-us/graph/api/todotasklist-post-tasks?view=graph-rest-1.0 */
    TODO_CREATE_TASK(
            "msgraph-todo-create-task",
            "account",
            "bpmnErrorOn",
            "user",
            "listId",
            "title",
            "body",
            "contentType",
            "dueDateTime",
            "importance",
            "timeZone") {
        @Override
        Map<String, Object> run(GraphClient client, GraphParams p) {
            String user = user(client.config(), p);
            Map<String, Object> task = new LinkedHashMap<>();
            task.put("title", p.requiredString("title"));
            if (p.string("body") != null) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("content", p.string("body"));
                body.put(
                        "contentType",
                        p.string("contentType") == null
                                ? "text"
                                : bodyType(p.string("contentType")).toLowerCase(Locale.ROOT));
                task.put("body", body);
            }
            if (p.string("importance") != null) {
                task.put("importance", choice("importance", p.string("importance"), Set.of("low", "normal", "high")));
            }
            if (p.string("dueDateTime") != null) {
                Map<String, Object> due = new LinkedHashMap<>();
                due.put("dateTime", localDateTime(p, "dueDateTime"));
                due.put("timeZone", p.string("timeZone") == null ? "UTC" : p.string("timeZone"));
                task.put("dueDateTime", due);
            }
            String path = "/users/" + Uris.segment("user", user) + "/todo/lists/"
                    + Uris.segment("listId", p.requiredString("listId")) + "/tasks";
            Map<String, Object> created = client.post(path, task).created(id + ": the created task");
            Map<String, Object> out = new HashMap<>();
            out.put("taskId", created.get("id"));
            out.put("title", created.get("title"));
            out.put("status", created.get("status"));
            out.put("importance", created.get("importance"));
            return out;
        }
    };

    /** The item fields a download reads; the README names the same list. */
    static final String SELECT = "id,name,size,webUrl,eTag,file,parentReference";

    private static final int MAX_PATH = 1024;
    /** Exchange Online accepts at most 500 recipients per message. */
    private static final int MAX_RECIPIENTS = 500;

    private static final int MAX_ATTACHMENTS = 100;
    private static final Set<String> BPMN_ERROR_KINDS = Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT");

    final String id;
    private final Set<String> parameterNames;

    GraphAction(String id, String... parameterNames) {
        this.id = id;
        this.parameterNames = Set.of(parameterNames);
    }

    /** The parameters this operation accepts; any other name on a call fails it. */
    public Set<String> parameterNames() {
        return parameterNames;
    }

    /** The entries of {@code parameters} that are parameters of this operation; the others are left alone. */
    public Map<String, Object> accepted(Map<String, Object> parameters) {
        Map<String, Object> accepted = new HashMap<>();
        for (Map.Entry<String, Object> parameter : parameters.entrySet()) {
            if (parameterNames.contains(parameter.getKey())) {
                accepted.put(parameter.getKey(), parameter.getValue());
            }
        }
        return accepted;
    }

    /**
     * Longest text of a server-generated value in the result of a write that is assumed when the result is
     * checked before the call: the To Do task id (a base64 Graph object id, well over 100 characters), the
     * Teams message {@code webUrl} (a Teams deep link with the percent-encoded thread id, group id, tenant id and
     * time stamps, several hundred characters), the Planner {@code @odata.etag}, drive item ids, eTags and
     * driveIds, and the {@code request-id} GUID. Microsoft documents none of these lengths (the pages cited per
     * action show shortened examples), so the value is a deliberately generous 1024: a multiple of the longest
     * value seen. It is below the default string-variable-limit (2000), so a write whose caller values are short
     * needs no Spin JSON at the default; it is above a limit below 1024, where a write is refused without
     * Spin because its result may not fit.
     */
    public static final int SERVER_TEXT_FLOOR = 1024;

    /** False for the two actions that only read from Graph (drive download and list), true for every write. */
    public boolean writes() {
        return this != DRIVE_DOWNLOAD && this != DRIVE_LIST;
    }

    /**
     * The length of the longest text the result of this action may hold, for a write; 0 for a read. A
     * delegate compares it with the string-variable-limit <em>before</em> the call: a write whose result may not
     * be storable without a JSON serializer must not run, because the failure to store the result comes after
     * Microsoft Graph applied the write and the job retry would repeat it.
     *
     * <p>It is the larger of {@link #SERVER_TEXT_FLOOR} (the server-generated values) and the longest text of the
     * caller that the result echoes: mail-send {@code user}; drive-upload {@code name} and {@code webUrl}, which
     * hold the path (the web URL percent-encoded, counted as such, the file name of the content added when the
     * path is a folder) on top of the server-generated prefix; planner-create-task {@code title}, {@code planId}
     * and {@code bucketId}; todo-create-task {@code title}; teams-post-message echoes nothing of the caller.
     *
     * @throws GraphException when the parameters are invalid in a way that the call would reject anyway
     */
    public int writeResultLength(GraphAccountConfig config, Map<String, Object> parameters) {
        if (!writes()) {
            return 0;
        }
        GraphParams p = new GraphParams(id, parameters);
        int echoed = switch (this) {
            case MAIL_SEND -> length(user(config, p));
            case DRIVE_UPLOAD ->
                (int) Math.min(Integer.MAX_VALUE, (long) SERVER_TEXT_FLOOR + encodedLength(uploadedPath(p)));
            case PLANNER_CREATE_TASK ->
                Math.max(length(p.string("title")), Math.max(length(p.string("planId")), length(p.string("bucketId"))));
            case TODO_CREATE_TASK -> length(p.string("title"));
            case TEAMS_POST_MESSAGE -> 0;
            case DRIVE_DOWNLOAD, DRIVE_LIST -> throw new IllegalStateException("a read: " + id);
        };
        return Math.max(SERVER_TEXT_FLOOR, echoed);
    }

    /** The upload path as {@code run} computes it, the file name taken without reading the content. */
    private String uploadedPath(GraphParams p) {
        String path = p.requiredString("path");
        return uploadPath(
                path, path.endsWith("/") ? GraphContent.fileName(id, "parameter 'content'", p.raw("content")) : null);
    }

    /** The path of an upload: a path ending in '/' is a folder and gets the file name of the content. */
    String uploadPath(String path, String fileName) {
        if (!path.endsWith("/")) {
            return path;
        }
        if (fileName == null) {
            throw new GraphException(id + ": 'path' ends with '/' (a folder) but the content has no file name;"
                    + " name the file in 'path' or upload a file variable");
        }
        return path + fileName;
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }

    /**
     * The length of {@code text} percent-encoded as UTF-8, every character but an RFC 3986 unreserved one as %XX,
     * capped at {@link Integer#MAX_VALUE}.
     */
    public static int encodedLength(String text) {
        long length = 0;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            boolean unreserved = codePoint < 128
                    && (Character.isLetterOrDigit(codePoint)
                            || codePoint == '-'
                            || codePoint == '.'
                            || codePoint == '_'
                            || codePoint == '~');
            length += unreserved
                    ? 1
                    : 3L
                            * new String(Character.toChars(codePoint))
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                    .length;
        }
        return (int) Math.min(Integer.MAX_VALUE, length);
    }

    /** The connector id, for example {@code msgraph-mail-send}. */
    public String id() {
        return id;
    }

    /** Runs the action against the registry of the current engine. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(GraphAccountRegistry.current(), parameters);
    }

    /**
     * Runs the action against {@code registry}; the account comes from the {@code account} parameter.
     *
     * @throws BpmnError when Graph answers with a failure that {@code bpmnErrorOn} selects
     * @throws GraphException for every other failure
     */
    public Map<String, Object> execute(GraphAccountRegistry registry, Map<String, Object> parameters) {
        GraphParams params = new GraphParams(id, parameters);
        params.rejectUnknown(parameterNames);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        GraphClient client = registry.account(params.string("account"));
        try {
            return run(client, params);
        } catch (GraphApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(GraphClient client, GraphParams params);

    private Set<String> bpmnErrorOn(GraphParams params) {
        Set<String> kinds = new java.util.LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new GraphException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new java.util.TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    String user(GraphAccountConfig config, GraphParams p) {
        String user = p.string("user") != null ? p.string("user") : config.getDefaultUser();
        if (user == null) {
            throw new GraphException(id + ": no 'user' given and the account has no default-user");
        }
        return user;
    }

    /** The drive a call works in: driveId, else siteId, else user, else the account's defaults. */
    String drive(GraphAccountConfig config, GraphParams p) {
        if (p.string("driveId") != null) {
            return "/drives/" + Uris.segment("driveId", p.string("driveId"));
        }
        if (p.string("siteId") != null) {
            return "/sites/" + Uris.segment("siteId", p.string("siteId")) + "/drive";
        }
        if (p.string("user") != null) {
            return "/users/" + Uris.segment("user", p.string("user")) + "/drive";
        }
        if (config.getDefaultDriveId() != null) {
            return "/drives/" + Uris.segment("default-drive-id", config.getDefaultDriveId());
        }
        if (config.getDefaultSiteId() != null) {
            return "/sites/" + Uris.segment("default-site-id", config.getDefaultSiteId()) + "/drive";
        }
        if (config.getDefaultUser() != null) {
            return "/users/" + Uris.segment("default-user", config.getDefaultUser()) + "/drive";
        }
        throw new GraphException(id + ": no drive: give 'driveId', 'siteId' or 'user', or configure default-drive-id,"
                + " default-site-id or default-user for the account");
    }

    /** The drive item addressed by itemId, by path or (neither) the drive root. */
    String itemRef(GraphAccountConfig config, GraphParams p) {
        String drive = drive(config, p);
        if (p.string("itemId") != null) {
            return drive + "/items/" + Uris.segment("itemId", p.string("itemId"));
        }
        if (p.string("path") != null) {
            return drive + "/root:/" + itemPath(p.string("path")) + ":";
        }
        return drive + "/root";
    }

    /** A drive-relative path, segment by segment encoded; empty segments are dropped, {@code .} and {@code ..} refused. */
    String itemPath(String path) {
        if (path.length() > MAX_PATH) {
            throw new GraphException(id + ": the path is longer than " + MAX_PATH + " characters");
        }
        List<String> segments = new ArrayList<>();
        for (String segment : path.split("/")) {
            if (segment.isBlank()) {
                continue;
            }
            if (segment.equals(".") || segment.equals("..")) {
                throw new GraphException(id + ": the path must not contain '.' or '..' segments");
            }
            for (int i = 0; i < segment.length(); i++) {
                if (Character.isISOControl(segment.charAt(i))) {
                    throw new GraphException(id + ": the path contains a control character");
                }
            }
            segments.add(Uris.segment("path", segment));
        }
        if (segments.isEmpty()) {
            throw new GraphException(id + ": the path names no file or folder");
        }
        return String.join("/", segments);
    }

    private static Map<String, Object> itemOut(Map<String, Object> item) {
        Map<String, Object> out = new HashMap<>();
        out.put("itemId", item.get("id"));
        out.put("name", item.get("name"));
        out.put("size", item.get("size"));
        out.put("webUrl", item.get("webUrl"));
        out.put("eTag", item.get("eTag"));
        out.put("driveId", item.get("parentReference") instanceof Map<?, ?> parent ? parent.get("driveId") : null);
        return out;
    }

    private static Map<String, Object> listEntry(Map<String, Object> raw) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", raw.get("id"));
        entry.put("name", raw.get("name"));
        entry.put("size", raw.get("size"));
        entry.put("folder", raw.get("folder") != null);
        entry.put("mimeType", raw.get("file") instanceof Map<?, ?> file ? file.get("mimeType") : null);
        entry.put("webUrl", raw.get("webUrl"));
        entry.put("lastModified", raw.get("lastModifiedDateTime"));
        entry.put("eTag", raw.get("eTag"));
        return entry;
    }

    String bodyType(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("text")) {
            return "Text";
        }
        if (lower.equals("html")) {
            return "HTML";
        }
        throw new GraphException(id + ": 'contentType' must be 'text' or 'html'");
    }

    String choice(String name, String value, Set<String> allowed) {
        String lower = value.toLowerCase(Locale.ROOT);
        if (!allowed.contains(lower)) {
            throw new GraphException(
                    id + ": parameter '" + name + "' must be one of " + new java.util.TreeSet<>(allowed));
        }
        return lower;
    }

    List<Map<String, Object>> recipients(String name, List<String> addresses) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String address : addresses) {
            if (address.indexOf('@') <= 0 || address.indexOf(' ') >= 0) {
                throw new GraphException(id + ": entry " + (addresses.indexOf(address) + 1) + " of '" + name
                        + "' is not an e-mail address");
            }
            Map<String, Object> email = new LinkedHashMap<>();
            email.put("address", address);
            Map<String, Object> recipient = new LinkedHashMap<>();
            recipient.put("emailAddress", email);
            result.add(recipient);
        }
        return result;
    }

    List<Map<String, Object>> attachments(GraphAccountConfig config, GraphParams p) {
        List<Object> sources = new ArrayList<>();
        if (p.raw("attachment") != null) {
            Map<String, Object> single = new LinkedHashMap<>();
            single.put("content", p.raw("attachment"));
            single.put("name", p.string("attachmentName"));
            single.put("contentType", p.string("attachmentContentType"));
            sources.add(single);
        }
        Object many = p.raw("attachments");
        if (many instanceof Collection<?> collection) {
            sources.addAll(collection);
        } else if (many != null) {
            throw new GraphException(id + ": parameter 'attachments' must be a list, was "
                    + many.getClass().getName());
        }
        if (sources.size() > MAX_ATTACHMENTS) {
            throw new GraphException(id + ": more than " + MAX_ATTACHMENTS + " attachments");
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object source : sources) {
            GraphContent content =
                    GraphContent.of(id, "attachment " + (result.size() + 1), source, config.getMaxAttachmentBytes());
            if (content.fileName() == null || content.fileName().isBlank()) {
                throw new GraphException(
                        id + ": attachment " + (result.size() + 1) + " has no name: give 'attachmentName', or a name in"
                                + " the 'attachments' entry, or use a file variable");
            }
            Map<String, Object> attachment = new LinkedHashMap<>();
            attachment.put("@odata.type", "#microsoft.graph.fileAttachment");
            attachment.put("name", content.fileName());
            attachment.put(
                    "contentType", content.contentType() == null ? "application/octet-stream" : content.contentType());
            attachment.put("contentBytes", Base64.getEncoder().encodeToString(content.bytes()));
            result.add(attachment);
        }
        return result;
    }

    String instant(GraphParams p, String name) {
        String value = p.string(name);
        try {
            return OffsetDateTime.parse(value).toInstant().toString();
        } catch (DateTimeParseException e) {
            throw new GraphException(id + ": parameter '" + name + "' must be an ISO-8601 date-time with offset, for"
                    + " example 2026-12-31T17:00:00Z");
        }
    }

    String localDateTime(GraphParams p, String name) {
        String value = p.string(name);
        try {
            if (value.length() == 10) {
                return LocalDate.parse(value).atStartOfDay().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
            return LocalDateTime.parse(value).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException e) {
            throw new GraphException(id + ": parameter '" + name + "' must be an ISO-8601 date (2026-12-31) or local"
                    + " date-time (2026-12-31T17:00:00) without offset");
        }
    }
}
