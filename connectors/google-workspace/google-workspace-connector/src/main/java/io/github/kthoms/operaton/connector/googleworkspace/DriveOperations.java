/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The Google Drive operations over the Drive API v3, see
 * <a href="https://developers.google.com/drive/api/reference/rest/v3">Drive API v3 reference</a>.
 * Stateless apart from its collaborators; thread-safe. Shared drives are supported
 * ({@code supportsAllDrives=true} on every call).
 */
final class DriveOperations {

    private static final String FOLDER_MIME = "application/vnd.google-apps.folder";
    private static final String FILE_FIELDS = "id,name,mimeType,size,webViewLink,parents";
    private static final Set<String> ROLES = Set.of("reader", "commenter", "writer", "fileOrganizer", "organizer");
    private static final Set<String> READ_ONLY_ROLES = Set.of("reader", "commenter");
    private static final Set<String> TYPES = Set.of("user", "group", "domain", "anyone");

    private final GoogleHttp http;
    private final String baseUrl;
    private final long maxUploadSize;
    private final long maxDownloadSize;
    private final boolean allowPublicEditShare;

    DriveOperations(GoogleHttp http, GoogleAccountConfig config) {
        this.http = http;
        this.baseUrl = config.getDriveBaseUrl();
        this.maxUploadSize = config.getMaxUploadSize();
        this.maxDownloadSize = config.getMaxDownloadSize();
        this.allowPublicEditShare = config.isAllowPublicEditShare();
    }

    /** {@code drive.upload}: multipart upload of a new file; not idempotent. */
    Map<String, Object> upload(Params p) {
        String name = p.required("name");
        String parentId = p.string("parentId");
        if (parentId != null) {
            Urls.id(p.operation(), "parentId", parentId);
        }
        Object content = p.raw("content");
        if (content == null) {
            throw new GoogleWorkspaceException(p.operation() + ": parameter 'content' is required");
        }
        byte[] bytes = bytes(p.operation(), content);
        String mimeType = p.string("mimeType");
        if (mimeType == null) {
            mimeType = content instanceof CharSequence ? "text/plain; charset=UTF-8" : "application/octet-stream";
        }
        if (mimeType.chars().anyMatch(c -> c < ' ' || c == 127)) {
            throw new GoogleWorkspaceException(p.operation() + ": parameter 'mimeType' contains control characters");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("name", name);
        String description = p.string("description");
        if (description != null) {
            metadata.put("description", description);
        }
        if (parentId != null) {
            metadata.put("parents", List.of(parentId));
        }
        // the file's mimeType is the bare type; the charset parameter stays on the part's Content-Type
        int parameters = mimeType.indexOf(';');
        metadata.put("mimeType", (parameters >= 0 ? mimeType.substring(0, parameters) : mimeType).trim());

        String boundary = "operaton-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream(bytes.length + 512);
        write(body, "--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n");
        write(body, Json.write(metadata));
        write(body, "\r\n--" + boundary + "\r\nContent-Type: " + mimeType + "\r\n\r\n");
        body.writeBytes(bytes);
        write(body, "\r\n--" + boundary + "--");

        Map<String, String> query = new LinkedHashMap<>();
        query.put("uploadType", "multipart");
        query.put("supportsAllDrives", "true");
        query.put("fields", FILE_FIELDS);
        GoogleHttp.Response response = http.call(
                "POST",
                Urls.build(baseUrl, "/upload/drive/v3/files", query),
                Map.of("Accept", "application/json"),
                body.toByteArray(),
                "multipart/related; boundary=" + boundary,
                false,
                1024 * 1024);
        return fileResult(response, response.json());
    }

    /** {@code drive.download}: the content of a file, or the export of a Google-native document; idempotent. */
    Map<String, Object> download(Params p) {
        String fileId = Urls.id(p.operation(), "fileId", p.required("fileId"));
        String exportMimeType = p.string("exportMimeType");

        Map<String, String> metaQuery = new LinkedHashMap<>();
        metaQuery.put("supportsAllDrives", "true");
        metaQuery.put("fields", "id,name,mimeType,size");
        Map<String, Object> meta = http.json(
                        "GET", Urls.build(baseUrl, "/drive/v3/files/" + fileId, metaQuery), null, true)
                .json();
        if (meta.get("size") != null && Long.parseLong(meta.get("size").toString()) > maxDownloadSize) {
            throw new GoogleWorkspaceException(p.operation() + ": the file has " + meta.get("size")
                    + " bytes, more than max-download-size " + maxDownloadSize);
        }
        URI uri;
        if (exportMimeType != null) {
            uri = Urls.build(baseUrl, "/drive/v3/files/" + fileId + "/export", Map.of("mimeType", exportMimeType));
        } else {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("alt", "media");
            query.put("supportsAllDrives", "true");
            uri = Urls.build(baseUrl, "/drive/v3/files/" + fileId, query);
        }
        GoogleHttp.Response response;
        try {
            response = http.call("GET", uri, Map.of(), null, null, true, maxDownloadSize);
        } catch (GoogleApiException e) {
            if (e.getStatus() == 403 && "fileNotDownloadable".equals(e.getReason())) {
                throw new GoogleWorkspaceException(
                        p.operation() + ": the file cannot be downloaded"
                                + (exportMimeType == null
                                        ? " as is; a Google-native document (Docs, Sheets, Slides) needs 'exportMimeType'"
                                        : " or exported as the given 'exportMimeType'"),
                        e);
            }
            throw e;
        }
        String name = String.valueOf(meta.get("name"));
        String mimeType = exportMimeType != null ? exportMimeType : String.valueOf(meta.get("mimeType"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("fileId", fileId);
        result.put("name", name);
        result.put("mimeType", mimeType);
        result.put("size", (long) response.body().length);
        result.put("content", response.body());
        result.put(
                "file",
                Variables.fileValue(name)
                        .file(response.body())
                        .mimeType(mimeType)
                        .create());
        return result;
    }

    /** {@code drive.list}: the files of a folder, following the page tokens up to {@code maxResults}; idempotent. */
    Map<String, Object> list(Params p) {
        String folderId = Urls.id(p.operation(), "folderId", p.required("folderId"));
        String extra = p.string("query");
        String orderBy = p.string("orderBy");
        int pageSize = p.integer("pageSize", 100, 1, 1000);
        int maxResults = p.integer("maxResults", 1000, 1, 10000);
        if (extra != null) {
            requireSelfContainedQuery(p.operation(), extra);
        }
        String q = "'" + folderId + "' in parents and trashed = false" + (extra != null ? " and (" + extra + ")" : "");

        List<Map<String, Object>> files = new ArrayList<>();
        String pageToken = null;
        boolean truncated = false;
        int status;
        do {
            GoogleHttp.Response response = listPage(q, orderBy, Math.min(pageSize, maxResults), pageToken);
            status = response.status();
            Map<String, Object> page = response.json();
            if (page.get("files") instanceof List<?> entries) {
                for (Object entry : entries) {
                    if (entry instanceof Map<?, ?> map) {
                        files.add(cast(map));
                    }
                }
            }
            pageToken = page.get("nextPageToken") instanceof String t ? t : null;
            if (files.size() >= maxResults) {
                truncated = pageToken != null || files.size() > maxResults;
                while (files.size() > maxResults) {
                    files.remove(files.size() - 1);
                }
                break;
            }
        } while (pageToken != null);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("fileCount", files.size());
        result.put("truncated", truncated);
        result.put("files", files);
        result.put("filesJson", Json.write(files));
        return result;
    }

    /**
     * The clause is wrapped in parentheses and ANDed to the folder restriction; that holds only when
     * it is self-contained: single-quoted strings terminated (with {@code \\} escapes) and the
     * parentheses outside strings balanced and never closed before opened.
     */
    static void requireSelfContainedQuery(String operation, String clause) {
        boolean inString = false;
        int depth = 0;
        for (int i = 0; i < clause.length(); i++) {
            char c = clause.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '\'') {
                    inString = false;
                }
            } else if (c == '\'') {
                inString = true;
            } else if (c == '"') {
                // the Drive query grammar delimits strings with ' only; a " could hide a quote or parenthesis
                depth = -1;
                break;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth < 0) {
                break;
            }
        }
        if (inString || depth != 0) {
            throw new GoogleWorkspaceException(
                    operation + ": parameter 'query' must have balanced parentheses and"
                            + " terminated single-quoted strings and no double quote, so that it cannot reach beyond the folder restriction");
        }
    }

    private GoogleHttp.Response listPage(String q, String orderBy, int pageSize, String pageToken) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("q", q);
        query.put("fields", "nextPageToken,files(" + FILE_FIELDS + ",modifiedTime)");
        query.put("pageSize", Integer.toString(pageSize));
        query.put("orderBy", orderBy);
        query.put("pageToken", pageToken);
        query.put("supportsAllDrives", "true");
        query.put("includeItemsFromAllDrives", "true");
        return http.json("GET", Urls.build(baseUrl, "/drive/v3/files", query), null, true);
    }

    /** {@code drive.create-folder}: creates a folder, or with {@code reuseExisting} returns the one of that name; not idempotent unless reused. */
    Map<String, Object> createFolder(Params p) {
        String name = p.required("name");
        String parentId = p.string("parentId");
        if (parentId != null) {
            Urls.id(p.operation(), "parentId", parentId);
        }
        if (p.bool("reuseExisting", false)) {
            String q = "name = '" + escape(name) + "' and mimeType = '" + FOLDER_MIME + "' and '"
                    + (parentId != null ? parentId : "root") + "' in parents and trashed = false";
            GoogleHttp.Response found = listPage(q, null, 1, null);
            if (found.json().get("files") instanceof List<?> files
                    && !files.isEmpty()
                    && files.get(0) instanceof Map<?, ?> existing) {
                return folderResult(found.status(), cast(existing), false);
            }
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("name", name);
        metadata.put("mimeType", FOLDER_MIME);
        if (parentId != null) {
            metadata.put("parents", List.of(parentId));
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("supportsAllDrives", "true");
        query.put("fields", FILE_FIELDS);
        GoogleHttp.Response response =
                http.json("POST", Urls.build(baseUrl, "/drive/v3/files", query), Json.write(metadata), false);
        return folderResult(response.status(), response.json(), true);
    }

    /** {@code drive.share}: grants a permission on a file or folder; not idempotent (may notify again). */
    Map<String, Object> share(Params p) {
        String fileId = Urls.id(p.operation(), "fileId", p.required("fileId"));
        String type = p.string("type") == null ? "user" : p.string("type");
        String role = p.string("role") == null ? "reader" : p.string("role");
        if (!TYPES.contains(type)) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter 'type' must be one of " + new TreeSet<>(TYPES));
        }
        if (role.equals("owner")) {
            throw new GoogleWorkspaceException(p.operation()
                    + ": transferring ownership is not supported; 'role' must be one of " + new TreeSet<>(ROLES));
        }
        if (!ROLES.contains(role)) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter 'role' must be one of " + new TreeSet<>(ROLES));
        }
        if (type.equals("anyone") && !READ_ONLY_ROLES.contains(role) && !allowPublicEditShare) {
            throw new GoogleWorkspaceException(p.operation() + ": sharing with 'anyone' is limited to the roles "
                    + new TreeSet<>(READ_ONLY_ROLES)
                    + "; a role that can change the file needs allow-public-edit-share on the account");
        }
        Map<String, Object> permission = new LinkedHashMap<>();
        permission.put("type", type);
        permission.put("role", role);
        String email = p.string("emailAddress");
        String domain = p.string("domain");
        switch (type) {
            case "user", "group" -> {
                if (email == null) {
                    throw new GoogleWorkspaceException(
                            p.operation() + ": parameter 'emailAddress' is required for type '" + type + "'");
                }
                permission.put("emailAddress", singleAddress(p.operation(), "emailAddress", email));
                forbid(p, "domain", domain, type);
            }
            case "domain" -> {
                if (domain == null) {
                    throw new GoogleWorkspaceException(
                            p.operation() + ": parameter 'domain' is required for type 'domain'");
                }
                permission.put("domain", domain);
                forbid(p, "emailAddress", email, type);
            }
            default -> {
                forbid(p, "emailAddress", email, type);
                forbid(p, "domain", domain, type);
            }
        }
        boolean person = type.equals("user") || type.equals("group");
        String message = p.string("message");
        if (message != null && !(person && p.bool("sendNotification", false))) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter 'message' needs type 'user' or 'group' and sendNotification=true");
        }
        if (!person && p.raw("sendNotification") != null) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter 'sendNotification' only applies to type 'user' or 'group'");
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("supportsAllDrives", "true");
        query.put("fields", "id,type,role,emailAddress,domain");
        if (person) {
            query.put("sendNotificationEmail", Boolean.toString(p.bool("sendNotification", false)));
            query.put("emailMessage", message);
        }
        GoogleHttp.Response response = http.json(
                "POST",
                Urls.build(baseUrl, "/drive/v3/files/" + fileId + "/permissions", query),
                Json.write(permission),
                false);
        Map<String, Object> body = response.json();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("permissionId", body.get("id"));
        result.put("type", body.get("type"));
        result.put("role", body.get("role"));
        result.put("emailAddress", body.get("emailAddress"));
        result.put("domain", body.get("domain"));
        return result;
    }

    private static void forbid(Params p, String name, String value, String type) {
        if (value != null) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter '" + name + "' does not apply to type '" + type + "'");
        }
    }

    static String singleAddress(String operation, String name, String address) {
        if (address.indexOf('@') <= 0
                || address.chars().anyMatch(c -> c <= ' ' || c == ',' || c == ';' || c == '<' || c == '>')) {
            throw new GoogleWorkspaceException(operation + ": parameter '" + name + "' is not a single e-mail address");
        }
        return address;
    }

    private static Map<String, Object> fileResult(GoogleHttp.Response response, Map<String, Object> file) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("fileId", file.get("id"));
        result.put("name", file.get("name"));
        result.put("mimeType", file.get("mimeType"));
        result.put(
                "size",
                file.get("size") == null
                        ? null
                        : Long.parseLong(file.get("size").toString()));
        result.put("webViewLink", file.get("webViewLink"));
        return result;
    }

    private static Map<String, Object> folderResult(int status, Map<String, Object> folder, boolean created) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("folderId", folder.get("id"));
        result.put("name", folder.get("name"));
        result.put("webViewLink", folder.get("webViewLink"));
        result.put("created", created);
        return result;
    }

    /** The bytes of the upload content: byte[], ByteBuffer, an InputStream or text (UTF-8). */
    private byte[] bytes(String operation, Object content) {
        byte[] bytes;
        if (content instanceof byte[] array) {
            bytes = array;
        } else if (content instanceof ByteBuffer buffer) {
            bytes = new byte[buffer.remaining()];
            buffer.duplicate().get(bytes);
        } else if (content instanceof InputStream in) {
            try {
                bytes = in.readNBytes((int) Math.min(maxUploadSize + 1, Integer.MAX_VALUE - 8));
            } catch (IOException e) {
                throw new GoogleWorkspaceException(
                        operation + ": cannot read the 'content' stream: "
                                + e.getClass().getSimpleName(),
                        e);
            }
        } else if (content instanceof CharSequence text) {
            bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        } else {
            throw new GoogleWorkspaceException(operation + ": parameter 'content' must be a file variable, bytes or"
                    + " text, was " + Params.typeName(content));
        }
        if (bytes.length > maxUploadSize) {
            throw new GoogleWorkspaceException(
                    operation + ": the content has more than max-upload-size " + maxUploadSize + " bytes");
        }
        return bytes;
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Escapes a value for a single-quoted string in a Drive search query. */
    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("'", "\\'");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
