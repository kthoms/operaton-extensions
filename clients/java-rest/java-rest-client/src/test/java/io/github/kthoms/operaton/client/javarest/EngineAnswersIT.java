/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.model.DeploymentWithDefinitionsDto;
import io.github.kthoms.operaton.client.javarest.model.ProcessInstanceWithVariablesDto;
import io.github.kthoms.operaton.client.javarest.model.StartProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.TaskWithAttachmentAndCommentDto;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** What the engine answers in the corners of the REST API that the client has to hand on exactly, on every declared minor. */
class EngineAnswersIT {

    private static ApiClient apiClient;
    private static String deploymentId;
    private static String definitionId;

    @BeforeAll
    static void deploy() throws Exception {
        apiClient = Engine.apiClient();
        DeploymentWithDefinitionsDto deployment =
                Fixture.deployForms(apiClient, "java-rest-client-forms-" + UUID.randomUUID());
        deploymentId = deployment.getId();
        definitionId = deployment
                .getDeployedProcessDefinitions()
                .values()
                .iterator()
                .next()
                .getId();
    }

    @AfterAll
    static void deleteTheDeployment() throws Exception {
        new DeploymentApi(apiClient).deleteDeployment(deploymentId, true, true, true);
    }

    private static ProcessInstanceWithVariablesDto start() throws Exception {
        return new ProcessDefinitionApi(apiClient)
                .startProcessInstance(
                        definitionId, new StartProcessInstanceDto().businessKey("k-" + UUID.randomUUID()));
    }

    @Test
    void aDeployedFormArrivesAsExactlyTheTextTheEngineStoresNotParsedAndPrintedAgain() throws Exception {
        byte[] startForm = Fixture.resource("it-start.form");
        byte[] taskForm = Fixture.resource("it-task.form");
        ProcessDefinitionApi definitions = new ProcessDefinitionApi(apiClient);

        BinaryContent byId = definitions.getDeployedStartForm(definitionId);
        BinaryContent byKey = definitions.getDeployedStartFormByKey("it-form");
        TaskWithAttachmentAndCommentDto task = new TaskApi(apiClient)
                .getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .processInstanceId(start().getId())
                        .build())
                .get(0);
        BinaryContent ofTask = new TaskApi(apiClient).getDeployedForm(task.getId());

        // the files have layout, an escape and a number form that a parse and a print would change
        assertThat(new String(startForm, StandardCharsets.UTF_8)).contains("\"type\"  :  \"default\"");
        assertThat(new String(taskForm, StandardCharsets.UTF_8)).contains("2.50, 1e3");
        assertThat(byId.getBytes()).isEqualTo(startForm);
        assertThat(byKey.getBytes()).isEqualTo(startForm);
        assertThat(ofTask.getBytes()).isEqualTo(taskForm);
        assertThat(byId.text()).isEqualTo(new String(startForm, StandardCharsets.UTF_8));
    }

    @Test
    void anEmptyFileVariableIsAnEmptyFileWithItsNameNeverNullOrAnError() throws Exception {
        ProcessInstanceApi instances = new ProcessInstanceApi(apiClient);
        String id = start().getId();

        instances.setProcessInstanceVariableBinary(id, "empty", BinaryContent.of("empty.bin", new byte[0]), "File");
        BinaryContent file = instances.getProcessInstanceVariableBinary(id, "empty");

        assertThat(file).isNotNull();
        assertThat(file.getBytes()).isEmpty();
        assertThat(file.size()).isZero();
        assertThat(file.getFileName()).isEqualTo("empty.bin");
        assertThat(file.getContentType()).isNotBlank();
    }

    @Test
    void anUploadNameThatTheClientAcceptsArrivesAtTheEngineUnchangedAlsoWithATrailingBackslash() throws Exception {
        ProcessInstanceApi instances = new ProcessInstanceApi(apiClient);
        String id = start().getId();
        List<String> names = List.of(
                "a b.bin",
                "a\\b",
                "trailing\\",
                "a/b",
                "a;b",
                "a%22b",
                "a''b",
                "\u00fc \u65e5\u672c.bin",
                "a=?UTF-8?Q?b?=.bpmn",
                "(=?UTF-8?Q?a=20b?=).bpmn",
                "=?UTF-8?Q?a b?=");
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            instances.setProcessInstanceVariableBinary(id, "f" + i, BinaryContent.of(name, new byte[] {1, 2}), "File");
            // the engine keeps the name in the variable's value info (its Content-Disposition header leaves out a
            // non-ASCII name)
            assertThat(instances
                            .getProcessInstanceVariable(id, "f" + i, false)
                            .getValueInfo()
                            .get("filename"))
                    .as("name " + name)
                    .isEqualTo(name);
        }
    }

    @Test
    void aDoubleVariableComesBackAsExactlyTheSameValueOnEveryMinor() throws Exception {
        ProcessInstanceApi instances = new ProcessInstanceApi(apiClient);
        String id = start().getId();
        double[] values = {907.3038322028689, 0.9046212365765801};
        for (int i = 0; i < values.length; i++) {
            instances.setProcessInstanceVariable(
                    id,
                    "d" + i,
                    new io.github.kthoms.operaton.client.javarest.model.VariableValueDto()
                            .type("Double")
                            .value(values[i]));
            Object read =
                    instances.getProcessInstanceVariable(id, "d" + i, null).getValue();
            assertThat(((Number) read).doubleValue()).as("value " + values[i]).isEqualTo(values[i]);
        }
    }

    @Test
    void anUnknownQueryParameterAndAnUnknownBodyFieldAreIgnoredByTheEngineAndChangeNothing() throws Exception {
        String businessKey = "unknown-" + UUID.randomUUID();
        // a body field the document does not have, next to one it has
        HttpExchange.Answer started = HttpExchange.send(
                apiClient,
                "startProcessInstance",
                HttpRequest.newBuilder(
                                URI.create(apiClient.getBaseUri() + "/process-definition/" + definitionId + "/start"))
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"businessKey\":\"" + businessKey + "\",\"aFieldThatDoesNotExist\":{\"a\":[1,2]}}")));
        ProcessInstanceWithVariablesDto instance =
                started.json(apiClient.getObjectMapper(), ProcessInstanceWithVariablesDto.class);
        assertThat(instance.getBusinessKey()).isEqualTo(businessKey);

        // a query parameter the document does not have: the same list as without it
        String base = apiClient.getBaseUri() + "/task?processInstanceId=" + instance.getId();
        List<?> without = tasks(base);
        List<?> with = tasks(base + "&aParameterThatDoesNotExist=1");
        assertThat(without).hasSize(1);
        assertThat(with).isEqualTo(without);
    }

    private static List<TaskWithAttachmentAndCommentDto> tasks(String url) throws Exception {
        return HttpExchange.send(
                        apiClient,
                        "getTasks",
                        HttpRequest.newBuilder(URI.create(url))
                                .header("Accept", "application/json")
                                .GET())
                .json(
                        apiClient.getObjectMapper(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<TaskWithAttachmentAndCommentDto>>() {});
    }
}
