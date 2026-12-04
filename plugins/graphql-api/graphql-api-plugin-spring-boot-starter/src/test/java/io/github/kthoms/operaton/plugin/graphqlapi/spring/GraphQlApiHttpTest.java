/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resource;
import org.operaton.bpm.engine.authorization.Resources;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.graphql.client.HttpSyncGraphQlClient;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Real GraphQL requests over HTTP against a Spring Boot application with an embedded engine: Spring
 * Security authenticates (HTTP Basic), the engine's authorization decides.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "operaton.extensions.plugin.graphql-api.max-query-depth=6")
class GraphQlApiHttpTest {

    @Autowired
    Environment environment;

    @Autowired
    ProcessEngine engine;

    private RestClient rest(String user, String password) {
        RestClient.Builder builder =
                RestClient.builder().baseUrl("http://localhost:" + environment.getProperty("local.server.port"));
        if (user != null) {
            builder.defaultHeaders(h -> h.setBasicAuth(user, password));
        }
        return builder.build();
    }

    private HttpSyncGraphQlClient client(String user, String password) {
        RestClient rest = RestClient.builder()
                .baseUrl(baseUrl() + "/graphql")
                .defaultHeaders(h -> h.setBasicAuth(user, password))
                .build();
        return HttpSyncGraphQlClient.create(rest);
    }

    @SuppressWarnings("unchecked")
    private static List<String> keys(HttpSyncGraphQlClient client) {
        return client
                .document("{ processDefinitions { key } }")
                .retrieveSync("processDefinitions")
                .toEntityList(Map.class)
                .stream()
                .map(m -> (String) m.get("key"))
                .toList();
    }

    private String baseUrl() {
        return "http://localhost:" + environment.getProperty("local.server.port");
    }

    @BeforeEach
    void setUp() {
        var identity = engine.getIdentityService();
        identity.saveGroup(identity.newGroup("sales"));
        for (String id : List.of("alice", "bob")) {
            identity.saveUser(identity.newUser(id));
        }
        identity.createMembership("alice", "sales");
        for (Resource r : List.of(Resources.PROCESS_DEFINITION, Resources.PROCESS_INSTANCE, Resources.TASK)) {
            Authorization a = engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            a.setGroupId("sales");
            a.setResource(r);
            a.setResourceId(Authorization.ANY);
            a.addPermission(Permissions.ALL);
            engine.getAuthorizationService().saveAuthorization(a);
        }
    }

    @AfterEach
    void tearDown() {
        var runtime = engine.getRuntimeService();
        runtime.createProcessInstanceQuery()
                .list()
                .forEach(p -> runtime.deleteProcessInstance(p.getId(), "test", true));
        var identity = engine.getIdentityService();
        identity.createUserQuery().list().forEach(u -> identity.deleteUser(u.getId()));
        identity.createGroupQuery().list().forEach(g -> identity.deleteGroup(g.getId()));
        var auth = engine.getAuthorizationService();
        auth.createAuthorizationQuery().list().forEach(a -> auth.deleteAuthorization(a.getId()));
    }

    @Test
    void requestWithoutCredentialsIsRejectedBySpringSecurity() {
        int status = rest(null, null)
                .post()
                .uri("/graphql")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", "{ processDefinitions { key } }"))
                .exchange((req, res) -> res.getStatusCode().value());

        assertThat(status).isEqualTo(401);
    }

    @Test
    void anAuthorizedUserQueriesDefinitionsAndTasks() {
        HttpSyncGraphQlClient alice = client("alice", "alice-pw");

        List<String> keys = keys(alice);

        assertThat(keys).containsExactly("order");
    }

    @Test
    void theEnginesAuthorizationFiltersPerUser() {
        List<String> keys = keys(client("bob", "bob-pw"));

        assertThat(keys).isEmpty();
    }

    @Test
    void startClaimAndCompleteOverHttp() {
        HttpSyncGraphQlClient alice = client("alice", "alice-pw");

        String instanceId = alice.document(
                        "mutation { startProcessInstance(processDefinitionKey: \"order\","
                                + " businessKey: \"o-1\", variables: [{key: \"amount\", value: \"5\", valueType: INTEGER}]) { id } }")
                .retrieveSync("startProcessInstance.id")
                .toEntity(String.class);
        String taskId = alice.document("{ tasks(processInstanceId: \"" + instanceId + "\") { id } }")
                .retrieveSync("tasks[0].id")
                .toEntity(String.class);
        String assignee = alice.document("mutation { claimTask(taskId: \"" + taskId + "\") { assignee } }")
                .retrieveSync("claimTask.assignee")
                .toEntity(String.class);
        alice.document("mutation { completeTask(taskId: \"" + taskId + "\") { id } }")
                .executeSync()
                .field("completeTask");

        assertThat(assignee).isEqualTo("alice");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .variableName("amount")
                        .singleResult()
                        .getValue())
                .isEqualTo(5);
    }

    @Test
    void errorsCarryAnErrorType() {
        HttpSyncGraphQlClient alice = client("alice", "alice-pw");

        var response = alice.document("mutation { startProcessInstance(processDefinitionKey: \"order\","
                        + " variables: [{key: \"a\", value: \"x\", valueType: INTEGER}]) { id } }")
                .executeSync();

        assertThat(response.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getErrorType().toString()).isEqualTo("BAD_REQUEST");
            assertThat(e.getMessage()).contains("not a valid INTEGER");
        });
    }

    @Test
    void aSpringSecurityPrincipalUnknownToTheEngineSeesNothingAndGetsNoError() {
        var response = client("carol", "carol-pw")
                .document("{ processDefinitions { key } tasks { id } }")
                .executeSync();

        assertThat(response.getErrors()).isEmpty();
        assertThat((List<?>) response.field("processDefinitions").getValue()).isEmpty();
        assertThat((List<?>) response.field("tasks").getValue()).isEmpty();
    }

    @Test
    void theConfiguredDepthLimitIsAppliedOverHttp() {
        HttpSyncGraphQlClient alice = client("alice", "alice-pw");

        var tooDeep = alice.document(
                        "{ processInstances { tasks { processInstance { tasks { processInstance { tasks { id } } } } } } }")
                .executeSync();
        var allowed = alice.document("{ processInstances { tasks { processInstance { id } } } }")
                .executeSync();

        assertThat(tooDeep.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query depth exceeded"));
        assertThat(allowed.getErrors()).isEmpty();
    }

    @Test
    void theDefaultComplexityLimitIsAppliedOverHttp() {
        var response = client("alice", "alice-pw")
                .document("{ users(maxResults: 1000) { groups { members { id } } } }")
                .executeSync();

        assertThat(response.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("maximum query complexity exceeded"));
    }

    @Test
    void introspectionIsOffByDefault() {
        var response = client("alice", "alice-pw")
                .document("{ __schema { types { name } } }")
                .executeSync();

        assertThat(response.getErrors())
                .singleElement()
                .satisfies(
                        e -> assertThat(e.getMessage()).isEqualTo("Introspection has been disabled for this request"));
    }

    /** Thrown by a delegate: its message must never reach a client. */
    public static class SecretDelegate implements org.operaton.bpm.engine.delegate.JavaDelegate {
        @Override
        public void execute(org.operaton.bpm.engine.delegate.DelegateExecution execution) {
            throw new org.operaton.bpm.engine.ProcessEngineException(
                    "connect to jdbc:postgresql://db.internal:5432 password=hunter2 failed");
        }
    }

    @Test
    void anUnexpectedFailureReachesTheClientOnlyAsAnErrorId() {
        var deployment = engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "leaking.bpmn",
                        org.operaton.bpm.model.bpmn.Bpmn.createExecutableProcess("leaking")
                                .operatonHistoryTimeToLive(30)
                                .startEvent()
                                .serviceTask("boom")
                                .operatonClass(SecretDelegate.class.getName())
                                .endEvent()
                                .done())
                .deploy();
        try {
            var response = client("alice", "alice-pw")
                    .document("mutation { startProcessInstance(processDefinitionKey: \"leaking\") { id } }")
                    .executeSync();

            assertThat(response.getErrors()).singleElement().satisfies(e -> {
                assertThat(e.getErrorType().toString()).isEqualTo("INTERNAL_ERROR");
                assertThat(e.getMessage()).matches("internal error, error id [0-9a-f-]{36} \\(see the server log\\)");
            });
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        } finally {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    @Test
    void anAuthorizationFailureIsForbidden() {
        var response = client("bob", "bob-pw")
                .document("mutation { startProcessInstance(processDefinitionKey: \"order\") { id } }")
                .executeSync();

        assertThat(response.getErrors()).singleElement().satisfies(e -> {
            assertThat(e.getErrorType().toString()).isEqualTo("FORBIDDEN");
            assertThat(e.getMessage()).contains("bob");
        });
    }
}
