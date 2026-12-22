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

    /** updateTask replaces the whole task: start from the task that was read and copy every field the engine accepts. */
    private static TaskDto taskDtoOf(TaskWithAttachmentAndCommentDto task) {
        return new TaskDto()
                .name(task.getName())
                .description(task.getDescription())
                .priority(task.getPriority())
                .assignee(task.getAssignee())
                .owner(task.getOwner())
                .delegationState(
                        task.getDelegationState() == null
                                ? null
                                : TaskDto.DelegationStateEnum.fromValue(
                                        task.getDelegationState().getValue()))
                .due(task.getDue())
                .followUp(task.getFollowUp())
                .parentTaskId(task.getParentTaskId())
                .caseInstanceId(task.getCaseInstanceId())
                .tenantId(task.getTenantId());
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

        tasks.updateTask(task.getId(), taskDtoOf(task).due(due));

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
    void settingTheDueDateKeepsWhatTheTaskHadWhenTheReadTaskIsTheStart() throws Exception {
        String id = start(Map.of()).getId();
        TaskWithAttachmentAndCommentDto task = taskOf(id);
        tasks.updateTask(
                task.getId(),
                taskDtoOf(task)
                        .description("Check the order")
                        .priority(77)
                        .assignee("demo")
                        .owner("boss"));
        TaskWithAttachmentAndCommentDto before = tasks.getTask(task.getId());
        OffsetDateTime due = OffsetDateTime.of(2032, 5, 6, 7, 8, 9, 0, ZoneOffset.UTC);

        tasks.updateTask(before.getId(), taskDtoOf(before).due(due));

        TaskWithAttachmentAndCommentDto after = tasks.getTask(task.getId());
        assertThat(after.getDue().toInstant()).isEqualTo(due.toInstant());
        assertThat(after.getAssignee()).isEqualTo("demo");
        assertThat(after.getOwner()).isEqualTo("boss");
        assertThat(after.getPriority()).isEqualTo(77);
        assertThat(after.getDescription()).isEqualTo("Check the order");
    }

    @Test
    void updateTaskReplacesTheWholeTaskSoWhatIsNotSentIsCleared() throws Exception {
        String id = start(Map.of()).getId();
        TaskWithAttachmentAndCommentDto task = taskOf(id);
        tasks.updateTask(
                task.getId(), taskDtoOf(task).description("kept?").priority(77).assignee("demo"));

        tasks.updateTask(
                task.getId(),
                new TaskDto().name(task.getName()).due(OffsetDateTime.of(2032, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)));

        TaskWithAttachmentAndCommentDto after = tasks.getTask(task.getId());
        assertThat(after.getAssignee()).isNull();
        assertThat(after.getDescription()).isNull();
        assertThat(after.getPriority()).isZero();
    }

    @Test
    void aDateObjectInAnUntypedVariableValueIsStoredAsTheSameInstant() throws Exception {
        java.util.Date date = java.util.Date.from(Instant.parse("2031-02-03T08:12:42.123Z"));
        String id = start(Map.of("when", new VariableValueDto().type("Date").value(date)))
                .getId();

        VariableValueDto read = instances.getProcessInstanceVariable(id, "when", true);

        assertThat(read.getType()).isEqualTo("Date");
        assertThat(OperatonDates.parse(String.valueOf(read.getValue())).toInstant())
                .isEqualTo(date.toInstant());
    }

    @Test
    void deletingAVariableNamedDotDotIsRefusedBeforeSendingAndTheInstanceStillExists() throws Exception {
        String id = start(Map.of("keep", string("me"))).getId();

        assertThatThrownBy(() -> instances.deleteProcessInstanceVariable(id, ".."))
                .isInstanceOfSatisfying(
                        ApiException.class, e -> assertThat(e.getCode()).isEqualTo(400));

        assertThat(instances.getProcessInstance(id).getId()).isEqualTo(id);
        assertThat(instances.getProcessInstanceVariables(id, true)).containsKey("keep");
    }

    @Test
    void aStringAndANumberWorkAsTheBareObjectVariableValueFilterOfTheHistory() throws Exception {
        String id = start(Map.of(
                        "customer", string("ACME Corp. 100%"),
                        "amount", new VariableValueDto().type("Integer").value(4200),
                        "label", string("4200")))
                .getId();
        var history = new io.github.kthoms.operaton.client.javarest.api.HistoricVariableInstanceApi(apiClient);

        var byString = history.getHistoricVariableInstances(io.github.kthoms.operaton.client.javarest.api
                .HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                .processInstanceId(id)
                .variableName("customer")
                .variableValue("ACME Corp. 100%")
                .build());
        var byNumber = history.getHistoricVariableInstances(io.github.kthoms.operaton.client.javarest.api
                .HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                .processInstanceId(id)
                .variableName("label")
                .variableValue(4200)
                .build());

        assertThat(byString).hasSize(1);
        assertThat(byString.get(0).getValue()).isEqualTo("ACME Corp. 100%");
        // the engine compares the filter as a String: the number 4200 is sent as 4200 and finds the String variable
        // "4200"
        assertThat(byNumber).hasSize(1);
        assertThat(byNumber.get(0).getValue()).isEqualTo("4200");
        // and a number variable comes back untyped as a number
        var amount = history.getHistoricVariableInstances(io.github.kthoms.operaton.client.javarest.api
                .HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                .processInstanceId(id)
                .variableName("amount")
                .build());
        assertThat(amount).hasSize(1);
        assertThat(((Number) amount.get(0).getValue()).longValue()).isEqualTo(4200L);
    }

    @Test
    void aDateWithAZeroUtcOffsetAndZeroMillisecondsIsAccepted() throws Exception {
        String id = start(Map.of()).getId();
        TaskWithAttachmentAndCommentDto task = taskOf(id);
        OffsetDateTime due = OffsetDateTime.of(1999, 12, 31, 23, 59, 59, 0, ZoneOffset.UTC);

        tasks.updateTask(task.getId(), taskDtoOf(task).due(due));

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
        String businessKey = new HistoricProcessInstanceApi(apiClient)
                .getHistoricProcessInstance(id)
                .getBusinessKey();
        String worker = "worker-" + UUID.randomUUID();
        List<LockedExternalTaskDto> locked = await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(200))
                .until(
                        () -> externalTasks.fetchAndLock(new FetchExternalTasksDto()
                                .workerId(worker)
                                .maxTasks(10)
                                .addTopicsItem(new FetchExternalTaskTopicDto()
                                        .topicName("ship-order")
                                        // only the task of this test: other tests on the engine use the same topic
                                        .businessKey(businessKey)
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
                    assertThat(e.getEngineErrorMessage()).isEqualTo("No matching definition with id does-not-exist");
                    assertThat(e.getResponseBody()).contains(e.getEngineErrorMessage());
                });
    }

    @Test
    void badRequestIsRaisedWithTheEnginesTypeAndMessage() {
        assertThatThrownBy(() ->
                        start(Map.of("x", new VariableValueDto().type("Integer").value("not a number"))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(400);
                    assertThat(e.getEngineErrorType()).isEqualTo("InvalidRequestException");
                    assertThat(e.getEngineErrorMessage())
                            .contains("Cannot convert value 'not a number' of type 'Integer'");
                });
    }

    @Test
    void anUnknownKeyIsNotFoundWhenStarting() {
        assertThatThrownBy(
                        () -> definitions.startProcessInstanceByKey("no-such-process", new StartProcessInstanceDto()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(404);
                    assertThat(e.getEngineErrorType()).isEqualTo("RestException");
                    assertThat(e.getEngineErrorMessage())
                            .isEqualTo(
                                    "No matching process definition with key: no-such-process" + " and no tenant-id");
                });
    }

    // ------------------------------------------------------------------------------------------------- 204 of text
    // operations

    @Test
    void threeTextOperationsThatTheDocumentListsWith200AnswerNothingOn204() throws Exception {
        String bpmn;
        try (var in = OperatonRestClientIT.class.getResourceAsStream("/it/it-204.bpmn")) {
            bpmn = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        DeploymentWithDefinitionsDto deployment =
                deployments.createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                        .deploymentName("it-204-" + UUID.randomUUID())
                        .data(BinaryContent.of("it-204.bpmn", bpmn.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .build());
        try {
            String id = definitions
                    .startProcessInstanceByKey("it-204", new StartProcessInstanceDto())
                    .getId();

            var jobApi = new io.github.kthoms.operaton.client.javarest.api.JobApi(apiClient);
            var jobs =
                    jobApi.getJobs(io.github.kthoms.operaton.client.javarest.api.JobApi.APIGetJobsRequest.newBuilder()
                            .processInstanceId(id)
                            .build());
            assertThat(jobs).hasSize(1);
            String jobId = jobs.get(0).getId();
            // GET /job/{id}/stacktrace of a job without a failure
            assertThat(jobApi.getStacktrace(jobId)).isNull();
            assertThat(jobApi.getStacktraceWithHttpInfo(jobId).getStatusCode()).isEqualTo(204);

            // GET /history/job-log/{id}/stacktrace of a creation entry
            var jobLogs = new io.github.kthoms.operaton.client.javarest.api.HistoricJobLogApi(apiClient);
            var creation =
                    jobLogs.getHistoricJobLogs(io.github.kthoms.operaton.client.javarest.api.HistoricJobLogApi
                            .APIGetHistoricJobLogsRequest.newBuilder()
                            .jobId(jobId)
                            .creationLog(true)
                            .build());
            assertThat(creation).hasSize(1);
            assertThat(jobLogs.getStacktraceHistoricJobLog(creation.get(0).getId()))
                    .isNull();

            // GET /history/external-task-log/{id}/error-details of a creation entry
            var taskLogs = new io.github.kthoms.operaton.client.javarest.api.HistoricExternalTaskLogApi(apiClient);
            var created = taskLogs.getHistoricExternalTaskLogs(io.github.kthoms.operaton.client.javarest.api
                    .HistoricExternalTaskLogApi.APIGetHistoricExternalTaskLogsRequest.newBuilder()
                    .processInstanceId(id)
                    .creationLog(true)
                    .build());
            assertThat(created).hasSize(1);
            assertThat(taskLogs.getErrorDetailsHistoricExternalTaskLog(
                            created.get(0).getId()))
                    .isNull();
        } finally {
            deployments.deleteDeployment(deployment.getId(), true, true, true);
        }
    }

    // ------------------------------------------------------------------------------------------------- upload file
    // names

    @Test
    void anUploadedFileNameWithSpacesAndUmlautsArrivesAtTheEngineUnchanged() throws Exception {
        String bpmn = Fixture.bpmn().replace("it-flow", "it-names");
        for (String name : List.of("my order.bpmn", "größe ä ö ü ß.bpmn", "日本語 (1) 'x'.bpmn")) {
            DeploymentWithDefinitionsDto deployment =
                    deployments.createDeployment(DeploymentApi.APICreateDeploymentRequest.newBuilder()
                            .deploymentName("it-names-" + UUID.randomUUID())
                            .data(BinaryContent.of(name, bpmn.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                            .build());
            try {
                assertThat(deployments.getDeploymentResources(deployment.getId()))
                        .extracting(r -> r.getName())
                        .as("resource name read back")
                        .containsExactly(name);
            } finally {
                deployments.deleteDeployment(deployment.getId(), true, true, true);
            }
        }
        // a binary variable keeps its file name too
        String id = start(Map.of()).getId();
        String fileName = "mein Bericht äöü 'q'.txt";
        instances.setProcessInstanceVariableBinary(id, "report", BinaryContent.of(fileName, "x".getBytes()), "File");
        assertThat(instances.getProcessInstanceVariable(id, "report", false).getValueInfo())
                .containsEntry("filename", fileName);
    }

    @Test
    void aFileNameWithAQuoteOrAControlCharacterIsRefusedAndNothingIsSent() {
        for (String name : List.of("a\"b.bpmn", "a\r\nX-Injected: 1.bpmn", "a\tb.bpmn", "a\u0000b.bpmn")) {
            assertThatThrownBy(() -> BinaryContent.of(name, new byte[] {1}))
                    .as(name)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fileName");
        }
    }
}
