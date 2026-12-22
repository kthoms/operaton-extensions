/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest.example;

import io.github.kthoms.operaton.client.javarest.ApiClient;
import io.github.kthoms.operaton.client.javarest.ApiException;
import io.github.kthoms.operaton.client.javarest.BinaryContent;
import io.github.kthoms.operaton.client.javarest.OperatonClientConfig;
import io.github.kthoms.operaton.client.javarest.OperatonDates;
import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.HistoricVariableInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.model.CompleteTaskDto;
import io.github.kthoms.operaton.client.javarest.model.DeploymentWithDefinitionsDto;
import io.github.kthoms.operaton.client.javarest.model.HistoricProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.HistoricVariableInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.StartProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.TaskDto;
import io.github.kthoms.operaton.client.javarest.model.TaskWithAttachmentAndCommentDto;
import io.github.kthoms.operaton.client.javarest.model.UserIdDto;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * An order is approved by sales and shipped by logistics, and a program on the outside drives it through the Operaton REST API:
 * it deploys the model, starts an order with variables, finds the task, sets its due date, claims and completes it, completes the
 * shipping task, reads the history, and then handles the error the engine answers when a finished task is completed again.
 *
 * <p>Run it with {@code OPERATON_URL} set to the engine's REST API (default {@code http://localhost:8080/engine-rest}).
 */
public final class OrderApprovalExample {

    static final String BPMN_RESOURCE = "bpmn/order-approval.bpmn";
    static final String PROCESS_KEY = "order-approval";

    /** What a run found, for the printout and for the integration test. */
    public record Result(
            String deploymentId,
            String processInstanceId,
            String businessKey,
            OffsetDateTime dueDate,
            String finalState,
            Map<String, Object> historyVariables,
            ApiException errorOnCompletingAgain) {}

    private OrderApprovalExample() {}

    /** Every field of a task that updateTask accepts, copied from the task that was read. */
    static TaskDto copyOf(TaskWithAttachmentAndCommentDto task) {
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

    public static void main(String[] args) throws Exception {
        String url = System.getenv().getOrDefault("OPERATON_URL", "http://localhost:8080/engine-rest");
        ApiClient client = OperatonClientConfig.builder()
                .baseUrl(url)
                .connectTimeout(Duration.ofSeconds(5))
                .readTimeout(Duration.ofSeconds(30))
                .build()
                .apiClient();

        Result result = run(client);

        System.out.println("deployment " + result.deploymentId());
        System.out.println(
                "process instance " + result.processInstanceId() + " (business key " + result.businessKey() + ")");
        System.out.println("due date set on the review task: " + OperatonDates.format(result.dueDate()));
        System.out.println("history: " + result.finalState() + ", variables " + result.historyVariables());
        ApiException error = result.errorOnCompletingAgain();
        System.out.println("completing the finished task again: HTTP " + error.getCode() + ", type "
                + error.getEngineErrorType() + ", message \"" + error.getEngineErrorMessage() + "\"");
    }

    /** Runs the whole scenario against the engine the client points at. */
    public static Result run(ApiClient client) throws ApiException, IOException {
        DeploymentApi deployments = new DeploymentApi(client);
        ProcessDefinitionApi definitions = new ProcessDefinitionApi(client);
        TaskApi tasks = new TaskApi(client);

        // 1. deploy the model
        DeploymentWithDefinitionsDto deployment = deployments.createDeployment(
                null,
                "java-rest-client-example",
                null,
                null,
                "order-approval",
                null,
                BinaryContent.of("order-approval.bpmn", readResource(BPMN_RESOURCE)));

        // 2. start an order with typed variables and a business key
        String businessKey = "order-" + UUID.randomUUID();
        String processInstanceId = definitions
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        new StartProcessInstanceDto()
                                .businessKey(businessKey)
                                .putVariablesItem(
                                        "customer",
                                        new VariableValueDto().type("String").value("ACME Corp."))
                                .putVariablesItem(
                                        "amount",
                                        new VariableValueDto().type("Double").value(1299.90))
                                .putVariablesItem(
                                        "items",
                                        new VariableValueDto().type("Integer").value(3)))
                .getId();

        // 3. query: the open task of sales
        TaskWithAttachmentAndCommentDto review = tasks
                .getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .processInstanceId(processInstanceId)
                        .candidateGroup("sales")
                        .build())
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no task of group sales for " + processInstanceId));

        // 4. set a due date: the client sends it in the one form the engine reads, whatever the offset.
        // updateTask REPLACES the whole task: a field that is not sent is cleared (the priority becomes 0, the assignee
        // is dropped).
        // So the update starts from the task that was read and copies every field the engine accepts.
        OffsetDateTime due = OffsetDateTime.now().plusDays(2).withNano(0);
        tasks.updateTask(review.getId(), copyOf(review).due(due));
        OffsetDateTime dueDate = tasks.getTask(review.getId()).getDue();

        // 5. claim and complete it, with the decision as a variable
        tasks.claim(review.getId(), new UserIdDto().userId("alice"));
        tasks.complete(
                review.getId(),
                new CompleteTaskDto()
                        .putVariablesItem(
                                "approved",
                                new VariableValueDto().type("Boolean").value(true)));

        // 6. the shipping task of logistics
        TaskWithAttachmentAndCommentDto ship = tasks
                .getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .processInstanceId(processInstanceId)
                        .candidateGroup("logistics")
                        .build())
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no task of group logistics for " + processInstanceId));
        tasks.complete(ship.getId(), new CompleteTaskDto());

        // 7. read the history
        HistoricProcessInstanceDto history =
                new HistoricProcessInstanceApi(client).getHistoricProcessInstance(processInstanceId);
        List<HistoricVariableInstanceDto> variables = new HistoricVariableInstanceApi(client)
                .getHistoricVariableInstances(
                        HistoricVariableInstanceApi.APIGetHistoricVariableInstancesRequest.newBuilder()
                                .processInstanceId(processInstanceId)
                                .build());
        Map<String, Object> historyVariables = new java.util.TreeMap<>();
        variables.forEach(v -> historyVariables.put(v.getName(), v.getValue()));

        // 8. an error: the task is gone, and the client raises the engine's type and message
        try {
            tasks.complete(ship.getId(), new CompleteTaskDto());
            throw new IllegalStateException("the engine completed the same task twice");
        } catch (ApiException e) {
            return new Result(
                    deployment.getId(),
                    processInstanceId,
                    businessKey,
                    dueDate,
                    String.valueOf(history.getState()),
                    historyVariables,
                    e);
        }
    }

    private static byte[] readResource(String name) throws IOException {
        try (InputStream in = OrderApprovalExample.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("resource " + name + " is not on the class path");
            }
            return in.readAllBytes();
        }
    }
}
