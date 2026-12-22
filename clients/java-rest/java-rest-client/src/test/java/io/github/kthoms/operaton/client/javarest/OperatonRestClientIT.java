/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.ExternalTaskApi;
import io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.HistoricVariableInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.MessageApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import io.github.kthoms.operaton.client.javarest.model.CompleteExternalTaskDto;
import io.github.kthoms.operaton.client.javarest.model.CompleteTaskDto;
import io.github.kthoms.operaton.client.javarest.model.CorrelationMessageDto;
import io.github.kthoms.operaton.client.javarest.model.DeploymentResourceDto;
import io.github.kthoms.operaton.client.javarest.model.DeploymentWithDefinitionsDto;
import io.github.kthoms.operaton.client.javarest.model.FetchExternalTaskTopicDto;
import io.github.kthoms.operaton.client.javarest.model.FetchExternalTasksDto;
import io.github.kthoms.operaton.client.javarest.model.HistoricProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.HistoricVariableInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.LockedExternalTaskDto;
import io.github.kthoms.operaton.client.javarest.model.ProcessDefinitionDiagramDto;
import io.github.kthoms.operaton.client.javarest.model.ProcessInstanceWithVariablesDto;
import io.github.kthoms.operaton.client.javarest.model.StartProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.TaskDto;
import io.github.kthoms.operaton.client.javarest.model.TaskQueryDto;
import io.github.kthoms.operaton.client.javarest.model.TaskWithAttachmentAndCommentDto;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The client against a real engine of the pinned Operaton version ({@link Engine}): the same assertions run unchanged on every
 * declared minor. Every test starts its own process instance of the model of {@code it/it-flow.bpmn}, which waits in a user
 * task, then for a message, then in an external task.
 */
class OperatonRestClientIT {

    private static ApiClient apiClient;
    private static DeploymentApi deployments;
    private static ProcessDefinitionApi definitions;
    private static ProcessInstanceApi instances;
    private static TaskApi tasks;
    private static String deploymentId;
    private static String definitionId;

    @BeforeAll
    static void deploy() throws Exception {
        apiClient = Engine.apiClient();
        deployments = new DeploymentApi(apiClient);
        definitions = new ProcessDefinitionApi(apiClient);
        instances = new ProcessInstanceApi(apiClient);
        tasks = new TaskApi(apiClient);

        DeploymentWithDefinitionsDto deployment =
                Fixture.deployFlowWithDiagram(apiClient, "java-rest-client-it-" + UUID.randomUUID());
        deploymentId = deployment.getId();
        assertThat(deployment.getDeployedProcessDefinitions()).hasSize(1);
        definitionId = deployment
                .getDeployedProcessDefinitions()
                .values()
                .iterator()
                .next()
                .getId();
    }

    @AfterAll
    static void deleteTheDeployment() throws Exception {
        deployments.deleteDeployment(deploymentId, true, true, true);

        assertThatThrownBy(() -> deployments.getDeployment(deploymentId))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(404);
                    assertThat(e.getEngineErrorType()).isEqualTo("InvalidRequestException");
                });
        assertThat(definitions.getProcessDefinitions(ProcessDefinitionApi.APIGetProcessDefinitionsRequest.newBuilder()
                        .deploymentId(deploymentId)
                        .build()))
                .isEmpty();
    }

    private static ProcessInstanceWithVariablesDto start(Map<String, VariableValueDto> variables) throws Exception {
        return definitions.startProcessInstanceByKey(
                Fixture.PROCESS_KEY,
                new StartProcessInstanceDto().variables(variables).businessKey("order-" + UUID.randomUUID()));
    }

    private static TaskWithAttachmentAndCommentDto taskOf(String processInstanceId) throws Exception {
        List<TaskWithAttachmentAndCommentDto> found = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                .processInstanceId(processInstanceId)
                .build());
        assertThat(found).hasSize(1);
        return found.get(0);
    }

    private static VariableValueDto string(String value) {
        return new VariableValueDto().type("String").value(value);
    }

    // ------------------------------------------------------------------------------------------------- version

    @Test
    void theRestApiVersionIsTheVersionOfTheEngineUnderTest() throws Exception {
        assertThat(new VersionApi(apiClient).getRestAPIVersion().getVersion()).isEqualTo(Engine.VERSION);
        assertThat(OperatonRestApi.COMPATIBLE_OPERATON_MINORS)
                .as("the minor of the engine under test is one the client declares")
                .contains(Engine.VERSION.substring(0, Engine.VERSION.lastIndexOf('.')));
    }

    // ------------------------------------------------------------------------------------------------- start,
    // variables, query

    @Test
    void startWithTypedVariablesReadThemBackAndQueryTheTask() throws Exception {
        Map<String, VariableValueDto> variables = new LinkedHashMap<>();
        variables.put("customer", string("Ünïcödé Ltd. ✓"));
        variables.put("dateLike", string("2030-01-23T13:42:42.000+0200"));
        variables.put("quantity", new VariableValueDto().type("Integer").value(2147483647));
        variables.put("serial", new VariableValueDto().type("Long").value(9007199254740993L));
        variables.put("price", new VariableValueDto().type("Double").value(19.99d));
        variables.put("express", new VariableValueDto().type("Boolean").value(true));
        variables.put("note", new VariableValueDto().type("Null").value(null));
        variables.put("payload", new VariableValueDto().type("Json").value("{\"a\": 1,  \"b\":[true,null]}"));

        ProcessInstanceWithVariablesDto started = start(variables);
        String id = started.getId();

        // deserializeValues=false: the engine then returns the stored text of a Json variable, not the parsed tree it
        // serializes otherwise
        Map<String, VariableValueDto> read = instances.getProcessInstanceVariables(id, false);
        assertThat(read.get("customer").getValue()).isEqualTo("Ünïcödé Ltd. ✓");
        assertThat(read.get("dateLike").getValue())
                .as("a string that looks like a date stays a string")
                .isEqualTo("2030-01-23T13:42:42.000+0200");
        assertThat(read.get("quantity").getValue()).isEqualTo(2147483647);
        assertThat(read.get("quantity").getType()).isEqualTo("Integer");
        assertThat(read.get("serial").getValue())
                .as("a 64-bit integer keeps all its digits")
                .isEqualTo(9007199254740993L);
        assertThat(read.get("serial").getType()).isEqualTo("Long");
        assertThat(read.get("price").getValue()).isEqualTo(19.99d);
        assertThat(read.get("express").getValue()).isEqualTo(true);
        assertThat(read.get("note").getValue()).isNull();
        assertThat(read.get("payload").getType()).isEqualTo("Json");
        assertThat(read.get("payload").getValue())
                .as("the text of a Json variable is not parsed")
                .isEqualTo("{\"a\": 1,  \"b\":[true,null]}");

        TaskWithAttachmentAndCommentDto task = taskOf(id);
        assertThat(task.getName()).isEqualTo("Review order");
        assertThat(task.getAssignee()).isEqualTo("demo");
        assertThat(task.getProcessDefinitionId()).isEqualTo(definitionId);
        assertThat(task.getCreated()).isNotNull();

        List<TaskWithAttachmentAndCommentDto> queried = tasks.queryTasks(TaskApi.APIQueryTasksRequest.newBuilder()
                .taskQueryDto(new TaskQueryDto().processInstanceId(id).assignee("demo"))
                .build());
        assertThat(queried).extracting(TaskWithAttachmentAndCommentDto::getId).containsExactly(task.getId());

        List<?> instancesFound =
                instances.getProcessInstances(ProcessInstanceApi.APIGetProcessInstancesRequest.newBuilder()
                        .processInstanceIds(id)
                        .build());
        assertThat(instancesFound).hasSize(1);
    }

    // ------------------------------------------------------------------------------------------------- dates

    @ParameterizedTest(name = "due date with offset {0}")
    @ValueSource(strings = {"+00:00", "+02:00", "+05:30", "-03:30", "-08:00"})
    void aDueDateIsSetReadBackAndFoundByQueryEqualToTheMillisecond(String offset) throws Exception {
        String id = start(Map.of()).getId();
        TaskWithAttachmentAndCommentDto task = taskOf(id);
        // microseconds on purpose: the client cuts them off, it does not let the engine read them as milliseconds
        OffsetDateTime due = OffsetDateTime.parse("2031-02-03T13:42:42.123456" + offset);
        Instant expected = due.toInstant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);

        tasks.updateTask(
                task.getId(),
                new TaskDto().name(task.getName()).assignee(task.getAssignee()).due(due));

        TaskWithAttachmentAndCommentDto read = tasks.getTask(task.getId());
        assertThat(read.getDue().toInstant()).as("read back").isEqualTo(expected);
        assertThat(read.getDue().toInstant().toEpochMilli())
                .isEqualTo(due.toInstant().toEpochMilli());

        String exact = OperatonDates.format(due);
        List<TaskWithAttachmentAndCommentDto> byString = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                .processInstanceId(id)
                .dueDate(exact)
                .build());
        assertThat(byString)
                .as("found by the string filter dueDate=" + exact)
                .extracting(TaskWithAttachmentAndCommentDto::getId)
                .containsExactly(task.getId());

        List<TaskWithAttachmentAndCommentDto> before = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                .processInstanceId(id)
                .dueBefore(OperatonDates.format(due.plus(Duration.ofMillis(1))))
                .dueAfter(OperatonDates.format(due.minus(Duration.ofMillis(1))))
                .build());
        assertThat(before).as("found within the millisecond").hasSize(1);

        List<TaskWithAttachmentAndCommentDto> notAfter = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                .processInstanceId(id)
                .dueAfter(OperatonDates.format(due))
                .build());
        assertThat(notAfter).as("not after itself").isEmpty();

        List<TaskWithAttachmentAndCommentDto> byTypedQuery = tasks.queryTasks(TaskApi.APIQueryTasksRequest.newBuilder()
                .taskQueryDto(new TaskQueryDto().processInstanceId(id).dueDate(due))
                .build());
        assertThat(byTypedQuery)
                .as("found by a typed date in a POST query")
                .extracting(TaskWithAttachmentAndCommentDto::getId)
                .containsExactly(task.getId());
    }

    @Test
    void aDateWithAZeroUtcOffsetAndZeroMillisecondsIsAccepted() throws Exception {
        String id = start(Map.of()).getId();
        TaskWithAttachmentAndCommentDto task = taskOf(id);
        OffsetDateTime due = OffsetDateTime.of(1999, 12, 31, 23, 59, 59, 0, ZoneOffset.UTC);

        tasks.updateTask(task.getId(), new TaskDto().name(task.getName()).due(due));

        assertThat(tasks.getTask(task.getId()).getDue().toInstant()).isEqualTo(due.toInstant());
    }

    @Test
    void theEngineStillRefusesTheFormsTheClientNeverSends() {
        for (String form :
                List.of("2030-01-23T13:42:42Z", "2030-01-23T13:42:42.000+02:00", "2030-01-23T13:42:42+0200")) {
            assertThatThrownBy(() -> tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                            .dueAfter(form)
                            .build()))
                    .as(form)
                    .isInstanceOfSatisfying(
                            ApiException.class, e -> assertThat(e.getCode()).isEqualTo(400));
        }
    }

    // ------------------------------------------------------------------------------------------------- complete,
    // history, message, external task

    @Test
    void completeTheTaskCorrelateTheMessageAndRunTheExternalTaskToTheEnd() throws Exception {
        String id = start(Map.of("order", string("o-1"))).getId();

        // user task
        TaskWithAttachmentAndCommentDto task = taskOf(id);
        tasks.complete(
                task.getId(),
                new CompleteTaskDto()
                        .putVariablesItem(
                                "approved",
                                new VariableValueDto().type("Boolean").value(true)));
        assertThat(tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .processInstanceId(id)
                        .build()))
                .isEmpty();

        // history variables
        List<HistoricVariableInstanceDto> history = new HistoricVariableInstanceApi(apiClient)
                .getHistoricVariableInstances(
                        HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                                .processInstanceId(id)
                                .build());
        assertThat(history)
                .extracting(HistoricVariableInstanceDto::getName)
                .containsExactlyInAnyOrder("order", "approved");
        assertThat(history)
                .filteredOn(v -> v.getName().equals("approved"))
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.getValue()).isEqualTo(true);
                    assertThat(v.getType()).isEqualTo("Boolean");
                });

        // message
        var result = new MessageApi(apiClient)
                .deliverMessage(new CorrelationMessageDto()
                        .messageName("payment-received")
                        .processInstanceId(id)
                        .putProcessVariablesItem(
                                "paid", new VariableValueDto().type("Double").value(42.5d))
                        .resultEnabled(true));
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getExecution().getProcessInstanceId()).isEqualTo(id);

        // external task: fetch and lock, complete
        ExternalTaskApi externalTasks = new ExternalTaskApi(apiClient);
        String worker = "worker-" + UUID.randomUUID();
        List<LockedExternalTaskDto> locked = await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(
                        () -> externalTasks.fetchAndLock(new FetchExternalTasksDto()
                                .workerId(worker)
                                .maxTasks(10)
                                .addTopicsItem(new FetchExternalTaskTopicDto()
                                        .topicName("ship-order")
                                        .lockDuration(60_000L)
                                        .addVariablesItem("order")
                                        .addVariablesItem("paid"))),
                        found -> found.stream().anyMatch(t -> id.equals(t.getProcessInstanceId())));
        LockedExternalTaskDto mine = locked.stream()
                .filter(t -> id.equals(t.getProcessInstanceId()))
                .findFirst()
                .orElseThrow();
        assertThat(mine.getTopicName()).isEqualTo("ship-order");
        assertThat(mine.getWorkerId()).isEqualTo(worker);
        assertThat(mine.getVariables().get("order").getValue()).isEqualTo("o-1");
        assertThat(mine.getVariables().get("paid").getValue()).isEqualTo(42.5d);
        assertThat(mine.getLockExpirationTime()).isAfter(OffsetDateTime.now().minusMinutes(1));

        externalTasks.completeExternalTaskResource(
                mine.getId(),
                new CompleteExternalTaskDto().workerId(worker).putVariablesItem("shipment", string("tracking-123")));

        HistoricProcessInstanceDto ended = await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(
                        () -> new HistoricProcessInstanceApi(apiClient).getHistoricProcessInstance(id),
                        h -> h.getEndTime() != null);
        assertThat(ended.getState()).isEqualTo(HistoricProcessInstanceDto.StateEnum.COMPLETED);
        assertThat(ended.getBusinessKey()).startsWith("order-");
        assertThat(ended.getStartTime()).isBeforeOrEqualTo(ended.getEndTime());
    }

    // ------------------------------------------------------------------------------------------------- binary

    @Test
    void theBpmnXmlTheDiagramAndTheDeployedResourcesArriveByteForByte() throws Exception {
        ProcessDefinitionDiagramDto xml = definitions.getProcessDefinitionBpmn20Xml(definitionId);
        assertThat(xml.getBpmn20Xml()).isEqualTo(Fixture.bpmn());

        BinaryContent diagram = definitions.getProcessDefinitionDiagram(definitionId);
        assertThat(diagram.getBytes()).isEqualTo(Fixture.DIAGRAM);
        assertThat(diagram.getContentType()).startsWith("image/png");

        List<DeploymentResourceDto> resources = deployments.getDeploymentResources(deploymentId);
        assertThat(resources)
                .extracting(DeploymentResourceDto::getName)
                .containsExactlyInAnyOrder(Fixture.BPMN_RESOURCE, Fixture.DIAGRAM_RESOURCE);
        String pngId = resources.stream()
                .filter(r -> r.getName().equals(Fixture.DIAGRAM_RESOURCE))
                .findFirst()
                .orElseThrow()
                .getId();
        assertThat(deployments.getDeploymentResourceData(deploymentId, pngId).getBytes())
                .isEqualTo(Fixture.DIAGRAM);
    }

    @Test
    void aBinaryVariableIsUploadedAndReadBackByteForByte() throws Exception {
        String id = start(Map.of()).getId();

        instances.setProcessInstanceVariableBinary(id, "blob", BinaryContent.of("blob.bin", Fixture.DIAGRAM), "Bytes");

        BinaryContent back = instances.getProcessInstanceVariableBinary(id, "blob");
        assertThat(back.getBytes()).isEqualTo(Fixture.DIAGRAM);
        assertThat(instances.getProcessInstanceVariable(id, "blob", false).getType())
                .isEqualTo("Bytes");
    }

    @Test
    void aFileVariableKeepsItsFileNameAndContent() throws Exception {
        String id = start(Map.of()).getId();
        byte[] content = "Größe ✓\nzweite Zeile".getBytes(StandardCharsets.UTF_8);

        instances.setProcessInstanceVariableBinary(
                id, "report", BinaryContent.of("größe.txt", "text/plain; charset=UTF-8", content), "File");

        BinaryContent back = instances.getProcessInstanceVariableBinary(id, "report");
        assertThat(back.getBytes()).isEqualTo(content);
        VariableValueDto info = instances.getProcessInstanceVariable(id, "report", false);
        assertThat(info.getType()).isEqualTo("File");
        assertThat(info.getValueInfo()).containsEntry("filename", "größe.txt");
    }

    // ------------------------------------------------------------------------------------------------- errors

    @Test
    void notFoundIsRaisedWithTheEnginesTypeAndMessage() {
        assertThatThrownBy(() -> definitions.getProcessDefinition("does-not-exist"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(404);
                    assertThat(e.getEngineErrorType()).isEqualTo("InvalidRequestException");
                    assertThat(e.getEngineErrorMessage()).isNotBlank();
                    assertThat(e.getResponseBody()).contains(e.getEngineErrorMessage());
                });
    }

    @Test
    void badRequestIsRaisedWithTheEnginesTypeAndMessage() {
        assertThatThrownBy(() ->
                        start(Map.of("x", new VariableValueDto().type("Integer").value("not a number"))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(400);
                    assertThat(e.getEngineErrorType()).isNotBlank();
                    assertThat(e.getEngineErrorMessage()).isNotBlank();
                });
    }

    @Test
    void anUnknownKeyIsNotFoundWhenStarting() {
        assertThatThrownBy(
                        () -> definitions.startProcessInstanceByKey("no-such-process", new StartProcessInstanceDto()))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isIn(400, 404));
    }
}
