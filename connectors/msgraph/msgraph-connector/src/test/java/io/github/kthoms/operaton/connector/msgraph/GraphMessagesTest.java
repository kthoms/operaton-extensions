/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import io.github.kthoms.operaton.connector.msgraph.internal.Json;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Incident messages are stored in the engine database and shown in Cockpit, so no process data and
 * no free text of a Graph or token answer may reach an exception message. One marker value is fed
 * through every message-building site: invalid parameters of every action, Graph error bodies,
 * token errors and malformed JSON, and the message and the whole cause chain are searched.
 */
class GraphMessagesTest {

    private static final String MARKER = "SECRET-MARKER-4711";

    private GraphAccountRegistry registry;

    @BeforeEach
    void setUp() {
        GraphStub.reset();
        registry = new GraphAccountRegistry(Map.of("app", GraphStub.app()), "app");
    }

    private static void assertClean(Throwable thrown, String site) {
        assertThat(thrown).as(site + " must fail").isNotNull();
        // the top message is what an incident stores; library causes (JDK, Jackson, ...) are only chained
        for (Throwable t = thrown;
                t != null && (t == thrown || t.getClass().getName().startsWith("io.github.kthoms"));
                t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage()))
                    .as(site + " (" + t.getClass().getSimpleName() + ")")
                    .doesNotContain(MARKER);
        }
        if (thrown instanceof org.operaton.bpm.engine.delegate.BpmnError error) {
            assertThat(error.getErrorCode()).doesNotContain(MARKER);
        }
    }

    private Throwable run(GraphAction action, Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return catchThrowable(() -> action.execute(registry, parameters));
    }

    @Test
    void invalidParametersNeverEchoTheirValues() {
        List<Throwable> failures = new ArrayList<>();
        Map<String, Throwable> bySite = new java.util.LinkedHashMap<>();
        bySite.put("mail to", run(GraphAction.MAIL_SEND, "to", MARKER, "subject", "s", "body", "b"));
        bySite.put("mail cc", run(GraphAction.MAIL_SEND, "to", "a@x.com", "cc", MARKER, "subject", "s", "body", "b"));
        bySite.put(
                "mail contentType",
                run(GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b", "contentType", MARKER));
        bySite.put(
                "mail importance",
                run(GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b", "importance", MARKER));
        bySite.put(
                "mail saveToSentItems",
                run(GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b", "saveToSentItems", MARKER));
        bySite.put(
                "mail attachments type",
                run(GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b", "attachments", MARKER));
        bySite.put(
                "mail attachment type",
                run(
                        GraphAction.MAIL_SEND,
                        "to",
                        "a@x.com",
                        "subject",
                        "s",
                        "body",
                        "b",
                        "attachment",
                        42,
                        "attachmentName",
                        MARKER));
        bySite.put("upload path dots", run(GraphAction.DRIVE_UPLOAD, "path", MARKER + "/../x", "content", "c"));
        bySite.put(
                "upload path empty",
                run(GraphAction.DRIVE_UPLOAD, "path", MARKER.replaceAll(".", " "), "content", "c"));
        bySite.put(
                "upload conflict",
                run(GraphAction.DRIVE_UPLOAD, "path", "a", "content", "c", "conflictBehavior", MARKER));
        bySite.put("upload content type", run(GraphAction.DRIVE_UPLOAD, "path", "a", "content", new Object() {
            @Override
            public String toString() {
                return MARKER;
            }
        }));
        bySite.put("download maxSize", run(GraphAction.DRIVE_DOWNLOAD, "path", "a", "maxSize", MARKER));
        bySite.put("list maxItems", run(GraphAction.DRIVE_LIST, "maxItems", MARKER));
        bySite.put("bpmnErrorOn", run(GraphAction.DRIVE_LIST, "bpmnErrorOn", MARKER));
        bySite.put(
                "teams importance",
                run(
                        GraphAction.TEAMS_POST_MESSAGE,
                        "teamId",
                        "t",
                        "channelId",
                        "c",
                        "content",
                        "x",
                        "importance",
                        MARKER));
        bySite.put(
                "teams contentType",
                run(
                        GraphAction.TEAMS_POST_MESSAGE,
                        "teamId",
                        "t",
                        "channelId",
                        "c",
                        "content",
                        "x",
                        "contentType",
                        MARKER));
        bySite.put(
                "planner due",
                run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t", "dueDateTime", MARKER));
        bySite.put(
                "planner start",
                run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t", "startDateTime", MARKER));
        bySite.put("todo due", run(GraphAction.TODO_CREATE_TASK, "listId", "l", "title", "t", "dueDateTime", MARKER));
        bySite.put(
                "todo importance",
                run(GraphAction.TODO_CREATE_TASK, "listId", "l", "title", "t", "importance", MARKER));
        bySite.put("unknown account", run(GraphAction.DRIVE_LIST, "account", MARKER));
        bySite.put(
                "oversized text", run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", MARKER.repeat(100_000)));
        bySite.forEach((site, thrown) -> {
            assertClean(thrown, site);
            failures.add(thrown);
        });
        assertThat(failures).hasSize(bySite.size());
    }

    @Test
    void graphErrorBodiesNeverReachTheMessage() {
        // free text, a code carrying data, and a request-id carrying data
        String body = "{\"error\":{\"code\":\"" + MARKER + " with spaces\",\"message\":\"The file " + MARKER
                + ".docx of alice@contoso.com could not be found\","
                + "\"innerError\":{\"request-id\":\"" + MARKER + " id\",\"date\":\"" + MARKER + "\"}}}";
        for (int status : new int[] {400, 401, 403, 404, 409, 429, 500, 503}) {
            GraphStub.SERVER.stubFor(get(urlPathMatching("/v1.0/drives/.*"))
                    .willReturn(aResponse()
                            .withStatus(status)
                            .withHeader("Retry-After", "0")
                            .withHeader("request-id", MARKER + " hdr")
                            .withBody(body)));
            Throwable thrown = run(
                    GraphAction.DRIVE_DOWNLOAD,
                    "driveId",
                    "d",
                    "itemId",
                    MARKER,
                    "bpmnErrorOn",
                    "BAD_REQUEST,FORBIDDEN,NOT_FOUND,CONFLICT");
            assertClean(thrown, "graph error " + status);
            assertThat(thrown.getMessage()).contains("HTTP " + status);
            if (thrown instanceof GraphApiException api) {
                assertThat(api.getGraphCode()).isNull();
                assertThat(api.getRequestId()).isNull();
            }
        }
    }

    @Test
    void graphErrorBodiesOfOtherActionsAndMethodsStayClean() {
        String body = "{\"error\":{\"code\":\"x\",\"message\":\"" + MARKER + "\"}}";
        GraphStub.SERVER.stubFor(post(urlPathMatching("/v1.0/.*"))
                .willReturn(aResponse().withStatus(400).withBody(body)));
        GraphStub.SERVER.stubFor(put(urlPathMatching("/v1.0/.*"))
                .willReturn(aResponse().withStatus(409).withBody(body)));
        assertClean(run(GraphAction.MAIL_SEND, "to", "a@x.com", "subject", "s", "body", "b"), "mail 400");
        assertClean(run(GraphAction.TEAMS_POST_MESSAGE, "teamId", "t", "channelId", "c", "content", "x"), "teams 400");
        assertClean(run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t"), "planner 400");
        assertClean(run(GraphAction.TODO_CREATE_TASK, "listId", "l", "title", "t"), "todo 400");
        assertClean(run(GraphAction.DRIVE_UPLOAD, "path", MARKER + "/f.txt", "content", "c"), "upload 409");
        Throwable mapped =
                run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t", "bpmnErrorOn", "BAD_REQUEST");
        assertClean(mapped, "bpmn error");
        assertThat(mapped).isInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class);
    }

    @Test
    void malformedGraphAndTokenAnswersNeverEchoTheirContent() {
        GraphStub.SERVER.stubFor(
                get(urlPathMatching("/v1.0/drives/.*")).willReturn(aResponse().withBody("{\"id\":" + MARKER + "}")));
        assertClean(run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d", "itemId", "i"), "malformed graph json");
        assertClean(catchThrowable(() -> Json.read("{\"a\": " + MARKER + "}")), "json reader");
        assertClean(catchThrowable(() -> Json.read("[1, 2" + MARKER)), "json reader array");
        assertClean(catchThrowable(() -> Json.read("-" + MARKER)), "json reader number");

        GraphStub.SERVER.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post(
                        urlPathMatching("/.*/oauth2/v2.0/token"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"error\":\"" + MARKER + " x\",\"error_description\":\"" + MARKER + "\"}")));
        GraphAccountConfig fresh = GraphStub.app();
        fresh.setClientSecret(MARKER + "-client-secret");
        GraphAccountRegistry tokenFails = new GraphAccountRegistry(Map.of("app", fresh), null);
        Throwable thrown = catchThrowable(() -> GraphAction.DRIVE_LIST.execute(tokenFails, Map.of()));
        assertClean(thrown, "token error");
        assertThat(thrown.getMessage()).contains("HTTP 400");

        GraphStub.SERVER.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(urlPathMatching("/.*/oauth2/v2.0/token"))
                        .willReturn(aResponse().withBody("not json " + MARKER)));
        assertClean(catchThrowable(() -> GraphAction.DRIVE_LIST.execute(tokenFails, Map.of())), "token body");
    }

    @Test
    void theConfigurationValidationNeverEchoesSecrets() {
        GraphAccountConfig config = GraphStub.app();
        config.setClientSecret(MARKER);
        config.setCertificateKeystore("/nonexistent/" + "x.p12");
        config.setCertificateKeystorePassword(MARKER);
        assertClean(catchThrowable(() -> new GraphAccountRegistry(Map.of("a", config), null)), "both credentials");
        GraphAccountConfig bad = GraphStub.app();
        bad.setBaseUrl("ht tp://" + MARKER);
        assertClean(catchThrowable(() -> new GraphAccountRegistry(Map.of("a", bad), null)), "base url");
    }
}
