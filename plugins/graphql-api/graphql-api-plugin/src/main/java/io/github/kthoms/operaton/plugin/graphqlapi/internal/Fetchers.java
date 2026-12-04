/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.internal;

import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.idl.TypeRuntimeWiring;
import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticationRequiredException;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiArgumentException;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiSettings;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlContextKeys;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.GroupView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.HistoricActivityInstanceView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.HistoricIncidentView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.HistoricProcessInstanceView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.HistoricTaskInstanceView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.HistoricVariableView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.IncidentView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.MessageCorrelationView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.ProcessDefinitionView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.ProcessInstanceView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.TaskView;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Views.UserView;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricActivityInstanceQuery;
import org.operaton.bpm.engine.history.HistoricIncidentQuery;
import org.operaton.bpm.engine.history.HistoricProcessInstanceQuery;
import org.operaton.bpm.engine.history.HistoricTaskInstanceQuery;
import org.operaton.bpm.engine.history.HistoricVariableInstanceQuery;
import org.operaton.bpm.engine.identity.GroupQuery;
import org.operaton.bpm.engine.identity.UserQuery;
import org.operaton.bpm.engine.impl.identity.Authentication;
import org.operaton.bpm.engine.query.Query;
import org.operaton.bpm.engine.repository.ProcessDefinitionQuery;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceQuery;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.task.TaskQuery;
import org.operaton.bpm.engine.variable.VariableMap;

/**
 * The data fetchers. Every fetcher runs inside {@link #field}: the engine's identity service carries the
 * {@link AuthenticatedUser} of the operation for the duration of the fetch, so the engine's
 * authorization applies to each engine call, whichever thread graphql-java executes the fetcher on.
 * Stateless apart from the engine supplier and the immutable settings: safe for concurrent use.
 */
final class Fetchers {

    private final Supplier<ProcessEngine> engineSupplier;
    private final GraphQlApiSettings settings;

    Fetchers(Supplier<ProcessEngine> engine, GraphQlApiSettings settings) {
        this.engineSupplier = engine;
        this.settings = settings;
    }

    // ---- registration and authentication ------------------------------------------------------

    void field(TypeRuntimeWiring.Builder type, String name, DataFetcher<?> fetcher) {
        type.dataFetcher(name, (DataFetcher<Object>) env -> runAs(env, fetcher));
    }

    private Object runAs(DataFetchingEnvironment env, DataFetcher<?> fetcher) throws Exception {
        AuthenticatedUser user = env.getGraphQlContext().get(GraphQlContextKeys.AUTHENTICATED_USER);
        if (user == null) {
            throw new AuthenticationRequiredException(
                    "no authenticated user: the GraphQL context has no " + GraphQlContextKeys.AUTHENTICATED_USER);
        }
        IdentityService identity = engine().getIdentityService();
        Authentication previous = identity.getCurrentAuthentication();
        identity.setAuthentication(user.userId(), user.groupIds(), user.tenantIds());
        try {
            return fetcher.get(env);
        } finally {
            if (previous == null) {
                identity.clearAuthentication();
            } else {
                identity.setAuthentication(previous);
            }
        }
    }

    private ProcessEngine engine() {
        return engineSupplier.get();
    }

    private static AuthenticatedUser currentUser(DataFetchingEnvironment env) {
        return env.getGraphQlContext().get(GraphQlContextKeys.AUTHENTICATED_USER);
    }

    // ---- helpers --------------------------------------------------------------------------------

    private <U, V> List<V> page(Query<?, U> query, DataFetchingEnvironment env, Function<U, V> view) {
        Integer first = env.getArgument("firstResult");
        Integer max = env.getArgument("maxResults");
        int firstResult = first == null ? 0 : first;
        int maxResults = max == null ? settings.defaultPageSize() : max;
        if (firstResult < 0) {
            throw new GraphQlApiArgumentException("firstResult must not be negative but is " + firstResult);
        }
        if (maxResults < 1 || maxResults > settings.maxPageSize()) {
            throw new GraphQlApiArgumentException(
                    "maxResults must be between 1 and " + settings.maxPageSize() + " but is " + maxResults);
        }
        return query.listPage(firstResult, maxResults).stream().map(view).toList();
    }

    /**
     * All rows of a nested list field, at most {@code maxPageSize}: more rows fail the operation instead of
     * being cut silently (one more row than the limit is fetched to tell).
     */
    private <U, V> List<V> nested(Query<?, U> query, String field, Function<U, V> view) {
        int max = settings.maxPageSize();
        List<U> rows = query.listPage(0, max + 1);
        if (rows.size() > max) {
            throw new GraphQlApiArgumentException(field + " has more than " + max
                    + " entries; query them with the top-level query and its paging arguments");
        }
        return rows.stream().map(view).toList();
    }

    private static boolean has(DataFetchingEnvironment env, String argument) {
        return env.getArgument(argument) != null;
    }

    private static String str(DataFetchingEnvironment env, String argument) {
        return env.getArgument(argument);
    }

    private static boolean flag(DataFetchingEnvironment env, String argument) {
        return Boolean.TRUE.equals(env.<Boolean>getArgument(argument));
    }

    private static <V> V orNotFound(V found, String what, String id) {
        if (found == null) {
            throw new GraphQlApiArgumentException(what + " '" + id + "' does not exist or is not visible to you");
        }
        return found;
    }

    private static List<String> names(DataFetchingEnvironment env) {
        return env.getArgument("names");
    }

    private static List<Map<String, Object>> variablesArgument(DataFetchingEnvironment env) {
        return env.getArgument("variables");
    }

    // ---- repository -----------------------------------------------------------------------------

    Object processDefinitions(DataFetchingEnvironment env) {
        ProcessDefinitionQuery q = engine().getRepositoryService().createProcessDefinitionQuery();
        if (has(env, "key")) {
            q.processDefinitionKey(str(env, "key"));
        }
        if (has(env, "nameLike")) {
            q.processDefinitionNameLike(str(env, "nameLike"));
        }
        if (flag(env, "latest")) {
            q.latestVersion();
        }
        if (has(env, "suspended")) {
            if (flag(env, "suspended")) {
                q.suspended();
            } else {
                q.active();
            }
        }
        if (has(env, "tenantId")) {
            q.tenantIdIn(str(env, "tenantId"));
        }
        q.orderByProcessDefinitionKey().asc().orderByProcessDefinitionVersion().desc();
        return page(q, env, ProcessDefinitionView::of);
    }

    Object processDefinition(DataFetchingEnvironment env) {
        return definition(str(env, "id"));
    }

    private ProcessDefinitionView definition(String id) {
        if (id == null) {
            return null;
        }
        var d = engine().getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionId(id)
                .singleResult();
        return d == null ? null : ProcessDefinitionView.of(d);
    }

    // ---- runtime --------------------------------------------------------------------------------

    Object processInstances(DataFetchingEnvironment env) {
        ProcessInstanceQuery q = engine().getRuntimeService().createProcessInstanceQuery();
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "processDefinitionKey")) {
            q.processDefinitionKey(str(env, "processDefinitionKey"));
        }
        if (has(env, "businessKey")) {
            q.processInstanceBusinessKey(str(env, "businessKey"));
        }
        if (has(env, "suspended")) {
            if (flag(env, "suspended")) {
                q.suspended();
            } else {
                q.active();
            }
        }
        if (has(env, "tenantId")) {
            q.tenantIdIn(str(env, "tenantId"));
        }
        q.orderByProcessInstanceId().asc();
        return page(q, env, ProcessInstanceView::of);
    }

    Object processInstance(DataFetchingEnvironment env) {
        return processInstanceView(str(env, "id"));
    }

    private ProcessInstanceView processInstanceView(String id) {
        if (id == null) {
            return null;
        }
        ProcessInstance p = engine().getRuntimeService()
                .createProcessInstanceQuery()
                .processInstanceId(id)
                .singleResult();
        return p == null ? null : ProcessInstanceView.of(p);
    }

    Object tasks(DataFetchingEnvironment env) {
        TaskQuery q = engine().getTaskService().createTaskQuery().initializeFormKeys();
        if (has(env, "assignee")) {
            q.taskAssignee(str(env, "assignee"));
        }
        if (flag(env, "unassigned")) {
            q.taskUnassigned();
        }
        if (has(env, "candidateUser")) {
            q.taskCandidateUser(str(env, "candidateUser"));
        }
        if (has(env, "candidateGroup")) {
            q.taskCandidateGroup(str(env, "candidateGroup"));
        }
        if (has(env, "name")) {
            q.taskName(str(env, "name"));
        }
        if (has(env, "nameLike")) {
            q.taskNameLike(str(env, "nameLike"));
        }
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "processDefinitionKey")) {
            q.processDefinitionKey(str(env, "processDefinitionKey"));
        }
        if (has(env, "tenantId")) {
            q.tenantIdIn(str(env, "tenantId"));
        }
        q.orderByTaskCreateTime().desc().orderByTaskId().asc();
        return page(q, env, TaskView::of);
    }

    Object task(DataFetchingEnvironment env) {
        return taskView(str(env, "id"));
    }

    private TaskView taskView(String id) {
        Task t = engine().getTaskService()
                .createTaskQuery()
                .initializeFormKeys()
                .taskId(id)
                .singleResult();
        return t == null ? null : TaskView.of(t);
    }

    Object incidents(DataFetchingEnvironment env) {
        var q = engine().getRuntimeService().createIncidentQuery();
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "processDefinitionId")) {
            q.processDefinitionId(str(env, "processDefinitionId"));
        }
        if (has(env, "incidentType")) {
            q.incidentType(str(env, "incidentType"));
        }
        q.orderByIncidentTimestamp().desc();
        return page(q, env, IncidentView::of);
    }

    // ---- nested runtime fields ------------------------------------------------------------------

    Object instanceProcessDefinition(DataFetchingEnvironment env) {
        ProcessInstanceView source = env.getSource();
        return definition(source.processDefinitionId());
    }

    Object instanceVariables(DataFetchingEnvironment env) {
        ProcessInstanceView source = env.getSource();
        if (source.ended()) {
            return List.of(); // an ended instance has no runtime variables; historicVariables has them
        }
        List<String> names = names(env);
        VariableMap variables = names == null
                ? engine().getRuntimeService().getVariablesTyped(source.id(), false)
                : engine().getRuntimeService().getVariablesTyped(source.id(), names, false);
        return VariableConverter.views(variables);
    }

    Object instanceTasks(DataFetchingEnvironment env) {
        ProcessInstanceView source = env.getSource();
        return nested(
                engine().getTaskService()
                        .createTaskQuery()
                        .initializeFormKeys()
                        .processInstanceId(source.id())
                        .orderByTaskCreateTime()
                        .desc()
                        .orderByTaskId()
                        .asc(),
                "ProcessInstance.tasks",
                TaskView::of);
    }

    Object instanceIncidents(DataFetchingEnvironment env) {
        ProcessInstanceView source = env.getSource();
        return nested(
                engine().getRuntimeService().createIncidentQuery().processInstanceId(source.id()),
                "ProcessInstance.incidents",
                IncidentView::of);
    }

    Object taskAssignee(DataFetchingEnvironment env) {
        TaskView source = env.getSource();
        return source.assignee() == null ? null : userView(source.assignee());
    }

    Object taskProcessInstance(DataFetchingEnvironment env) {
        TaskView source = env.getSource();
        return source.processInstanceId() == null ? null : processInstanceView(source.processInstanceId());
    }

    Object taskProcessDefinition(DataFetchingEnvironment env) {
        TaskView source = env.getSource();
        return definition(source.processDefinitionId());
    }

    Object taskVariables(DataFetchingEnvironment env) {
        TaskView source = env.getSource();
        List<String> names = names(env);
        VariableMap variables = names == null
                ? engine().getTaskService().getVariablesTyped(source.id(), false)
                : engine().getTaskService().getVariablesTyped(source.id(), names, false);
        return VariableConverter.views(variables);
    }

    Object correlationProcessInstance(DataFetchingEnvironment env) {
        MessageCorrelationView source = env.getSource();
        return processInstanceView(source.processInstanceId());
    }

    // ---- history --------------------------------------------------------------------------------

    Object historicProcessInstances(DataFetchingEnvironment env) {
        HistoricProcessInstanceQuery q = engine().getHistoryService().createHistoricProcessInstanceQuery();
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "processDefinitionKey")) {
            q.processDefinitionKey(str(env, "processDefinitionKey"));
        }
        if (has(env, "businessKey")) {
            q.processInstanceBusinessKey(str(env, "businessKey"));
        }
        if (has(env, "startedBy")) {
            q.startedBy(str(env, "startedBy"));
        }
        if (flag(env, "finished")) {
            q.finished();
        }
        if (flag(env, "unfinished")) {
            q.unfinished();
        }
        if (has(env, "tenantId")) {
            q.tenantIdIn(str(env, "tenantId"));
        }
        q.orderByProcessInstanceStartTime().desc();
        return page(q, env, HistoricProcessInstanceView::of);
    }

    Object historicActivityInstances(DataFetchingEnvironment env) {
        HistoricActivityInstanceQuery q = engine().getHistoryService().createHistoricActivityInstanceQuery();
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "activityType")) {
            q.activityType(str(env, "activityType"));
        }
        if (has(env, "taskAssignee")) {
            q.taskAssignee(str(env, "taskAssignee"));
        }
        if (flag(env, "finished")) {
            q.finished();
        }
        q.orderByHistoricActivityInstanceStartTime()
                .asc()
                .orderByHistoricActivityInstanceId()
                .asc();
        return page(q, env, HistoricActivityInstanceView::of);
    }

    Object historicTaskInstances(DataFetchingEnvironment env) {
        HistoricTaskInstanceQuery q = engine().getHistoryService().createHistoricTaskInstanceQuery();
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "processDefinitionKey")) {
            q.processDefinitionKey(str(env, "processDefinitionKey"));
        }
        if (has(env, "assignee")) {
            q.taskAssignee(str(env, "assignee"));
        }
        if (flag(env, "finished")) {
            q.finished();
        }
        q.orderByHistoricActivityInstanceStartTime().desc().orderByTaskId().asc();
        return page(q, env, HistoricTaskInstanceView::of);
    }

    Object historicIncidents(DataFetchingEnvironment env) {
        HistoricIncidentQuery q = engine().getHistoryService().createHistoricIncidentQuery();
        if (has(env, "processInstanceId")) {
            q.processInstanceId(str(env, "processInstanceId"));
        }
        if (has(env, "processDefinitionKey")) {
            q.processDefinitionKey(str(env, "processDefinitionKey"));
        }
        if (has(env, "incidentType")) {
            q.incidentType(str(env, "incidentType"));
        }
        q.orderByCreateTime().desc();
        return page(q, env, HistoricIncidentView::of);
    }

    Object historicVariables(DataFetchingEnvironment env) {
        return historicVariables(str(env, "processInstanceId"), names(env), env);
    }

    private List<HistoricVariableView> historicVariables(
            String processInstanceId, List<String> names, DataFetchingEnvironment env) {
        HistoricVariableInstanceQuery q = engine().getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(processInstanceId)
                .disableCustomObjectDeserialization();
        if (names != null) {
            q.variableNameIn(names.toArray(String[]::new));
        }
        q.orderByVariableName().asc();
        return page(q, env, HistoricVariableView::of);
    }

    Object historicInstanceActivities(DataFetchingEnvironment env) {
        HistoricProcessInstanceView source = env.getSource();
        return nested(
                engine().getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(source.id())
                        .orderByHistoricActivityInstanceStartTime()
                        .asc()
                        .orderByHistoricActivityInstanceId()
                        .asc(),
                "HistoricProcessInstance.activityInstances",
                HistoricActivityInstanceView::of);
    }

    Object historicInstanceIncidents(DataFetchingEnvironment env) {
        HistoricProcessInstanceView source = env.getSource();
        return nested(
                engine().getHistoryService().createHistoricIncidentQuery().processInstanceId(source.id()),
                "HistoricProcessInstance.incidents",
                HistoricIncidentView::of);
    }

    Object historicInstanceVariables(DataFetchingEnvironment env) {
        HistoricProcessInstanceView source = env.getSource();
        HistoricVariableInstanceQuery q = engine().getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(source.id())
                .disableCustomObjectDeserialization();
        List<String> names = names(env);
        if (names != null) {
            q.variableNameIn(names.toArray(String[]::new));
        }
        return nested(q.orderByVariableName().asc(), "HistoricProcessInstance.variables", HistoricVariableView::of);
    }

    // ---- identity -------------------------------------------------------------------------------

    private UserView userView(String id) {
        var u = engine().getIdentityService().createUserQuery().userId(id).singleResult();
        return u == null ? null : UserView.of(u);
    }

    Object users(DataFetchingEnvironment env) {
        UserQuery q = engine().getIdentityService().createUserQuery();
        if (has(env, "firstName")) {
            q.userFirstName(str(env, "firstName"));
        }
        if (has(env, "firstNameLike")) {
            q.userFirstNameLike(str(env, "firstNameLike"));
        }
        if (has(env, "lastName")) {
            q.userLastName(str(env, "lastName"));
        }
        if (has(env, "memberOfGroup")) {
            q.memberOfGroup(str(env, "memberOfGroup"));
        }
        q.orderByUserId().asc();
        return page(q, env, UserView::of);
    }

    Object user(DataFetchingEnvironment env) {
        return userView(str(env, "id"));
    }

    Object groups(DataFetchingEnvironment env) {
        GroupQuery q = engine().getIdentityService().createGroupQuery();
        if (has(env, "name")) {
            q.groupName(str(env, "name"));
        }
        if (has(env, "nameLike")) {
            q.groupNameLike(str(env, "nameLike"));
        }
        if (has(env, "type")) {
            q.groupType(str(env, "type"));
        }
        if (has(env, "member")) {
            q.groupMember(str(env, "member"));
        }
        q.orderByGroupId().asc();
        return page(q, env, GroupView::of);
    }

    Object group(DataFetchingEnvironment env) {
        var g = engine().getIdentityService()
                .createGroupQuery()
                .groupId(str(env, "id"))
                .singleResult();
        return g == null ? null : GroupView.of(g);
    }

    Object userGroups(DataFetchingEnvironment env) {
        UserView source = env.getSource();
        return nested(
                engine().getIdentityService()
                        .createGroupQuery()
                        .groupMember(source.id())
                        .orderByGroupId()
                        .asc(),
                "User.groups",
                GroupView::of);
    }

    Object groupMembers(DataFetchingEnvironment env) {
        GroupView source = env.getSource();
        return nested(
                engine().getIdentityService()
                        .createUserQuery()
                        .memberOfGroup(source.id())
                        .orderByUserId()
                        .asc(),
                "Group.members",
                UserView::of);
    }

    // ---- mutations ------------------------------------------------------------------------------

    Object startProcessInstance(DataFetchingEnvironment env) {
        var builder = engine().getRuntimeService()
                .createProcessInstanceByKey(str(env, "processDefinitionKey"))
                .businessKey(str(env, "businessKey"));
        builder.setVariables(
                VariableConverter.toEngineVariables(variablesArgument(env), settings.allowedObjectTypes()));
        return ProcessInstanceView.of(builder.execute());
    }

    Object startProcessInstanceByMessage(DataFetchingEnvironment env) {
        ProcessInstance started = engine().getRuntimeService()
                .startProcessInstanceByMessage(
                        str(env, "messageName"),
                        str(env, "businessKey"),
                        VariableConverter.toEngineVariables(variablesArgument(env), settings.allowedObjectTypes()));
        return ProcessInstanceView.of(started);
    }

    Object correlateMessage(DataFetchingEnvironment env) {
        MessageCorrelationBuilder correlation =
                engine().getRuntimeService().createMessageCorrelation(str(env, "messageName"));
        if (has(env, "businessKey")) {
            correlation.processInstanceBusinessKey(str(env, "businessKey"));
        }
        if (has(env, "processInstanceId")) {
            correlation.processInstanceId(str(env, "processInstanceId"));
        }
        correlation.setVariables(
                VariableConverter.toEngineVariables(variablesArgument(env), settings.allowedObjectTypes()));
        MessageCorrelationResult result = correlation.correlateWithResult();
        return new MessageCorrelationView(
                result.getResultType().name(),
                result.getProcessInstance() == null
                        ? null
                        : result.getProcessInstance().getId(),
                result.getExecution() == null ? null : result.getExecution().getId());
    }

    Object claimTask(DataFetchingEnvironment env) {
        String taskId = str(env, "taskId");
        String userId =
                has(env, "userId") ? str(env, "userId") : currentUser(env).userId();
        engine().getTaskService().claim(taskId, userId);
        return orNotFound(taskView(taskId), "task", taskId);
    }

    Object unclaimTask(DataFetchingEnvironment env) {
        String taskId = str(env, "taskId");
        engine().getTaskService().setAssignee(taskId, null);
        return orNotFound(taskView(taskId), "task", taskId);
    }

    Object setAssignee(DataFetchingEnvironment env) {
        String taskId = str(env, "taskId");
        engine().getTaskService().setAssignee(taskId, str(env, "assignee"));
        return orNotFound(taskView(taskId), "task", taskId);
    }

    Object completeTask(DataFetchingEnvironment env) {
        String taskId = str(env, "taskId");
        Task task = orNotFound(
                engine().getTaskService().createTaskQuery().taskId(taskId).singleResult(), "task", taskId);
        String processInstanceId = task.getProcessInstanceId();
        engine().getTaskService()
                .complete(
                        taskId,
                        VariableConverter.toEngineVariables(variablesArgument(env), settings.allowedObjectTypes()));
        return processInstanceId == null ? null : processInstanceView(processInstanceId);
    }
}
