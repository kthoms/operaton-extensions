/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * One configured Google account: runs the operations of the connector and the delegate. Parameters
 * come in as a map, results go out as a map; both are documented in the README.
 *
 * <p>Thread-safe: the operations are stateless and the HTTP layer synchronises its token cache.
 */
public final class GoogleWorkspaceClient {

    /** BPMN error code raised for HTTP 404 when a call sets {@code bpmnErrors}. */
    public static final String ERROR_NOT_FOUND = "GOOGLE_NOT_FOUND";
    /** BPMN error code raised for HTTP 403 (not a rate limit) when a call sets {@code bpmnErrors}. */
    public static final String ERROR_PERMISSION_DENIED = "GOOGLE_PERMISSION_DENIED";

    private static final Set<String> COMMON = Set.of("operation", "account", "bpmnErrors");

    private enum Operation {
        SHEETS_READ("sheets.read", "spreadsheetId", "range", "header", "valueRenderOption"),
        SHEETS_APPEND(
                "sheets.append",
                "spreadsheetId",
                "range",
                "values",
                "header",
                "columns",
                "valueInputOption",
                "insertDataOption"),
        SHEETS_UPDATE("sheets.update", "spreadsheetId", "range", "values", "header", "columns", "valueInputOption"),
        DRIVE_UPLOAD("drive.upload", "name", "parentId", "content", "mimeType", "description"),
        DRIVE_DOWNLOAD("drive.download", "fileId", "exportMimeType"),
        DRIVE_LIST("drive.list", "folderId", "query", "orderBy", "pageSize", "maxResults"),
        DRIVE_CREATE_FOLDER("drive.create-folder", "name", "parentId", "reuseExisting"),
        DRIVE_SHARE("drive.share", "fileId", "type", "role", "emailAddress", "domain", "sendNotification", "message"),
        GMAIL_SEND("gmail.send", "to", "cc", "bcc", "subject", "body", "html");

        private final String id;
        private final Set<String> parameters;

        Operation(String id, String... parameters) {
            this.id = id;
            this.parameters =
                    Stream.concat(COMMON.stream(), Stream.of(parameters)).collect(Collectors.toUnmodifiableSet());
        }

        static Operation byId(String id) {
            for (Operation operation : values()) {
                if (operation.id.equals(id)) {
                    return operation;
                }
            }
            Set<String> ids = new TreeSet<>();
            for (Operation operation : values()) {
                ids.add(operation.id);
            }
            throw new GoogleWorkspaceException("Unknown operation; valid operations: " + ids);
        }
    }

    private final String name;
    private final SheetsOperations sheets;
    private final DriveOperations drive;
    private final GmailOperations gmail;

    GoogleWorkspaceClient(String name, GoogleAccountConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        GoogleHttp http = new GoogleHttp(name, config, loadKey(name, config), sleeper, clock);
        this.sheets = new SheetsOperations(http, config);
        this.drive = new DriveOperations(http, config);
        this.gmail = new GmailOperations(http, config);
    }

    /** The configured name of the account. */
    public String name() {
        return name;
    }

    /**
     * Runs the operation named by {@code operation} in the parameters.
     *
     * @param parameters the call parameters; see the README
     * @param strict whether a parameter the operation does not know fails the call; the connector is
     *     strict, the delegate reads all local variables and is not
     * @return the result values, never {@code null}; every documented key is present
     * @throws GoogleWorkspaceException for invalid parameters, configuration or transport problems
     * @throws GoogleApiException when Google answers with an error status
     * @throws BpmnError for HTTP 404 and 403 when the call sets {@code bpmnErrors}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, boolean strict) {
        Params first = new Params(parameters, "google-workspace");
        Operation operation = Operation.byId(first.required("operation"));
        Params params = new Params(parameters, operation.id);
        if (strict) {
            params.requireKnown(operation.parameters);
        }
        boolean bpmnErrors = params.bool("bpmnErrors", false);
        try {
            Map<String, Object> body = switch (operation) {
                case SHEETS_READ -> sheets.read(params);
                case SHEETS_APPEND -> sheets.append(params);
                case SHEETS_UPDATE -> sheets.update(params);
                case DRIVE_UPLOAD -> drive.upload(params);
                case DRIVE_DOWNLOAD -> drive.download(params);
                case DRIVE_LIST -> drive.list(params);
                case DRIVE_CREATE_FOLDER -> drive.createFolder(params);
                case DRIVE_SHARE -> drive.share(params);
                case GMAIL_SEND -> gmail.send(params);
            };
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", true);
            result.put("operation", operation.id);
            result.putAll(body);
            return result;
        } catch (GoogleApiException e) {
            if (bpmnErrors && e.isNotFound()) {
                throw new BpmnError(ERROR_NOT_FOUND, e.getMessage(), e);
            }
            if (bpmnErrors && e.isPermissionDenied()) {
                throw new BpmnError(ERROR_PERMISSION_DENIED, e.getMessage(), e);
            }
            throw e;
        }
    }

    private static ServiceAccountKey loadKey(String name, GoogleAccountConfig config) {
        String where = "Google account '" + name + "': ";
        String json;
        if (config.getServiceAccountKeyPath() != null) {
            Path path = Path.of(config.getServiceAccountKeyPath());
            try {
                json = Files.readString(path, StandardCharsets.UTF_8);
            } catch (NoSuchFileException e) {
                throw new GoogleWorkspaceException(
                        where + "the service account key file " + path + " does not exist", e);
            } catch (IOException e) {
                throw new GoogleWorkspaceException(
                        where + "cannot read the service account key file " + path + ": "
                                + e.getClass().getSimpleName(),
                        e);
            }
        } else {
            json = config.getServiceAccountKeyJson();
        }
        try {
            ServiceAccountKey key = ServiceAccountKey.parse(json, config.getTokenUri());
            GoogleAccountConfig.checkTokenUri("", "the 'token_uri' of the service account key", key.tokenUri());
            return key;
        } catch (GoogleWorkspaceException e) {
            throw new GoogleWorkspaceException(where + e.getMessage(), e);
        }
    }
}
