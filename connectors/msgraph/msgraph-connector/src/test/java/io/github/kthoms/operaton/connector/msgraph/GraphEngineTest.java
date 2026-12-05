/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The connectors and the delegates inside a real embedded engine (H2, Connect plugin and {@link
 * GraphConnectorPlugin} from {@code operaton.cfg.xml}) against the stubbed token endpoint and Graph.
 * Payloads are the examples of the Graph REST reference, see {@link GraphActionTest}.
 */
class GraphEngineTest {

    static {
        // the engine configuration reads the stub server's port from a system property set by GraphStub
        GraphStub.url();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static final String DRIVE = "/v1.0/drives/b!defaultDrive";

    @BeforeEach
    void resetStubs() {
        GraphStub.reset();
        // the delegated account (refresh token grant) gets another access token than the app account
        GraphStub.SERVER.stubFor(
                post(urlEqualTo(GraphStub.TOKEN_PATH))
                        .withRequestBody(containing("grant_type=refresh_token"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"token_type\":\"Bearer\",\"expires_in\":3599,\"access_token\":\"delegated-token\"}")));
    }

    private static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("msgraph-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    private static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static void stubContractFlow() {
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(DRIVE + "/root:/Contracts/C-1/signed.pdf:/content"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"item-1\",\"name\":\"signed.pdf\",\"size\":13,"
                                + "\"webUrl\":\"https://contoso.sharepoint.com/Contracts/C-1/signed.pdf\","
                                + "\"parentReference\":{\"driveId\":\"b!defaultDrive\"},\"file\":{}}")));
        stubDownload("item-1", "signed.pdf", "%PDF-signed!!");
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo(DRIVE + "/root:/Contracts/C-1:/children"))
                        .willReturn(
                                aResponse()
                                        .withBody(
                                                "{\"value\":[{\"id\":\"item-1\",\"name\":\"signed.pdf\",\"size\":13,\"file\":{\"mimeType\":\"application/pdf\"}}]}")));
        GraphStub.SERVER.stubFor(post(urlPathEqualTo("/v1.0/teams/team-1/channels/19%3Aabc@thread.tacv2/messages"))
                .willReturn(aResponse().withStatus(201).withBody("{\"id\":\"1616990032035\"}")));
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/planner/tasks"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"id\":\"planner-task-1\",\"title\":\"File contract C-1\"}")));
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/users/robot@contoso.com/todo/lists/list-1/tasks"))
                .willReturn(
                        aResponse().withStatus(201).withBody("{\"id\":\"todo-task-1\",\"status\":\"notStarted\"}")));
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail"))
                .willReturn(aResponse().withStatus(202).withHeader("request-id", "mail-1")));
    }

    private static void stubDownload(String itemId, String name, String content) {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo(DRIVE + "/items/" + itemId))
                .willReturn(aResponse()
                        .withBody("{\"id\":\"" + itemId + "\",\"name\":\"" + name + "\",\"size\":" + content.length()
                                + ",\"parentReference\":{\"driveId\":\"b!defaultDrive\"},"
                                + "\"file\":{\"mimeType\":\"application/pdf\"}}")));
        GraphStub.SERVER.stubFor(get(urlPathEqualTo(DRIVE + "/items/" + itemId + "/content"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", GraphStub.url() + "/files/" + itemId)));
        GraphStub.SERVER.stubFor(
                get(urlEqualTo("/files/" + itemId)).willReturn(aResponse().withBody(content)));
    }

    @Test
    void theConnectorsRunAContractProcessEndToEnd() throws Exception {
        deploy("msgraph-connectors");
        stubContractFlow();
        FileValue document = Variables.fileValue("signed.pdf")
                .file("%PDF-signed!!".getBytes(StandardCharsets.UTF_8))
                .mimeType("application/pdf")
                .create();
        Map<String, Object> variables = new HashMap<>();
        variables.put("document", document);
        variables.put("contractId", "C-1");
        variables.put("teamId", "team-1");
        variables.put("channelId", "19:abc@thread.tacv2");
        variables.put("planId", "plan-1");
        variables.put("assignee", "fbab97d0-4932-4511-b675-204639209557");
        variables.put("todoListId", "list-1");
        variables.put("recipient", "legal@contoso.com");

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("msgraph-connectors", variables);

        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isZero();
        assertThat(historic(instance, "itemId")).isEqualTo("item-1");
        assertThat(historic(instance, "webUrl")).isEqualTo("https://contoso.sharepoint.com/Contracts/C-1/signed.pdf");
        assertThat(historic(instance, "downloadedText")).isEqualTo("%PDF-signed!!");
        assertThat(historic(instance, "downloadedName")).isEqualTo("signed.pdf");
        FileValue downloaded = (FileValue) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("downloadedFile")
                .singleResult()
                .getTypedValue();
        assertThat(downloaded.getFilename()).isEqualTo("signed.pdf");
        assertThat(downloaded.getMimeType()).isEqualTo("application/pdf");
        try (InputStream in = downloaded.getValue()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("%PDF-signed!!");
        }
        assertThat(historic(instance, "listCount")).isEqualTo(1);
        assertThat((String) historic(instance, "listJson")).contains("\"name\":\"signed.pdf\"");
        assertThat(historic(instance, "messageId")).isEqualTo("1616990032035");
        assertThat(historic(instance, "plannerTaskId")).isEqualTo("planner-task-1");
        assertThat(historic(instance, "todoTaskId")).isEqualTo("todo-task-1");
        assertThat(historic(instance, "mailAccepted")).isEqualTo(true);
        assertThat(historic(instance, "mailRequestId")).isEqualTo("mail-1");

        // the app account used the client credentials token, the delegated account the refresh token one
        GraphStub.SERVER.verify(getRequestedFor(urlPathEqualTo(DRIVE + "/root:/Contracts/C-1:/children"))
                .withHeader("Authorization", equalTo("Bearer " + GraphStub.TOKEN)));
        GraphStub.SERVER.verify(
                postRequestedFor(urlPathEqualTo("/v1.0/teams/team-1/channels/19%3Aabc@thread.tacv2/messages"))
                        .withHeader("Authorization", equalTo("Bearer delegated-token"))
                        .withRequestBody(containing(
                                "Contract C-1 signed: https://contoso.sharepoint.com/Contracts/C-1/signed.pdf")));
        GraphStub.SERVER.verify(postRequestedFor(urlEqualTo("/v1.0/users/robot@contoso.com/todo/lists/list-1/tasks"))
                .withHeader("Authorization", equalTo("Bearer delegated-token")));
        LoggedRequest mail = GraphStub.SERVER
                .findAll(postRequestedFor(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail")))
                .get(0);
        assertThat(mail.getBodyAsString())
                .contains("\"name\":\"signed.txt\"", "legal@contoso.com", "#microsoft.graph.fileAttachment")
                .contains("JVBERi1zaWduZWQhIQ=="); // base64 of "%PDF-signed!!"
    }

    @Test
    void theDelegatesKeepFileVariableMetadataAndWriteResultVariables() throws Exception {
        deploy("msgraph-delegates");
        GraphStub.SERVER.stubFor(put(urlPathEqualTo(DRIVE + "/root:/Delegates/offer.pdf:/content"))
                .willReturn(
                        aResponse().withStatus(201).withBody("{\"id\":\"item-9\",\"name\":\"offer.pdf\",\"size\":5}")));
        stubDownload("item-9", "offer.pdf", "offer");
        GraphStub.SERVER.stubFor(post(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail"))
                .willReturn(aResponse().withStatus(202)));
        FileValue document = Variables.fileValue("offer.pdf")
                .file("offer".getBytes(StandardCharsets.UTF_8))
                .mimeType("application/pdf")
                .create();

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "msgraph-delegates",
                        Map.of("document", document, "name", "offer.pdf", "recipient", "hr@contoso.com"));

        assertThat(historic(instance, "upItemId")).isEqualTo("item-9");
        assertThat(historic(instance, "mailAccepted")).isEqualTo(true);
        assertThat(historic(instance, "mailAttachmentCount")).isEqualTo(1);
        FileValue downloaded = (FileValue) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("downloaded")
                .singleResult()
                .getTypedValue();
        assertThat(downloaded.getFilename()).isEqualTo("offer.pdf");
        assertThat(downloaded.getMimeType()).isEqualTo("application/pdf");
        // the file variable's own content type and name reached Graph (connectors lose them, delegates keep them)
        GraphStub.SERVER.verify(com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor(
                        urlPathEqualTo(DRIVE + "/root:/Delegates/offer.pdf:/content"))
                .withHeader("Content-Type", equalTo("application/pdf")));
        assertThat(GraphStub.SERVER
                        .findAll(postRequestedFor(urlEqualTo("/v1.0/users/robot@contoso.com/sendMail")))
                        .get(0)
                        .getBodyAsString())
                .contains("\"name\":\"offer.pdf\"", "\"contentType\":\"application/pdf\"");
    }

    @Test
    void aMissingFileCatchesAsABpmnErrorForTheConnectorAndTheDelegate() {
        deploy("msgraph-not-found-connector", "msgraph-not-found-delegate");
        // https://learn.microsoft.com/en-us/graph/errors#error-resource-type
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo(DRIVE + "/root:/Contracts/missing.pdf:"))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"error\":{\"code\":\"itemNotFound\",\"message\":\"The resource could not be found.\"}}")));

        for (String process : new String[] {"msgraph-not-found-connector", "msgraph-not-found-delegate"}) {
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey(process);

            assertThat(engine.getHistoryService()
                            .createHistoricActivityInstanceQuery()
                            .processInstanceId(instance.getId())
                            .list())
                    .as(process)
                    .extracting(HistoricActivityInstance::getActivityId)
                    .contains("notFound", "handled")
                    .doesNotContain("end");
            assertThat((String) historic(instance, "problem")).as(process).contains("itemNotFound", "HTTP 404");
        }
    }

    @Test
    void withoutBpmnErrorOnAMissingFileFailsTheCallLoudly() {
        deploy("msgraph-not-found-unmapped");
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo(DRIVE + "/root:/Contracts/missing.pdf:"))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withBody(
                                                "{\"error\":{\"code\":\"itemNotFound\",\"message\":\"The resource could not be found.\"}}")));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("msgraph-not-found-unmapped"))
                .hasStackTraceContaining("GraphApiException")
                .hasStackTraceContaining("HTTP 404 itemNotFound");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aServerErrorIsAnExceptionAfterTheBoundedRetries() {
        deploy("msgraph-not-found-unmapped");
        GraphStub.SERVER.stubFor(get(urlPathEqualTo(DRIVE + "/root:/Contracts/missing.pdf:"))
                .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "0")));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("msgraph-not-found-unmapped"))
                .hasStackTraceContaining("HTTP 503");
        // the default is 2 retries: 1 request + 2 retries
        GraphStub.SERVER.verify(3, getRequestedFor(urlPathEqualTo(DRIVE + "/root:/Contracts/missing.pdf:")));
    }
}
