/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Boundaries stated in the README that the other tests do not reach: the recipient and attachment
 * limits at and above the edge, the shared token request of concurrent jobs, and the retry of an
 * upload after a 502. Real HTTP against the stub server, no mocks.
 */
class GraphLimitsTest {

    private static final String SEND_MAIL = "/v1.0/users/robot@contoso.com/sendMail";

    private GraphAccountRegistry registry;

    @BeforeEach
    void setUp() {
        GraphStub.reset();
        registry = new GraphAccountRegistry(Map.of("app", GraphStub.app()), "app");
    }

    private Map<String, Object> run(GraphAction action, Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return action.execute(registry, parameters);
    }

    private static List<String> addresses(int count) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add("user" + i + "@contoso.com");
        }
        return list;
    }

    @Test
    void exactly500RecipientsAcrossToCcAndBccAreSentAnd501AreRefusedBeforeTheCall() {
        GraphStub.SERVER.stubFor(
                post(urlEqualTo(SEND_MAIL)).willReturn(aResponse().withStatus(202)));

        Map<String, Object> out = run(
                GraphAction.MAIL_SEND,
                "to",
                addresses(250),
                "cc",
                addresses(150),
                "bcc",
                addresses(100),
                "subject",
                "s",
                "body",
                "b");
        assertThat(out).containsEntry("recipientCount", 500).containsEntry("accepted", true);
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(SEND_MAIL)));

        assertThatThrownBy(() -> run(
                        GraphAction.MAIL_SEND,
                        "to",
                        addresses(250),
                        "cc",
                        addresses(150),
                        "bcc",
                        addresses(101),
                        "subject",
                        "s",
                        "body",
                        "b"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("more than 500 recipients");
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(SEND_MAIL)));
    }

    @Test
    void exactly100AttachmentsAreSentAnd101AreRefusedBeforeTheCall() {
        GraphStub.SERVER.stubFor(
                post(urlEqualTo(SEND_MAIL)).willReturn(aResponse().withStatus(202)));

        Map<String, Object> out = run(
                GraphAction.MAIL_SEND,
                "to",
                "a@contoso.com",
                "subject",
                "s",
                "body",
                "b",
                "attachments",
                attachments(100));
        assertThat(out).containsEntry("attachmentCount", 100);
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(SEND_MAIL)));

        assertThatThrownBy(() -> run(
                        GraphAction.MAIL_SEND,
                        "to",
                        "a@contoso.com",
                        "subject",
                        "s",
                        "body",
                        "b",
                        "attachments",
                        attachments(101)))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("more than 100 attachments");
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(SEND_MAIL)));
    }

    private static List<Map<String, Object>> attachments(int count) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(Map.of("name", "f" + i + ".txt", "content", "x"));
        }
        return list;
    }

    @Test
    void anAttachmentExactlyAtTheLimitIsAcceptedAndOneByteMoreIsRefused() {
        GraphStub.SERVER.stubFor(
                post(urlEqualTo(SEND_MAIL)).willReturn(aResponse().withStatus(202)));
        GraphAccountConfig small = GraphStub.app();
        small.setMaxAttachmentBytes(8);
        GraphAccountRegistry limited = new GraphAccountRegistry(Map.of("app", small), "app");

        Map<String, Object> ok = new HashMap<>();
        ok.put("to", "a@contoso.com");
        ok.put("subject", "s");
        ok.put("body", "b");
        ok.put("attachment", new byte[8]);
        ok.put("attachmentName", "eight.bin");
        assertThat(GraphAction.MAIL_SEND.execute(limited, ok)).containsEntry("attachmentCount", 1);

        Map<String, Object> tooBig = new HashMap<>(ok);
        tooBig.put("attachment", new byte[9]);
        assertThatThrownBy(() -> GraphAction.MAIL_SEND.execute(limited, tooBig)).isInstanceOf(GraphException.class);
        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(SEND_MAIL)));
    }

    @Test
    void concurrentJobsShareOneTokenRequest() throws Exception {
        GraphStub.SERVER.stubFor(post(urlEqualTo(GraphStub.TOKEN_PATH))
                .willReturn(aResponse()
                        .withFixedDelay(300)
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"" + GraphStub.TOKEN
                                + "\"}")));
        GraphStub.SERVER.stubFor(
                post(urlEqualTo(SEND_MAIL)).willReturn(aResponse().withStatus(202)));

        int jobs = 12;
        ExecutorService pool = Executors.newFixedThreadPool(jobs);
        try {
            List<Callable<Map<String, Object>>> tasks = new ArrayList<>();
            for (int i = 0; i < jobs; i++) {
                tasks.add(() -> run(GraphAction.MAIL_SEND, "to", "a@contoso.com", "subject", "s", "body", "b"));
            }
            for (Future<Map<String, Object>> future : pool.invokeAll(tasks, 30, TimeUnit.SECONDS)) {
                assertThat(future.get()).containsEntry("accepted", true);
            }
        } finally {
            pool.shutdownNow();
        }

        GraphStub.SERVER.verify(1, postRequestedFor(urlEqualTo(GraphStub.TOKEN_PATH)));
        GraphStub.SERVER.verify(jobs, postRequestedFor(urlEqualTo(SEND_MAIL)));
    }

    @Test
    void anUploadIsRetriedAfter502BecauseItCanBeRepeatedSafely() {
        String path = "/v1.0/drives/b!defaultDrive/root:/a.txt:/content";
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(path))
                .withQueryParam("@microsoft.graph.conflictBehavior", equalTo("replace"))
                .inScenario("502")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(502))
                .willSetStateTo("up"));
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(path))
                .withQueryParam("@microsoft.graph.conflictBehavior", equalTo("replace"))
                .inScenario("502")
                .whenScenarioStateIs("up")
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"i1\",\"name\":\"a.txt\",\"size\":1}")));

        Map<String, Object> out = run(GraphAction.DRIVE_UPLOAD, "path", "a.txt", "content", "x");

        assertThat(out).containsEntry("itemId", "i1");
        GraphStub.SERVER.verify(
                2,
                putRequestedFor(urlPathEqualTo(path))
                        .withHeader("Authorization", equalTo("Bearer " + GraphStub.TOKEN)));
    }

    @Test
    void bpmnErrorOnAcceptsMixedCaseDashesAndListsButStillRejectsTheOthers() {
        GraphStub.SERVER.stubFor(
                post(urlEqualTo("/v1.0/planner/tasks")).willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(() -> run(
                        GraphAction.PLANNER_CREATE_TASK,
                        "planId",
                        "p",
                        "title",
                        "t",
                        "bpmnErrorOn",
                        List.of("conflict", "not-found")))
                .isInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class)
                .extracting(e -> ((org.operaton.bpm.engine.delegate.BpmnError) e).getErrorCode())
                .isEqualTo("MSGRAPH_NOT_FOUND");
        assertThatThrownBy(() ->
                        run(GraphAction.PLANNER_CREATE_TASK, "planId", "p", "title", "t", "bpmnErrorOn", "conflict"))
                .isInstanceOf(GraphApiException.class);
    }
}
