/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.ExternalTaskApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessDefinitionApi;
import io.github.kthoms.operaton.client.javarest.api.ProcessInstanceApi;
import io.github.kthoms.operaton.client.javarest.api.TaskApi;
import io.github.kthoms.operaton.client.javarest.api.TaskAttachmentApi;
import io.github.kthoms.operaton.client.javarest.api.TaskCommentApi;
import io.github.kthoms.operaton.client.javarest.model.CommentDto;
import io.github.kthoms.operaton.client.javarest.model.CompleteTaskDto;
import io.github.kthoms.operaton.client.javarest.model.FetchExternalTaskTopicDto;
import io.github.kthoms.operaton.client.javarest.model.FetchExternalTasksDto;
import io.github.kthoms.operaton.client.javarest.model.StartProcessInstanceDto;
import io.github.kthoms.operaton.client.javarest.model.TaskDto;
import io.github.kthoms.operaton.client.javarest.model.VariableValueDto;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Calls every {@code GET} operation of the OpenAPI document that has no required parameter, through the generated client, with
 * data present on the engine, and reads the answer. The list comes from the document the client was generated from
 * ({@code target/openapi/openapi.json}) and the generated classes, not from a hand-written list; an operation of the document that
 * has no generated method fails the test.
 *
 * <p>An operation that answers with an error by design is in {@link #ERRORS_BY_DESIGN} with its exact status and the reason; it
 * must fail with exactly that status, or the table is wrong.
 */
class GetOperationsSweepIT {

    /** operationId to the exact status the engine answers by design, and why. */
    private static final Map<String, ExpectedError> ERRORS_BY_DESIGN = new TreeMap<>(
            Map.of(
                    "findCleanupJob",
                            new ExpectedError(
                                    404,
                                    "no history cleanup job exists until a cleanup has been scheduled: the engine answers 'History cleanup jobs are empty'"),
                    "findCleanupJobs",
                            new ExpectedError(
                                    404,
                                    "no history cleanup job exists until a cleanup has been scheduled: the engine answers 'History cleanup jobs are empty'"),
                    "getHistoricTaskInstanceReport",
                            new ExpectedError(
                                    400,
                                    "the engine requires the query parameter reportType, which the document does not mark as required"),
                    "getPasswordPolicy",
                            new ExpectedError(
                                    404,
                                    "the Operaton distribution serves no password policy endpoint (the answer is the web server's 404, not the engine's)")));

    record ExpectedError(int status, String reason) {}

    private static final Path DOCUMENT = Path.of("target/openapi/openapi.json");
    private static final Path API_CLASSES = Path.of("target/classes/io/github/kthoms/operaton/client/javarest/api");
    private static final String API_PACKAGE = "io.github.kthoms.operaton.client.javarest.api.";

    private static ApiClient apiClient;
    private static String deploymentId;

    @BeforeAll
    static void dataOnTheEngine() throws Exception {
        apiClient = Engine.apiClient();
        deploymentId = Fixture.deployFlowWithDiagram(apiClient, "java-rest-client-sweep-" + UUID.randomUUID())
                .getId();
        ProcessDefinitionApi definitions = new ProcessDefinitionApi(apiClient);
        TaskApi tasks = new TaskApi(apiClient);

        Map<String, VariableValueDto> variables = new LinkedHashMap<>();
        variables.put("customer", new VariableValueDto().type("String").value("ACME"));
        variables.put("amount", new VariableValueDto().type("Long").value(4200L));
        variables.put(
                "blob",
                new VariableValueDto()
                        .type("Bytes")
                        .value(java.util.Base64.getEncoder().encodeToString(Fixture.DIAGRAM)));
        String first = definitions
                .startProcessInstanceByKey(
                        Fixture.PROCESS_KEY,
                        new StartProcessInstanceDto().variables(variables).businessKey("sweep-1-" + deploymentId))
                .getId();
        String second = definitions
                .startProcessInstanceByKey(
                        Fixture.PROCESS_KEY, new StartProcessInstanceDto().businessKey("sweep-2-" + deploymentId))
                .getId();

        // a task with a due date, a comment and an attachment; a completed task for the history; an external task
        var task = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .processInstanceId(first)
                        .build())
                .get(0);
        tasks.updateTask(
                task.getId(),
                new TaskDto()
                        .name(task.getName())
                        .assignee("demo")
                        .due(OffsetDateTime.parse("2031-02-03T13:42:42.123+02:00")));
        new TaskCommentApi(apiClient).createComment(task.getId(), new CommentDto().message("looks fine"));
        new TaskAttachmentApi(apiClient)
                .addAttachment(
                        task.getId(),
                        "spec",
                        "the specification",
                        "text",
                        null,
                        BinaryContent.of("spec.txt", "text".getBytes(StandardCharsets.UTF_8)));
        var secondTask = tasks.getTasks(TaskApi.APIGetTasksRequest.newBuilder()
                        .processInstanceId(second)
                        .build())
                .get(0);
        tasks.complete(secondTask.getId(), new CompleteTaskDto());
        new ExternalTaskApi(apiClient)
                .fetchAndLock(new FetchExternalTasksDto()
                        .workerId("sweep-worker")
                        .maxTasks(1)
                        .addTopicsItem(new FetchExternalTaskTopicDto()
                                .topicName("ship-order")
                                // only the task of this class: other tests on the engine use the same topic
                                .businessKey("sweep-1-" + deploymentId)
                                .lockDuration(60_000L)));
        assertThat(new ProcessInstanceApi(apiClient)
                        .getProcessInstances(ProcessInstanceApi.APIGetProcessInstancesRequest.newBuilder()
                                .build()))
                .extracting(i -> i.getId())
                .contains(first, second);
    }

    @AfterAll
    static void removeTheData() throws Exception {
        new DeploymentApi(apiClient).deleteDeployment(deploymentId, true, true, true);
    }

    /** A GET operation of the document with no required parameter. */
    record Operation(String operationId, String path) {}

    static List<Operation> getOperationsWithoutRequiredParameters() throws IOException {
        JsonNode document = new ObjectMapper().readTree(DOCUMENT.toFile());
        List<Operation> operations = new ArrayList<>();
        document.get("paths").fields().forEachRemaining(path -> {
            JsonNode get = path.getValue().get("get");
            if (get == null) {
                return;
            }
            boolean required = false;
            for (JsonNode parameters : List.of(path.getValue().path("parameters"), get.path("parameters"))) {
                for (JsonNode parameter : parameters) {
                    JsonNode resolved = parameter.has("$ref")
                            ? resolve(document, parameter.get("$ref").asText())
                            : parameter;
                    required |= resolved.path("required").asBoolean(false);
                }
            }
            if (!required) {
                operations.add(new Operation(get.get("operationId").asText(), path.getKey()));
            }
        });
        operations.sort(Comparator.comparing(Operation::operationId));
        return operations;
    }

    private static JsonNode resolve(JsonNode document, String ref) {
        JsonNode node = document;
        for (String part : ref.substring(2).split("/")) {
            node = node.get(part);
        }
        return node;
    }

    /** The generated {@code *Api} classes: every class file of the generated package, found in the build output. */
    private static List<Class<?>> apiClasses() throws Exception {
        List<Class<?>> classes = new ArrayList<>();
        try (Stream<Path> files = Files.list(API_CLASSES)) {
            for (Path file : (Iterable<Path>) files.sorted()::iterator) {
                String name = file.getFileName().toString();
                if (name.endsWith("Api.class")) {
                    classes.add(Class.forName(API_PACKAGE + name.substring(0, name.length() - ".class".length())));
                }
            }
        }
        return classes;
    }

    /** The method with the operation's name that takes no argument or only the generated request object, with its API class. */
    private static Method method(List<Class<?>> apis, String operationId) {
        List<Method> found = new ArrayList<>();
        for (Class<?> api : apis) {
            for (Method m : api.getMethods()) {
                boolean noArguments = m.getParameterCount() == 0;
                boolean requestObject = m.getParameterCount() == 1
                        && m.getParameterTypes()[0].getSimpleName().startsWith("API");
                if (m.getName().equals(operationId) && (noArguments || requestObject)) {
                    found.add(m);
                }
            }
        }
        // an operation without any parameter has the no-argument method only; otherwise the request object
        assertThat(found).as("generated method for operationId " + operationId).isNotEmpty();
        return found.stream()
                .filter(m -> m.getParameterCount() == 1)
                .findFirst()
                .orElse(found.get(0));
    }

    private static Object invoke(Method method) throws Exception {
        Object api = method.getDeclaringClass().getConstructor(ApiClient.class).newInstance(apiClient);
        if (method.getParameterCount() == 0) {
            return method.invoke(api);
        }
        Object builder = method.getParameterTypes()[0].getMethod("newBuilder").invoke(null);
        Object request = builder.getClass().getMethod("build").invoke(builder);
        return method.invoke(api, request);
    }

    @Test
    void everyGetOperationWithoutRequiredParametersAnswersAndIsRead() throws Exception {
        List<Operation> operations = getOperationsWithoutRequiredParameters();
        List<Class<?>> apis = apiClasses();
        assertThat(operations)
                .as("GET operations without required parameters in the document")
                .hasSizeGreaterThan(50);

        List<String> problems = new ArrayList<>();
        List<String> errorsSeen = new ArrayList<>();
        int answered = 0;
        for (Operation operation : operations) {
            Method method = method(apis, operation.operationId());
            ExpectedError expected = ERRORS_BY_DESIGN.get(operation.operationId());
            try {
                Object answer = invoke(method);
                if (expected != null) {
                    problems.add(operation.operationId() + " " + operation.path() + ": expected status "
                            + expected.status() + " (" + expected.reason() + ") but it answered " + describe(answer));
                } else {
                    answered++;
                }
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof ApiException api) {
                    if (expected != null && api.getCode() == expected.status()) {
                        errorsSeen.add(operation.operationId());
                    } else {
                        problems.add(operation.operationId() + " " + operation.path() + ": status " + api.getCode()
                                + (expected == null ? "" : " (expected " + expected.status() + ")") + " "
                                + abbreviate(api.getResponseBody()) + " cause=" + api.getCause());
                    }
                } else {
                    problems.add(operation.operationId() + " " + operation.path() + ": " + e.getCause());
                }
            }
        }
        assertThat(problems).as("operations that failed").isEmpty();
        assertThat(errorsSeen)
                .as("errors by design that happened")
                .containsExactlyInAnyOrderElementsOf(ERRORS_BY_DESIGN.keySet());
        System.out.println("sweep: " + operations.size() + " GET operations without required parameters, " + answered
                + " answered, " + errorsSeen.size() + " errors by design");
    }

    private static String describe(Object answer) {
        return answer == null ? "null" : answer.getClass().getSimpleName();
    }

    private static String abbreviate(String text) {
        return text == null ? "" : text.length() > 200 ? text.substring(0, 200) : text;
    }
}
