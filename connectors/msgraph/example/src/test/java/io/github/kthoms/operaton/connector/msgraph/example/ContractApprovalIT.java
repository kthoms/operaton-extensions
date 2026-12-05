/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.binaryEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the contract approval process end to end against PostgreSQL, with WireMock standing in for the
 * Entra ID token endpoint and Microsoft Graph. The request and response shapes are those of the Graph REST
 * reference: sendMail
 * (https://learn.microsoft.com/en-us/graph/api/user-sendmail?view=graph-rest-1.0), driveItem upload
 * (https://learn.microsoft.com/en-us/graph/api/driveitem-put-content?view=graph-rest-1.0) and channel
 * messages (https://learn.microsoft.com/en-us/graph/api/chatmessage-post?view=graph-rest-1.0).
 */
@SpringBootTest
@Testcontainers
class ContractApprovalIT {

    static final String SITE =
            "contoso.sharepoint.com,0f0f0f0f-0000-0000-0000-000000000001,0f0f0f0f-0000-0000-0000-000000000002";
    static final String CHANNEL = "19:4a95f7d8db4c4e7fae857bcebe0623e6@thread.tacv2";
    static final String UPLOAD_PATH = "/v1.0/sites/" + SITE + "/drive/root:/Contracts/C-100/nda.pdf:/content";
    static final String TEAMS_PATH =
            "/v1.0/teams/fbe2bf47-16c8-47cf-b4a5-4b9b187c508b/channels/19%3A4a95f7d8db4c4e7fae857bcebe0623e6@thread.tacv2/messages";
    static final WireMockServer GRAPH = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        GRAPH.start();
        Runtime.getRuntime().addShutdownHook(new Thread(GRAPH::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void graphProperties(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + GRAPH.port();
        String prefix = "operaton.extensions.connector.msgraph.accounts.";
        for (String account : List.of("contracts", "teams")) {
            registry.add(prefix + account + ".tenant-id", () -> "contoso-tenant");
            registry.add(prefix + account + ".authority", () -> base);
            registry.add(prefix + account + ".base-url", () -> base + "/v1.0");
            registry.add(prefix + account + ".retry-delay", () -> "PT0.01S");
        }
        registry.add(prefix + "contracts.default-site-id", () -> SITE);
        registry.add(prefix + "contracts.default-user", () -> "contracts@contoso.com");
    }

    @Autowired
    ContractService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    @BeforeEach
    void stubTokensAndMail() {
        GRAPH.resetAll();
        // client credentials flow:
        // https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow
        GRAPH.stubFor(post(urlEqualTo("/contoso-tenant/oauth2/v2.0/token"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"app-token\"}")));
        // refresh token grant of the Teams account:
        // https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow
        GRAPH.stubFor(
                post(urlEqualTo("/contoso-tenant/oauth2/v2.0/token"))
                        .withRequestBody(containing("grant_type=refresh_token"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"teams-user-token\"}")));
        GRAPH.stubFor(post(urlEqualTo("/v1.0/users/contracts@contoso.com/sendMail"))
                .willReturn(aResponse().withStatus(202)));
    }

    private void stubUpload() {
        GRAPH.stubFor(
                put(urlPathEqualTo(UPLOAD_PATH))
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"id\":\"01BYE5RZ6QN3ZWBTUFOFD3GSPGOHDJD36K\",\"name\":\"nda.pdf\",\"size\":9,"
                                                        + "\"webUrl\":\"https://contoso.sharepoint.com/sites/legal/Contracts/C-100/nda.pdf\",\"file\":{}}")));
        GRAPH.stubFor(post(urlPathEqualTo(TEAMS_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"1616990032035\"}")));
    }

    private String submit() {
        return service.submit("C-100", "nda.pdf", "%PDF-nda!".getBytes(StandardCharsets.UTF_8), "alice@contoso.com");
    }

    private Task approvalTask(String processInstanceId) {
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey("approve")
                .singleResult();
    }

    private List<String> activities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    private void awaitEnded(String processInstanceId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    @Test
    void anApprovedContractIsFiledInSharePointAndAnnouncedInTeams() {
        stubUpload();
        String id = submit();
        taskService.complete(approvalTask(id).getId(), java.util.Map.of("approved", true));
        awaitEnded(id);

        assertThat(activities(id)).contains("file", "notify", "filed").doesNotContain("reject", "resolve");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("filedUrl")
                        .singleResult()
                        .getValue())
                .isEqualTo("https://contoso.sharepoint.com/sites/legal/Contracts/C-100/nda.pdf");
        GRAPH.verify(
                1,
                putRequestedFor(urlPathEqualTo(UPLOAD_PATH))
                        .withQueryParam("@microsoft.graph.conflictBehavior", equalTo("fail"))
                        .withHeader("Authorization", equalTo("Bearer app-token"))
                        .withHeader("Content-Type", equalTo("application/pdf"))
                        .withRequestBody(binaryEqualTo("%PDF-nda!".getBytes(StandardCharsets.UTF_8))));
        GRAPH.verify(
                1,
                postRequestedFor(urlPathEqualTo(TEAMS_PATH))
                        .withHeader("Authorization", equalTo("Bearer teams-user-token"))
                        .withRequestBody(containing("nda.pdf")
                                .and(containing(
                                        "https://contoso.sharepoint.com/sites/legal/Contracts/C-100/nda.pdf"))));
        GRAPH.verify(0, postRequestedFor(urlEqualTo("/v1.0/users/contracts@contoso.com/sendMail")));
    }

    @Test
    void aRejectedContractMailsTheAuthorAndFilesNothing() {
        stubUpload();
        String id = submit();
        taskService.complete(approvalTask(id).getId(), java.util.Map.of("approved", false));
        awaitEnded(id);

        assertThat(activities(id)).contains("reject", "rejected").doesNotContain("file", "notify");
        GRAPH.verify(
                1,
                postRequestedFor(urlEqualTo("/v1.0/users/contracts@contoso.com/sendMail"))
                        .withRequestBody(equalToJson("""
                        {"message": {
                           "subject": "Contract nda.pdf was rejected",
                           "body": {"contentType": "Text",
                                    "content": "Legal rejected contract C-100. Please revise it and submit it again."},
                           "toRecipients": [{"emailAddress": {"address": "alice@contoso.com"}}]}}
                        """)));
        GRAPH.verify(0, putRequestedFor(urlPathEqualTo(UPLOAD_PATH)));
    }

    @Test
    void aNameConflictInTheLibraryRoutesToTheResolveTaskThroughTheBpmnError() {
        // https://learn.microsoft.com/en-us/graph/errors : 409 nameAlreadyExists
        GRAPH.stubFor(
                put(urlPathEqualTo(UPLOAD_PATH))
                        .willReturn(
                                aResponse()
                                        .withStatus(409)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"error\":{\"code\":\"nameAlreadyExists\",\"message\":\"The specified item name already exists.\"}}")));
        String id = submit();
        taskService.complete(approvalTask(id).getId(), java.util.Map.of("approved", true));

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(id)
                                .taskDefinitionKey("resolve")
                                .count())
                        .isEqualTo(1));
        assertThat(activities(id)).contains("file", "nameTaken").doesNotContain("notify");
        assertThat((String) historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("filingProblem")
                        .singleResult()
                        .getValue())
                .contains("HTTP 409", "nameAlreadyExists");
        GRAPH.verify(0, postRequestedFor(urlPathEqualTo(TEAMS_PATH)));
    }

    @Test
    void anUnavailableGraphEndsInAnIncidentAfterTheBoundedRetries() {
        GRAPH.stubFor(put(urlPathEqualTo(UPLOAD_PATH))
                .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "0")));
        String id = submit();
        taskService.complete(approvalTask(id).getId(), java.util.Map.of("approved", true));

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .count())
                        .isEqualTo(1));
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getIncidentMessage())
                .contains("HTTP 503");
        // the upload uses conflictBehavior=fail, so a 503 is not retried inside the call (a repeat
        // could find its own earlier upload and answer 409): one request in the single job
        // execution that R1 allows
        assertThat(GRAPH.countRequestsMatching(
                                putRequestedFor(urlPathEqualTo(UPLOAD_PATH)).build())
                        .getCount())
                .isEqualTo(1);
        assertThat(managementService.createJobQuery().processInstanceId(id).count())
                .isEqualTo(1);
    }
}
