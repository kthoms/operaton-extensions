/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import graphql.ExecutionResult;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resource;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * Runs real GraphQL operations against an embedded engine with authorization enabled. alice (group sales)
 * may work on the approval process, charlie (group viewers) may only read, bob has no rights at all.
 */
class GraphQlEngineTest {

    static final GraphQlApiPlugin PLUGIN = new GraphQlApiPlugin();

    static {
        PLUGIN.setAllowedObjectTypes(Set.of("java.util.HashMap"));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> {
                cfg.setAuthorizationEnabled(true);
                cfg.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
                cfg.getProcessEnginePlugins().add(PLUGIN);
            })
            .closeEngineAfterAllTests()
            .build();

    ProcessEngine processEngine;
    AuthenticatedUser alice;
    AuthenticatedUser bob;
    AuthenticatedUser charlie;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
        var identity = processEngine.getIdentityService();
        for (String group : List.of("sales", "viewers")) {
            identity.saveGroup(identity.newGroup(group));
        }
        for (String user : List.of("alice", "bob", "charlie")) {
            var u = identity.newUser(user);
            u.setFirstName(user.substring(0, 1).toUpperCase() + user.substring(1));
            u.setEmail(user + "@example.org");
            identity.saveUser(u);
        }
        identity.createMembership("alice", "sales");
        identity.createMembership("charlie", "viewers");
        for (Resource r : List.of(Resources.PROCESS_DEFINITION, Resources.PROCESS_INSTANCE, Resources.TASK)) {
            grant("sales", r, Permissions.ALL);
        }
        grant("sales", Resources.USER, Permissions.READ);
        grant("sales", Resources.GROUP, Permissions.READ);
        grant(
                "viewers",
                Resources.PROCESS_DEFINITION,
                Permissions.READ,
                Permissions.READ_INSTANCE,
                Permissions.READ_TASK);
        grant("viewers", Resources.PROCESS_INSTANCE, Permissions.READ);
        grant("viewers", Resources.TASK, Permissions.READ);
        alice = AuthenticatedUser.forUser(processEngine, "alice");
        bob = AuthenticatedUser.forUser(processEngine, "bob");
        charlie = AuthenticatedUser.forUser(processEngine, "charlie");
        deployApproval();
    }

    @AfterEach
    void tearDown() {
        var repo = processEngine.getRepositoryService();
        repo.createDeploymentQuery().list().forEach(d -> repo.deleteDeployment(d.getId(), true));
        var identity = processEngine.getIdentityService();
        identity.createUserQuery().list().forEach(u -> identity.deleteUser(u.getId()));
        identity.createGroupQuery().list().forEach(g -> identity.deleteGroup(g.getId()));
        identity.createTenantQuery().list().forEach(t -> identity.deleteTenant(t.getId()));
        var auth = processEngine.getAuthorizationService();
        auth.createAuthorizationQuery().list().forEach(a -> auth.deleteAuthorization(a.getId()));
    }

    private void grant(String group, Resource resource, Permissions... permissions) {
        Authorization a = processEngine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
        a.setGroupId(group);
        a.setResource(resource);
        a.setResourceId(Authorization.ANY);
        for (Permissions p : permissions) {
            a.addPermission(p);
        }
        processEngine.getAuthorizationService().saveAuthorization(a);
    }

    private void deployApproval() {
        var approval = Bpmn.createExecutableProcess("approval")
                .name("Order approval")
                .operatonHistoryTimeToLive(30)
                .startEvent()
                .userTask("approve")
                .name("Approve order")
                .operatonCandidateGroups("sales")
                .intermediateCatchEvent("wait-payment")
                .message("payment-received")
                .endEvent()
                .done();
        var byMessage = Bpmn.createExecutableProcess("order-by-message")
                .operatonHistoryTimeToLive(30)
                .startEvent()
                .message("order-placed")
                .userTask("pack")
                .name("Pack order")
                .endEvent()
                .done();
        var failing = Bpmn.createExecutableProcess("failing")
                .operatonHistoryTimeToLive(30)
                .startEvent()
                .serviceTask("explode")
                .operatonAsyncBefore()
                .operatonFailedJobRetryTimeCycle("R1/PT0S")
                .operatonExpression("${doesNotExist.call()}")
                .endEvent()
                .done();
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance("approval.bpmn", approval)
                .addModelInstance("order-by-message.bpmn", byMessage)
                .addModelInstance("failing.bpmn", failing)
                .deploy();
    }

    // ---- helpers --------------------------------------------------------------------------------

    ExecutionResult run(AuthenticatedUser user, String query) {
        return run(user, query, Map.of());
    }

    ExecutionResult run(AuthenticatedUser user, String query, Map<String, Object> variables) {
        return PLUGIN.execute(query, variables, null, user);
    }

    /** A second plugin on the same engine, with its own limits. */
    GraphQlApiPlugin plugin(Consumer<GraphQlApiPlugin> configure) {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        configure.accept(plugin);
        plugin.postProcessEngineBuild(processEngine);
        return plugin;
    }

    static ExecutionResult run(GraphQlApiPlugin plugin, AuthenticatedUser user, String query) {
        return plugin.execute(query, Map.of(), null, user);
    }

    /** Thrown by a delegate: its message must never reach a client. */
    public static class SecretDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            throw new ProcessEngineException("connect to jdbc:postgresql://db.internal:5432 password=hunter2 failed");
        }
    }

    private BpmnModelInstance process(String key) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(30)
                .startEvent()
                .userTask("work")
                .endEvent()
                .done();
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> data(ExecutionResult result) {
        assertThat(result.getErrors()).as("errors").isEmpty();
        return (Map<String, Object>) result.getData();
    }

    @SuppressWarnings("unchecked")
    static <T> T at(Object root, Object... path) {
        Object current = root;
        for (Object step : path) {
            current = step instanceof Integer i
                    ? ((List<Object>) current).get(i)
                    : ((Map<String, Object>) current).get(step);
        }
        return (T) current;
    }

    String startApproval(String businessKey) {
        ProcessInstance p = processEngine.getRuntimeService().startProcessInstanceByKey("approval", businessKey);
        return p.getId();
    }

    // ---- queries and authorization ------------------------------------------------------------

    @Test
    void definitionsAreFilteredByTheEnginesAuthorization() {
        String query = "{ processDefinitions(latest: true) { key name version suspended } }";

        List<Map<String, Object>> asAlice = at(data(run(alice, query)), "processDefinitions");
        List<Map<String, Object>> asBob = at(data(run(bob, query)), "processDefinitions");

        assertThat(asAlice).extracting(d -> d.get("key")).containsExactly("approval", "failing", "order-by-message");
        assertThat(asAlice.get(0)).containsEntry("name", "Order approval").containsEntry("version", 1);
        assertThat(asAlice.get(0)).containsEntry("suspended", false);
        assertThat(asBob).isEmpty();
    }

    @Test
    void anOperationWithoutAnAuthenticatedUserFails() {
        ExecutionResult result = PLUGIN.graphQl()
                .execute(graphql.ExecutionInput.newExecutionInput()
                        .query("{ processDefinitions { key } }")
                        .build());

        assertThat(result.getErrors()).hasSize(1);
        assertThat(result.getErrors().get(0).getMessage()).contains("no authenticated user");
        assertThat(result.getErrors().get(0).getErrorType()).isEqualTo(GraphQlApiErrorType.UNAUTHORIZED);
    }

    @Test
    void theAuthenticationIsRestoredAfterEveryOperation() {
        run(alice, "{ processDefinitions { key } }");

        assertThat(processEngine.getIdentityService().getCurrentAuthentication())
                .isNull();
    }

    @Test
    void anOuterAuthenticationSurvivesTheOperation() {
        processEngine.getIdentityService().setAuthentication("charlie", List.of("viewers"));
        try {
            run(alice, "{ processDefinitions { key } }");

            assertThat(processEngine
                            .getIdentityService()
                            .getCurrentAuthentication()
                            .getUserId())
                    .isEqualTo("charlie");
        } finally {
            processEngine.getIdentityService().clearAuthentication();
        }
    }

    @Test
    void concurrentOperationsOfDifferentUsersDoNotLeakIdentities() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> jobs = new ArrayList<>();
            for (int i = 0; i < 80; i++) {
                AuthenticatedUser user = i % 2 == 0 ? alice : bob;
                int expected = i % 2 == 0 ? 3 : 0;
                jobs.add(() -> {
                    List<Object> keys = at(data(run(user, "{ processDefinitions { key } }")), "processDefinitions");
                    return keys.size() == expected;
                });
            }
            for (Future<Boolean> f : pool.invokeAll(jobs)) {
                assertThat(f.get()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void definitionByIdAndNestedInstanceFields() {
        String instanceId = startApproval("order-1");
        String definitionId = processEngine
                .getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey("approval")
                .singleResult()
                .getId();

        Map<String, Object> data = data(run(
                alice,
                "query($pd: ID!, $pi: ID!) { processDefinition(id: $pd) { key resourceName }"
                        + " processInstance(id: $pi) { id businessKey ended suspended"
                        + " processDefinition { key } tasks { name assignee } incidents { id } } }",
                Map.of("pd", definitionId, "pi", instanceId)));

        assertThat((Object) at(data, "processDefinition", "resourceName")).isEqualTo("approval.bpmn");
        assertThat((Object) at(data, "processInstance", "businessKey")).isEqualTo("order-1");
        assertThat((Object) at(data, "processInstance", "ended")).isEqualTo(false);
        assertThat((Object) at(data, "processInstance", "processDefinition", "key"))
                .isEqualTo("approval");
        assertThat((Object) at(data, "processInstance", "tasks", 0, "name")).isEqualTo("Approve order");
        assertThat((List<?>) at(data, "processInstance", "incidents")).isEmpty();
    }

    @Test
    void anUnknownIdIsNullNotAnError() {
        Map<String, Object> data = data(run(
                alice, "{ processInstance(id: \"nope\") { id } task(id: \"nope\") { id } user(id: \"nope\") { id } }"));

        assertThat(data.values()).containsOnlyNulls();
    }

    @Test
    void tasksAreFilteredAndCarryTypedVariables() {
        String instanceId = startApproval("order-2");
        processEngine.getRuntimeService().setVariable(instanceId, "amount", 42);
        processEngine.getRuntimeService().setVariable(instanceId, "express", true);
        processEngine.getRuntimeService().setVariable(instanceId, "customer", "ACME");

        Map<String, Object> data = data(
                run(
                        alice,
                        "{ tasks(candidateGroup: \"sales\", nameLike: \"%order%\") { id name priority createTime suspended"
                                + " processInstance { businessKey } variables(names: [\"amount\", \"express\"]) { key value valueType } } }"));

        List<Map<String, Object>> tasks = at(data, "tasks");
        assertThat(tasks).hasSize(1);
        assertThat((Object) at(tasks, 0, "processInstance", "businessKey")).isEqualTo("order-2");
        assertThat((String) at(tasks, 0, "createTime")).endsWith("Z");
        List<Map<String, Object>> variables = at(tasks, 0, "variables");
        assertThat(variables)
                .extracting(v -> v.get("key") + "=" + v.get("value") + ":" + v.get("valueType"))
                .containsExactlyInAnyOrder("amount=42:INTEGER", "express=true:BOOLEAN");
    }

    @Test
    void incidentsAreListed() {
        processEngine.getRuntimeService().startProcessInstanceByKey("failing");
        var job = processEngine.getManagementService().createJobQuery().singleResult();
        assertThatThrownBy(() -> processEngine.getManagementService().executeJob(job.getId()))
                .isInstanceOf(RuntimeException.class);

        Map<String, Object> data = data(run(
                alice,
                "{ incidents(incidentType: \"failedJob\") { incidentType incidentMessage processDefinitionId } }"));

        List<Map<String, Object>> incidents = at(data, "incidents");
        assertThat(incidents).hasSize(1);
        assertThat((String) at(incidents, 0, "incidentMessage")).contains("doesNotExist");
    }

    @Test
    void pagingIsEnforced() {
        assertThat(run(alice, "{ processDefinitions(maxResults: 1001) { key } }")
                        .getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maxResults must be between 1 and 1000"));
        assertThat(run(alice, "{ processDefinitions(firstResult: -1) { key } }").getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("firstResult must not be negative"));

        List<Map<String, Object>> page = at(
                data(run(alice, "{ processDefinitions(maxResults: 1, firstResult: 1) { key } }")),
                "processDefinitions");
        assertThat(page).extracting(d -> d.get("key")).containsExactly("failing");
    }

    @Test
    void identityQueriesAreAuthorized() {
        Map<String, Object> data = data(run(
                alice,
                "{ user(id: \"alice\") { firstName email groups { id } } group(id: \"sales\") { members { id } }"
                        + " users(memberOfGroup: \"sales\") { id } }"));

        assertThat((Object) at(data, "user", "email")).isEqualTo("alice@example.org");
        assertThat((List<?>) at(data, "user", "groups")).hasSize(1);
        assertThat((Object) at(data, "group", "members", 0, "id")).isEqualTo("alice");
        // without a grant the engine shows a user only to itself
        assertThat((List<Map<String, Object>>) at(data(run(bob, "{ users { id } }")), "users"))
                .extracting(u -> u.get("id"))
                .containsExactly("bob");
    }

    // ---- mutations ------------------------------------------------------------------------------

    @Test
    void startProcessInstanceSetsTypedVariables() {
        Map<String, Object> data = data(run(
                alice,
                "mutation($vars: [VariableInput!]) { startProcessInstance(processDefinitionKey: \"approval\","
                        + " businessKey: \"order-3\", variables: $vars) { id businessKey ended } }",
                Map.of(
                        "vars",
                        List.of(
                                Map.of("key", "amount", "value", "42", "valueType", "INTEGER"),
                                Map.of("key", "price", "value", "9.5", "valueType", "DOUBLE"),
                                Map.of("key", "express", "value", "true", "valueType", "BOOLEAN"),
                                Map.of("key", "due", "value", "2026-03-01T10:15:30Z", "valueType", "DATE"),
                                Map.of("key", "note", "value", "hello")))));

        String id = at(data, "startProcessInstance", "id");
        var variables = processEngine.getRuntimeService().getVariablesTyped(id);
        assertThat(variables.get("amount")).isEqualTo(42);
        assertThat(variables.get("price")).isEqualTo(9.5);
        assertThat(variables.get("express")).isEqualTo(true);
        assertThat(variables.get("due")).isEqualTo(Date.from(java.time.Instant.parse("2026-03-01T10:15:30Z")));
        assertThat(variables.get("note")).isEqualTo("hello");
        assertThat((Object) at(data, "startProcessInstance", "businessKey")).isEqualTo("order-3");
    }

    @Test
    void startProcessInstanceIsDeniedWithoutRights() {
        ExecutionResult result =
                run(bob, "mutation { startProcessInstance(processDefinitionKey: \"approval\") { id } }");

        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getMessage()).contains("bob");
            assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.FORBIDDEN);
        });
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    void anInvalidVariableValueFailsLoudlyAndStartsNothing() {
        ExecutionResult result = run(
                alice,
                "mutation { startProcessInstance(processDefinitionKey: \"approval\","
                        + " variables: [{key: \"amount\", value: \"many\", valueType: INTEGER}]) { id } }");

        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getMessage()).contains("variable 'amount'", "not a valid INTEGER");
            assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.BAD_REQUEST);
        });
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    void startingAnUnknownDefinitionFails() {
        ExecutionResult result = run(alice, "mutation { startProcessInstance(processDefinitionKey: \"nope\") { id } }");

        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getMessage()).contains("nope");
            assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.BAD_REQUEST);
        });
    }

    @Test
    void startByMessageUsesTheMessageStartEvent() {
        Map<String, Object> data = data(
                run(
                        alice,
                        "mutation { startProcessInstanceByMessage(messageName: \"order-placed\", businessKey: \"m-1\") { id businessKey tasks { name } } }"));

        assertThat((Object) at(data, "startProcessInstanceByMessage", "businessKey"))
                .isEqualTo("m-1");
        assertThat((Object) at(data, "startProcessInstanceByMessage", "tasks", 0, "name"))
                .isEqualTo("Pack order");
    }

    @Test
    void claimAndCompleteATask() {
        String instanceId = startApproval("order-4");
        String taskId =
                processEngine.getTaskService().createTaskQuery().singleResult().getId();

        Map<String, Object> claimed = data(run(
                alice,
                "mutation($t: ID!) { claimTask(taskId: $t) { id assignee assigneeUser { firstName } } }",
                Map.of("t", taskId)));
        assertThat((Object) at(claimed, "claimTask", "assignee")).isEqualTo("alice");
        assertThat((Object) at(claimed, "claimTask", "assigneeUser", "firstName"))
                .isEqualTo("Alice");

        Map<String, Object> completed = data(run(
                alice,
                "mutation($t: ID!) { completeTask(taskId: $t, variables: [{key: \"approved\", value: \"true\", valueType: BOOLEAN}])"
                        + " { id ended variables { key value valueType } } }",
                Map.of("t", taskId)));

        assertThat((Object) at(completed, "completeTask", "id")).isEqualTo(instanceId);
        assertThat((Object) at(completed, "completeTask", "ended")).isEqualTo(false);
        assertThat((List<Map<String, Object>>) at(completed, "completeTask", "variables"))
                .extracting(v -> v.get("key") + "=" + v.get("value"))
                .containsExactly("approved=true");
    }

    @Test
    void completingTheLastTaskReturnsNull() {
        processEngine.getRuntimeService().startProcessInstanceByMessage("order-placed", "m-2");
        String taskId =
                processEngine.getTaskService().createTaskQuery().singleResult().getId();

        Map<String, Object> data = data(run(alice, "mutation { completeTask(taskId: \"" + taskId + "\") { id } }"));

        assertThat(data.get("completeTask")).isNull();
        assertThat(processEngine.getTaskService().createTaskQuery().count()).isZero();
    }

    @Test
    void unclaimAndSetAssignee() {
        startApproval("order-5");
        String taskId =
                processEngine.getTaskService().createTaskQuery().singleResult().getId();

        Map<String, Object> assigned = data(
                run(alice, "mutation { setAssignee(taskId: \"" + taskId + "\", assignee: \"charlie\") { assignee } }"));
        Map<String, Object> unclaimed =
                data(run(alice, "mutation { unclaimTask(taskId: \"" + taskId + "\") { assignee } }"));

        assertThat((Object) at(assigned, "setAssignee", "assignee")).isEqualTo("charlie");
        assertThat(at(unclaimed, "unclaimTask", "assignee") == null).isTrue();
    }

    @Test
    void aViewerCannotCompleteATaskItDoesNotOwn() {
        startApproval("order-6");
        Task task = processEngine.getTaskService().createTaskQuery().singleResult();

        ExecutionResult result = run(charlie, "mutation { completeTask(taskId: \"" + task.getId() + "\") { id } }");

        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.FORBIDDEN);
            assertThat(e.getMessage()).contains("charlie", "TASK_WORK", "UPDATE");
        });
        assertThat(processEngine.getTaskService().createTaskQuery().count()).isEqualTo(1);
    }

    @Test
    void completingAnInvisibleTaskIsReportedAsNotFound() {
        startApproval("order-7");
        Task task = processEngine.getTaskService().createTaskQuery().singleResult();

        ExecutionResult result = run(bob, "mutation { completeTask(taskId: \"" + task.getId() + "\") { id } }");

        assertThat(result.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("does not exist or is not visible to you"));
    }

    @Test
    void correlateMessageContinuesTheWaitingInstance() {
        String instanceId = startApproval("order-8");
        processEngine
                .getTaskService()
                .complete(processEngine
                        .getTaskService()
                        .createTaskQuery()
                        .singleResult()
                        .getId());

        Map<String, Object> data = data(run(
                alice,
                "mutation { correlateMessage(messageName: \"payment-received\", businessKey: \"order-8\","
                        + " variables: [{key: \"paid\", value: \"19.99\", valueType: DOUBLE}])"
                        + " { resultType processInstanceId processInstance { ended } } }"));

        assertThat((Object) at(data, "correlateMessage", "resultType")).isEqualTo("Execution");
        assertThat((Object) at(data, "correlateMessage", "processInstanceId")).isEqualTo(instanceId);
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
        assertThat(processEngine
                        .getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("paid")
                        .singleResult()
                        .getValue())
                .isEqualTo(19.99);
    }

    @Test
    void correlatingAMessageNobodyWaitsForFails() {
        ExecutionResult result =
                run(alice, "mutation { correlateMessage(messageName: \"nobody-waits\") { resultType } }");

        assertThat(result.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("nobody-waits"));
    }

    // ---- history --------------------------------------------------------------------------------

    @Test
    void historicDataOfAFinishedInstance() {
        processEngine.getRuntimeService().startProcessInstanceByMessage("order-placed", "m-3", Map.of("size", 5L));
        String taskId =
                processEngine.getTaskService().createTaskQuery().singleResult().getId();
        processEngine.getTaskService().complete(taskId);

        Map<String, Object> data = data(run(
                alice,
                "{ historicProcessInstances(finished: true, processDefinitionKey: \"order-by-message\", maxResults: 10) {"
                        + " id businessKey state durationInMillis startTime endTime"
                        + " activityInstances { activityType activityId } incidents { id }"
                        + " variables { key value valueType } }"
                        + " historicTaskInstances(finished: true, maxResults: 10) { name endTime }"
                        + " historicActivityInstances(activityType: \"userTask\", maxResults: 10) { activityName }"
                        + " historicIncidents(maxResults: 10) { id } }"));

        List<Map<String, Object>> instances = at(data, "historicProcessInstances");
        assertThat(instances).hasSize(1);
        assertThat((Object) at(instances, 0, "state")).isEqualTo("COMPLETED");
        assertThat((Object) at(instances, 0, "businessKey")).isEqualTo("m-3");
        assertThat((Object) at(instances, 0, "durationInMillis")).isInstanceOf(Long.class);
        assertThat((String) at(instances, 0, "endTime")).endsWith("Z");
        assertThat((List<Map<String, Object>>) at(instances, 0, "activityInstances"))
                .extracting(a -> a.get("activityType"))
                .contains("messageStartEvent", "userTask", "noneEndEvent");
        assertThat((Object) at(instances, 0, "variables", 0, "key")).isEqualTo("size");
        assertThat((Object) at(instances, 0, "variables", 0, "valueType")).isEqualTo("LONG");
        assertThat((Object) at(data, "historicTaskInstances", 0, "name")).isEqualTo("Pack order");
        assertThat((Object) at(data, "historicActivityInstances", 0, "activityName"))
                .isEqualTo("Pack order");
    }

    @Test
    void historicVariablesOfAnInstance() {
        String instanceId = startApproval("order-9");
        processEngine.getRuntimeService().setVariable(instanceId, "a", "x");
        processEngine.getRuntimeService().setVariable(instanceId, "b", "y");

        Map<String, Object> data = data(run(
                alice,
                "{ historicVariables(processInstanceId: \"" + instanceId
                        + "\", names: [\"b\"]) { key value processInstanceId } }"));

        assertThat((List<?>) at(data, "historicVariables")).hasSize(1);
        assertThat((Object) at(data, "historicVariables", 0, "value")).isEqualTo("y");
    }

    @Test
    void historicIncidentsAreListed() {
        processEngine.getRuntimeService().startProcessInstanceByKey("failing");
        var job = processEngine.getManagementService().createJobQuery().singleResult();
        assertThatThrownBy(() -> processEngine.getManagementService().executeJob(job.getId()))
                .isInstanceOf(RuntimeException.class);

        Map<String, Object> data = data(
                run(alice, "{ historicIncidents(processDefinitionKey: \"failing\") { incidentType open resolved } }"));

        assertThat((Object) at(data, "historicIncidents", 0, "open")).isEqualTo(true);
        assertThat((Object) at(data, "historicIncidents", 0, "resolved")).isEqualTo(false);
    }

    @Test
    void aRunningInstanceReturnedByAMutationHasNoVariablesWhenNoneWereSet() {
        Map<String, Object> data = data(
                run(
                        alice,
                        "mutation { startProcessInstance(processDefinitionKey: \"order-by-message\") { ended variables { key } } }"));

        // the instance waits in the user task, so it is not ended and variables is empty (none were set)
        assertThat((Object) at(data, "startProcessInstance", "ended")).isEqualTo(false);
        assertThat((List<?>) at(data, "startProcessInstance", "variables")).isEmpty();
    }

    @Test
    void anEndedInstanceReturnedByAMutationHasNoRuntimeVariables() {
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "no-wait.bpmn",
                        Bpmn.createExecutableProcess("no-wait")
                                .operatonHistoryTimeToLive(30)
                                .startEvent()
                                .endEvent()
                                .done())
                .deploy();

        Map<String, Object> data = data(run(
                alice,
                "mutation { startProcessInstance(processDefinitionKey: \"no-wait\","
                        + " variables: [{key: \"k\", value: \"v\"}]) { ended variables { key } } }"));

        assertThat((Object) at(data, "startProcessInstance", "ended")).isEqualTo(true);
        assertThat((List<?>) at(data, "startProcessInstance", "variables")).isEmpty();
    }

    // ---- depth and complexity limits ---------------------------------------------------------------

    @Test
    void aCyclicQueryDeeperThanTheLimitIsRejectedBeforeAnyEngineQuery() {
        startApproval("order-10");
        GraphQlApiPlugin limited = plugin(p -> p.setMaxQueryDepth(4));

        ExecutionResult tooDeep =
                run(limited, alice, "{ processInstances { tasks { processInstance { tasks { id } } } } }");
        ExecutionResult atTheLimit = run(limited, alice, "{ processInstances { tasks { processInstance { id } } } }");

        assertThat(tooDeep.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query depth exceeded"));
        assertThat(tooDeep.<Object>getData()).as("no data fetcher ran").isNull();
        assertThat(data(atTheLimit)).containsOnlyKeys("processInstances");
        assertThat((Object) at(data(atTheLimit), "processInstances", 0, "tasks", 0, "processInstance", "id"))
                .isNotNull();
    }

    @Test
    void anAliasAmplifiedQueryBeyondTheComplexityLimitIsRejected() {
        StringBuilder query = new StringBuilder("{");
        for (int i = 0; i < 60; i++) { // 60 x (1 + 100 default rows x 1) = 6060 > 5000
            query.append(" a").append(i).append(": processDefinitions { key }");
        }
        query.append(" }");

        ExecutionResult result = run(alice, query.toString());

        assertThat(result.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query complexity exceeded"));
        assertThat(result.<Object>getData()).isNull();
    }

    @Test
    void nestedListsOfTheCyclicIdentitySchemaAreRejectedByDefault() {
        ExecutionResult result = run(alice, "{ users(maxResults: 1000) { groups { members { id } } } }");

        assertThat(result.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query complexity exceeded"));
        assertThat(result.<Object>getData()).isNull();
    }

    @Test
    void theComplexityIsCountedExactly() {
        // { processDefinitions(maxResults: 5) { key } } = 1 + 5 x 1
        String paged = "{ processDefinitions(maxResults: 5) { key } }";
        // a nested list counts 10 rows: 1 + 100 default rows x (1 + 10 x 1)
        String nested = "{ processInstances { tasks { id } } }";

        assertThat(run(plugin(p -> p.setMaxQueryComplexity(6)), alice, paged).getErrors())
                .isEmpty();
        assertThat(run(plugin(p -> p.setMaxQueryComplexity(5)), alice, paged).getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query complexity exceeded"));
        assertThat(run(plugin(p -> p.setMaxQueryComplexity(1101)), alice, nested)
                        .getErrors())
                .isEmpty();
        assertThat(run(plugin(p -> p.setMaxQueryComplexity(1100)), alice, nested)
                        .getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query complexity exceeded"));
    }

    // ---- OBJECT input ---------------------------------------------------------------------------

    private static final String OBJECT_MUTATION =
            "mutation($vars: [VariableInput!]) { startProcessInstance(processDefinitionKey: \"approval\","
                    + " variables: $vars) { id variables(names: [\"o\"]) {"
                    + " key value valueType serializationDataFormat objectTypeName } } }";

    private static Map<String, Object> objectInput(String type, String format) {
        return Map.of(
                "vars",
                List.of(Map.of(
                        "key", "o",
                        "value", "{\"a\":1}",
                        "valueType", "OBJECT",
                        "serializationDataFormat", format,
                        "objectTypeName", type)));
    }

    @Test
    void anObjectOfAnAllowlistedTypeRoundTripsSerialized() {
        Map<String, Object> data =
                data(run(alice, OBJECT_MUTATION, objectInput("java.util.HashMap", "application/json")));

        assertThat((Object) at(data, "startProcessInstance", "variables", 0, "key"))
                .isEqualTo("o");
        assertThat((Object) at(data, "startProcessInstance", "variables", 0, "value"))
                .isEqualTo("{\"a\":1}");
        assertThat((Object) at(data, "startProcessInstance", "variables", 0, "valueType"))
                .isEqualTo("OBJECT");
        assertThat((Object) at(data, "startProcessInstance", "variables", 0, "serializationDataFormat"))
                .isEqualTo("application/json");
        assertThat((Object) at(data, "startProcessInstance", "variables", 0, "objectTypeName"))
                .isEqualTo("java.util.HashMap");
    }

    @Test
    void anObjectOfANonAllowlistedTypeIsRejectedAndSetsNothing() {
        ExecutionResult result = run(alice, OBJECT_MUTATION, objectInput("java.util.ArrayList", "application/json"));

        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.BAD_REQUEST);
            assertThat(e.getMessage()).contains("objects of the type 'java.util.ArrayList' are not accepted");
        });
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    void anObjectIsRejectedWithoutAnAllowlistAndJavaSerializationNeverAccepted() {
        GraphQlApiPlugin none = plugin(p -> {});

        ExecutionResult noAllowlist =
                none.execute(OBJECT_MUTATION, objectInput("java.util.HashMap", "application/json"), null, alice);
        ExecutionResult javaSerialization = PLUGIN.execute(
                OBJECT_MUTATION, objectInput("java.util.HashMap", "application/x-java-serialized-object"), null, alice);

        assertThat(noAllowlist.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("are not accepted"));
        assertThat(javaSerialization.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage())
                        .isEqualTo("variable 'o': Java serialization is never accepted for an OBJECT"));
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    // ---- errors ---------------------------------------------------------------------------------

    @Test
    void anUnexpectedEngineFailureReachesTheClientOnlyAsAnErrorId() {
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "leaking.bpmn",
                        Bpmn.createExecutableProcess("leaking")
                                .operatonHistoryTimeToLive(30)
                                .startEvent()
                                .serviceTask("boom")
                                .operatonClass(SecretDelegate.class.getName())
                                .endEvent()
                                .done())
                .deploy();

        ExecutionResult result =
                run(alice, "mutation { startProcessInstance(processDefinitionKey: \"leaking\") { id } }");

        assertThat(result.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.INTERNAL_ERROR);
            assertThat(e.getMessage()).matches("internal error, error id [0-9a-f-]{36} \\(see the server log\\)");
            assertThat(e.toSpecification().toString()).doesNotContain("hunter2", "postgresql");
        });
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    // ---- nested lists fail loudly ---------------------------------------------------------------

    private String busyInstance() {
        var busy = Bpmn.createExecutableProcess("busy")
                .operatonHistoryTimeToLive(30)
                .startEvent()
                .parallelGateway("fork")
                .userTask("t1")
                .endEvent()
                .moveToNode("fork")
                .userTask("t2")
                .endEvent()
                .moveToNode("fork")
                .serviceTask("f1")
                .operatonAsyncBefore()
                .operatonFailedJobRetryTimeCycle("R1/PT0S")
                .operatonExpression("${doesNotExist.call()}")
                .endEvent()
                .moveToNode("fork")
                .serviceTask("f2")
                .operatonAsyncBefore()
                .operatonFailedJobRetryTimeCycle("R1/PT0S")
                .operatonExpression("${doesNotExist.call()}")
                .endEvent()
                .done();
        processEngine
                .getRepositoryService()
                .createDeployment()
                .addModelInstance("busy.bpmn", busy)
                .deploy();
        String id = processEngine
                .getRuntimeService()
                .startProcessInstanceByKey("busy")
                .getId();
        processEngine.getRuntimeService().setVariable(id, "a", "1");
        processEngine.getRuntimeService().setVariable(id, "b", "2");
        for (var job : processEngine.getManagementService().createJobQuery().list()) {
            assertThatThrownBy(() -> processEngine.getManagementService().executeJob(job.getId()))
                    .isInstanceOf(RuntimeException.class);
        }
        var identity = processEngine.getIdentityService();
        var multi = identity.newUser("multi");
        identity.saveUser(multi);
        identity.createMembership("multi", "sales");
        identity.createMembership("multi", "viewers");
        return id;
    }

    /** field, query, path to the list, number of rows (-1: more than two). */
    private static Object[][] nestedLists(String id) {
        return new Object[][] {
            {
                "ProcessInstance.tasks",
                "{ processInstance(id: \"" + id + "\") { tasks { id } } }",
                new Object[] {"processInstance", "tasks"},
                2
            },
            {
                "ProcessInstance.incidents",
                "{ processInstance(id: \"" + id + "\") { incidents { id } } }",
                new Object[] {"processInstance", "incidents"},
                2
            },
            {
                "HistoricProcessInstance.activityInstances",
                "{ historicProcessInstances(processInstanceId: \"" + id + "\") { activityInstances { id } } }",
                new Object[] {"historicProcessInstances", 0, "activityInstances"},
                -1
            },
            {
                "HistoricProcessInstance.incidents",
                "{ historicProcessInstances(processInstanceId: \"" + id + "\") { incidents { id } } }",
                new Object[] {"historicProcessInstances", 0, "incidents"},
                2
            },
            {
                "HistoricProcessInstance.variables",
                "{ historicProcessInstances(processInstanceId: \"" + id + "\") { variables { key } } }",
                new Object[] {"historicProcessInstances", 0, "variables"},
                2
            },
            {"User.groups", "{ user(id: \"multi\") { groups { id } } }", new Object[] {"user", "groups"}, 2},
            {"Group.members", "{ group(id: \"sales\") { members { id } } }", new Object[] {"group", "members"}, 2}
        };
    }

    @Test
    void everyNestedListFailsLoudlyInsteadOfTruncatingAtMaxPageSize() {
        String id = busyInstance();
        GraphQlApiPlugin onePerPage = plugin(p -> {
            p.setDefaultPageSize(1);
            p.setMaxPageSize(1);
        });

        Object[][] cases = nestedLists(id);
        assertThat(cases.length).as("all seven nested list fields").isEqualTo(7);
        for (Object[] c : cases) {
            ExecutionResult result = run(onePerPage, alice, (String) c[1]);

            assertThat(result.getErrors()).as((String) c[0]).singleElement().satisfies(e -> {
                assertThat(e.getErrorType()).isEqualTo(GraphQlApiErrorType.BAD_REQUEST);
                assertThat(e.getMessage()).startsWith(c[0] + " has more than 1 entries");
            });
        }
    }

    @Test
    void aNestedListWithExactlyMaxPageSizeRowsIsReturnedWhole() {
        String id = busyInstance();
        GraphQlApiPlugin twoPerPage = plugin(p -> {
            p.setDefaultPageSize(2);
            p.setMaxPageSize(2);
        });

        for (Object[] c : nestedLists(id)) {
            if ((int) c[3] < 0) {
                continue; // activityInstances has more than two rows
            }
            ExecutionResult result = run(twoPerPage, alice, (String) c[1]);

            assertThat((List<?>) at(data(result), (Object[]) c[2]))
                    .as((String) c[0])
                    .hasSize((int) c[3]);
        }
    }

    // ---- tenants --------------------------------------------------------------------------------

    @Test
    void aUserSeesOnlyTheDataOfItsOwnTenants() {
        var identity = processEngine.getIdentityService();
        identity.saveTenant(identity.newTenant("t1"));
        identity.saveTenant(identity.newTenant("t2"));
        var u = identity.newUser("tenanted");
        identity.saveUser(u);
        identity.createMembership("tenanted", "sales");
        identity.createTenantUserMembership("t1", "tenanted");
        for (String tenant : List.of("t1", "t2")) {
            processEngine
                    .getRepositoryService()
                    .createDeployment()
                    .tenantId(tenant)
                    .addModelInstance(tenant + ".bpmn", process(tenant + "-proc"))
                    .deploy();
            processEngine.getRuntimeService().startProcessInstanceByKey(tenant + "-proc", "biz-" + tenant);
        }
        AuthenticatedUser tenanted = AuthenticatedUser.forUser(processEngine, "tenanted");
        String query = "{ processDefinitions { key tenantId } processInstances { businessKey tenantId } }";

        assertThat(tenanted.tenantIds()).containsExactly("t1");
        Map<String, Object> asTenanted = data(run(tenanted, query));
        Map<String, Object> asAlice = data(run(alice, query));

        assertThat((List<Map<String, Object>>) at(asTenanted, "processDefinitions"))
                .extracting(d -> d.get("key") + "/" + d.get("tenantId"))
                .containsExactly("approval/null", "failing/null", "order-by-message/null", "t1-proc/t1");
        assertThat((List<Map<String, Object>>) at(asTenanted, "processInstances"))
                .extracting(p -> p.get("businessKey") + "/" + p.get("tenantId"))
                .containsExactly("biz-t1/t1");
        assertThat((List<Map<String, Object>>) at(asAlice, "processDefinitions"))
                .extracting(d -> d.get("key"))
                .containsExactly("approval", "failing", "order-by-message");
        assertThat((List<?>) at(asAlice, "processInstances")).isEmpty();
        assertThat((List<?>) at(
                        data(run(tenanted, "{ processDefinitions(tenantId: \"t2\") { key } }")), "processDefinitions"))
                .isEmpty();
    }
}
