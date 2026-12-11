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
import java.util.function.ToIntFunction;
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

    /**
     * The longest text, in characters, that a result of a changing operation can hold that is generated
     * by Google rather than echoed from the caller's parameters, and the floor of {@link
     * #writeResultLength(Map)}. What Google generates in the result of a write: a Drive file, folder or
     * permission id (28 to 44 characters), a Gmail message or thread id (16 hexadecimal digits), a
     * {@code webViewLink} (a Drive or Docs URL around a file id, about 100 characters); {@code 256}
     * leaves headroom over these. The A1 range of the Sheets writes ({@code updatedRange}/{@code
     * tableRange}) is not covered by the floor: it holds a sheet title, whose length Google does not
     * document, so it is counted from the caller's {@code range} (see {@link #rangeEcho}). The texts the
     * caller supplies and the result echoes are counted separately, from the parameters.
     */
    static final int SERVER_TEXT_FLOOR = 256;

    /** A result text whose length is not known before the call: a write with it always needs a JSON serializer. */
    public static final int UNBOUNDED = Integer.MAX_VALUE;

    /** The A1 cells and separator that Google may append to a range: {@code !AAA1000000:AAA1000000}. */
    private static final int A1_SUFFIX = 32;

    /** Operations of the connector; {@code echoed} is {@code null} for an operation that only reads. */
    enum Operation {
        SHEETS_READ(null, "sheets.read", "spreadsheetId", "range", "header", "valueRenderOption"),
        SHEETS_APPEND(
                GoogleWorkspaceClient::rangeEcho,
                "sheets.append",
                "spreadsheetId",
                "range",
                "values",
                "header",
                "columns",
                "valueInputOption",
                "insertDataOption"),
        SHEETS_UPDATE(
                GoogleWorkspaceClient::rangeEcho,
                "sheets.update",
                "spreadsheetId",
                "range",
                "values",
                "header",
                "columns",
                "valueInputOption"),
        // the result holds the name and the bare mimeType that Google stored, as sent
        DRIVE_UPLOAD(
                p -> longest(p, "name", "mimeType"),
                "drive.upload",
                "name",
                "parentId",
                "content",
                "mimeType",
                "description"),
        DRIVE_DOWNLOAD(null, "drive.download", "fileId", "exportMimeType"),
        DRIVE_LIST(null, "drive.list", "folderId", "query", "orderBy", "pageSize", "maxResults"),
        // the result holds the folder's name: as sent, or the existing folder of that name
        DRIVE_CREATE_FOLDER(p -> longest(p, "name"), "drive.create-folder", "name", "parentId", "reuseExisting"),
        // type and role are validated against short enums before the request; the result echoes the address or domain
        DRIVE_SHARE(
                p -> longest(p, "emailAddress", "domain"),
                "drive.share",
                "fileId",
                "type",
                "role",
                "emailAddress",
                "domain",
                "sendNotification",
                "message"),
        // the result holds only Google's ids
        GMAIL_SEND(p -> 0, "gmail.send", "to", "cc", "bcc", "subject", "body", "html");

        private final String id;
        private final ToIntFunction<Params> echoed;
        private final Set<String> parameters;

        Operation(ToIntFunction<Params> echoed, String id, String... parameters) {
            this.id = id;
            this.echoed = echoed;
            this.parameters =
                    Stream.concat(COMMON.stream(), Stream.of(parameters)).collect(Collectors.toUnmodifiableSet());
        }

        /** The operation id, as the {@code operation} parameter names it. */
        String id() {
            return id;
        }

        /** Whether the operation changes something in Google, so that a repeat repeats the change. */
        boolean writes() {
            return echoed != null;
        }

        /**
         * The length of the longest text the result of this operation can hold: {@code 0} for an
         * operation that does not write, else {@link #SERVER_TEXT_FLOOR} or the longest caller-supplied
         * text the result echoes, whichever is larger. The operation id needs no term of its own: the
         * result holds it under the {@code operation} key, at most 19 characters, far below the floor.
         */
        int writeResultLength(Map<String, Object> parameters) {
            if (echoed == null) {
                return 0;
            }
            return Math.max(SERVER_TEXT_FLOOR, echoed.applyAsInt(new Params(parameters, id)));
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

    /** The length of the longest of the named text parameters, as the client reads them ({@code 0} when none is given). */
    private static int longest(Params p, String... names) {
        int longest = 0;
        for (String name : names) {
            String text = p.string(name);
            if (text != null) {
                longest = Math.max(longest, text.length());
            }
        }
        return longest;
    }

    /**
     * The longest range Google can return for the caller's {@code range}. A range that names its sheet
     * ({@code Roster!A1}, {@code 'My sheet'!A1:D5}) bounds the sheet title in the answer: Google quotes
     * a title that needs it and doubles the quotes inside, so the title can double in length, plus the
     * two quotes and the A1 cells it may append. A range without a sheet ({@code A1:D5}, a sheet or a
     * named range alone) makes Google put in a sheet title of its own choosing, whose length Google does
     * not document: {@link #UNBOUNDED}.
     */
    private static int rangeEcho(Params p) {
        String range = p.string("range");
        if (range == null) {
            return 0;
        }
        return range.indexOf('!') < 0 ? UNBOUNDED : rangeEchoLength(range.length());
    }

    /**
     * The longest answer for a sheet-naming range of {@code rangeLength} characters: twice the length
     * plus the two quotes and {@link #A1_SUFFIX}, computed in {@code long} and saturated at {@link
     * #UNBOUNDED}, so that a huge range cannot wrap to a negative number and pass the check.
     */
    static int rangeEchoLength(int rangeLength) {
        long echo = 2L * rangeLength + 2 + A1_SUFFIX;
        return (int) Math.min(echo, UNBOUNDED);
    }

    /**
     * Resolves the operation the way {@link #execute} does (the same parameter parser, so an operation
     * that is not exactly a valid id is unknown here too) and tells how long a result text of a changing
     * operation can be, so that the delegate can refuse a write whose result cannot be stored
     * <em>before</em> Google applies it: a failure to store the result after a write would make every
     * job retry repeat it (a second mail, a second row).
     *
     * @return {@code 0} when the operation does not change Google data, else the larger of {@link
     *     #SERVER_TEXT_FLOOR} and the longest text the result echoes from the caller's parameters (a
     *     name, a MIME type, an address, a domain, the range counted at twice its length), or {@link #UNBOUNDED} for a Sheets write
     *     whose range names no sheet
     * @throws GoogleWorkspaceException when the operation is missing or unknown, or an echoed parameter is
     *     not text, as {@link #execute} does
     */
    public static int writeResultLength(Map<String, Object> parameters) {
        return Operation.byId(new Params(parameters, "google-workspace").required("operation"))
                .writeResultLength(parameters);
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
