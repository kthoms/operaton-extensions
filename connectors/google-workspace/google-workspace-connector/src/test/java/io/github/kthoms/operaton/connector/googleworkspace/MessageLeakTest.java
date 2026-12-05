/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Class-level guard: exception messages are stored in the engine database (incident messages), so
 * no message-building site may carry process data. A marker is fed through every parameter of every
 * operation, and Google's error bodies quote it too; no resulting message or cause message may contain it.
 */
class MessageLeakTest {

    private static final String MARKER = "LEAK-MARKER-8f3a";

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static List<Map<String, Object>> calls() {
        return List.of(
                Fixture.params(
                        "operation",
                        "sheets.read",
                        "spreadsheetId",
                        "S",
                        "range",
                        MARKER + "!A1",
                        "header",
                        true,
                        "valueRenderOption",
                        "FORMATTED_VALUE"),
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "S",
                        "range",
                        MARKER + "!A1",
                        "values",
                        List.of(List.of(MARKER))),
                Fixture.params(
                        "operation",
                        "sheets.update",
                        "spreadsheetId",
                        "S",
                        "range",
                        MARKER + "!A1",
                        "values",
                        List.of(List.of(MARKER))),
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "S",
                        "range",
                        "A1",
                        "columns",
                        MARKER,
                        "values",
                        List.of(Map.of(MARKER, MARKER, "x", 1))),
                Fixture.params(
                        "operation",
                        "drive.upload",
                        "name",
                        MARKER,
                        "parentId",
                        "P",
                        "content",
                        new ByteArrayInputStream(MARKER.getBytes()),
                        "mimeType",
                        "text/plain",
                        "description",
                        MARKER),
                Fixture.params("operation", "drive.download", "fileId", "F", "exportMimeType", MARKER),
                Fixture.params(
                        "operation",
                        "drive.list",
                        "folderId",
                        "F",
                        "query",
                        "name = '" + MARKER + "'",
                        "orderBy",
                        MARKER),
                Fixture.params(
                        "operation", "drive.create-folder", "name", MARKER, "parentId", "P", "reuseExisting", true),
                Fixture.params(
                        "operation",
                        "drive.share",
                        "fileId",
                        "F",
                        "emailAddress",
                        MARKER + "@example.com",
                        "message",
                        MARKER,
                        "sendNotification",
                        true),
                Fixture.params(
                        "operation", "gmail.send", "to", MARKER + "@example.com", "subject", MARKER, "body", MARKER));
    }

    private static List<Map<String, Object>> invalid() {
        return List.of(
                Fixture.params("operation", "sheets.read", "spreadsheetId", MARKER + "!", "range", "A1"),
                Fixture.params("operation", "sheets.read", "spreadsheetId", "S", "range", "A1", "header", MARKER),
                Fixture.params(
                        "operation", "sheets.read", "spreadsheetId", "S", "range", "A1", "valueRenderOption", MARKER),
                Fixture.params("operation", "drive.list", "folderId", "F", "pageSize", MARKER),
                Fixture.params("operation", "sheets.append", "spreadsheetId", "S", "range", "A1", "values", MARKER),
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "S",
                        "range",
                        "A1",
                        "values",
                        "[\"" + MARKER + "\" x]"),
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "S",
                        "range",
                        "A1",
                        "values",
                        "[[\"" + MARKER + "\", 1e]]"),
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "S",
                        "range",
                        "A1",
                        "values",
                        List.of(List.of(new Object() {
                            @Override
                            public String toString() {
                                return MARKER;
                            }
                        }))),
                // the header lookup path: the sheet name of the range, an empty header row
                Fixture.params(
                        "operation",
                        "sheets.append",
                        "spreadsheetId",
                        "S",
                        "range",
                        MARKER + "!A1",
                        "header",
                        true,
                        "values",
                        List.of(Map.of("a", 1))),
                Fixture.params(
                        "operation",
                        "sheets.update",
                        "spreadsheetId",
                        "S",
                        "range",
                        "'" + MARKER + "'!A1:B2",
                        "header",
                        true,
                        "values",
                        List.of(Map.of("a", 1))),
                Fixture.params("operation", "drive.list", "folderId", "F", "query", "name = '" + MARKER + "' )"),
                Fixture.params("operation", "drive.share", "fileId", "F", "type", "anyone", "role", "writer"),
                Fixture.params("operation", "drive.share", "fileId", "F", "type", MARKER),
                Fixture.params("operation", "drive.share", "fileId", "F", "role", MARKER, "emailAddress", "a@b.c"),
                Fixture.params("operation", "drive.share", "fileId", "F", "emailAddress", MARKER),
                Fixture.params("operation", "drive.upload", "name", "n", "content", "x", "mimeType", MARKER + "\n"),
                Fixture.params("operation", "gmail.send", "to", MARKER, "subject", "s", "body", "b"),
                Fixture.params("operation", "gmail.send", "to", "a@b.c", "subject", MARKER + "\n", "body", "b"),
                Fixture.params("operation", MARKER),
                Fixture.params("operation", "sheets.read", "token", MARKER),
                Fixture.params("operation", "sheets.read", "spreadsheetId", "S", "range", Map.of(MARKER, MARKER)));
    }

    private static List<String> messages(Throwable e) {
        List<String> messages = new ArrayList<>();
        for (Throwable t = e; t != null; t = t.getCause()) {
            messages.add(String.valueOf(t.getMessage()));
        }
        return messages;
    }

    @Test
    void noGoogleErrorBodyReachesAMessage() {
        Fixture.stubToken(wm);
        GoogleWorkspaceClient client = Fixture.client(wm.baseUrl());
        for (int status : new int[] {400, 403, 404, 409, 500}) {
            wm.stubFor(any(anyUrl())
                    .atPriority(10)
                    .willReturn(aResponse()
                            .withStatus(status)
                            .withBody(
                                    "{\"error\":{\"code\":" + status + ",\"message\":\"Unable to parse range: " + MARKER
                                            + "\",\"status\":\"" + MARKER + "!\",\"errors\":[{\"reason\":\"" + MARKER
                                            + " x\",\"message\":\""
                                            + MARKER + "\"}]}}")));
            for (Map<String, Object> call : calls()) {
                Throwable failure = failureOf(client, call);
                assertThat(failure)
                        .as("%s with HTTP %s", call.get("operation"), status)
                        .isNotNull();
                assertThat(messages(failure)).noneMatch(m -> m.contains(MARKER));
            }
        }
    }

    @Test
    void noPlainTextErrorBodyOrSuccessPayloadReachesAMessage() {
        Fixture.stubToken(wm);
        GoogleWorkspaceClient client = Fixture.client(wm.baseUrl());
        wm.stubFor(any(anyUrl())
                .atPriority(10)
                .willReturn(aResponse().withStatus(400).withBody(MARKER)));
        for (Map<String, Object> call : calls()) {
            assertThat(messages(failureOf(client, call))).noneMatch(m -> m.contains(MARKER));
        }
        // a success answer that is not what Google documents
        wm.stubFor(any(anyUrl())
                .atPriority(9)
                .willReturn(aResponse()
                        .withBody(
                                "{\"values\":[[\"a\"],\"" + MARKER + "\"],\"files\":[\"" + MARKER + "\"]} " + MARKER)));
        for (Map<String, Object> call : calls()) {
            Throwable failure = failureOf(client, call);
            if (failure != null) {
                assertThat(messages(failure)).noneMatch(m -> m.contains(MARKER));
            }
        }
    }

    @Test
    void noInvalidParameterValueReachesAMessage() {
        Fixture.stubToken(wm);
        GoogleWorkspaceClient client = Fixture.client(wm.baseUrl());
        wm.stubFor(any(anyUrl()).atPriority(10).willReturn(aResponse().withBody("{}")));
        for (Map<String, Object> call : invalid()) {
            Throwable failure = failureOf(client, call);
            assertThat(failure).as("%s", call).isNotNull();
            assertThat(messages(failure)).as("%s", call).noneMatch(m -> m.contains(MARKER));
        }
    }

    @Test
    void noFileIdReachesTheMaxDownloadSizeMessage() {
        Fixture.stubToken(wm);
        wm.stubFor(any(anyUrl())
                .atPriority(10)
                .willReturn(aResponse()
                        .withBody(
                                "{\"id\":\"x\",\"name\":\"n\",\"mimeType\":\"text/plain\",\"size\":\"99999999999\"}")));

        Throwable failure = failureOf(
                Fixture.client(wm.baseUrl()), Fixture.params("operation", "drive.download", "fileId", MARKER));

        assertThat(failure).hasMessageContaining("max-download-size");
        assertThat(messages(failure)).noneMatch(m -> m.contains(MARKER));
    }

    @Test
    void noAccountValueReachesTheUnknownAccountMessage() {
        GoogleWorkspaceRegistry registry =
                new GoogleWorkspaceRegistry(Map.of("main", Fixture.account(wm.baseUrl())), null);

        for (Object account : new Object[] {MARKER, MARKER + " ", Map.of(MARKER, MARKER), List.of(MARKER)}) {
            Throwable failure;
            try {
                registry.execute(Fixture.params("operation", "sheets.read", "account", account), true);
                failure = null;
            } catch (RuntimeException e) {
                failure = e;
            }
            assertThat(failure).as("%s", account).isNotNull();
            assertThat(messages(failure)).as("%s", account).noneMatch(m -> m.contains(MARKER));
        }
    }

    @Test
    void invalidKeyMaterialNeverReachesAMessage() {
        Stream.of(
                        "{\"client_email\":\"a@b\",\"private_key\":\"" + MARKER + "\"}",
                        MARKER + "{",
                        "{\"type\":\"" + MARKER + "\"}")
                .forEach(json -> {
                    try {
                        ServiceAccountKey.parse(json, null);
                    } catch (GoogleWorkspaceException e) {
                        assertThat(messages(e)).noneMatch(m -> m.contains(MARKER));
                        return;
                    }
                    throw new AssertionError("accepted " + json);
                });
    }

    private static Throwable failureOf(GoogleWorkspaceClient client, Map<String, Object> call) {
        try {
            client.execute(call, true);
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }
}
