/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.example;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpSyncGraphQlClient;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The loan desk end to end over HTTP and GraphQL, against PostgreSQL: a clerk starts an application and
 * reports the documents, an underwriter claims the review task and approves. The engine's authorization
 * keeps the clerk away from the task.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    Environment environment;

    private String url() {
        return "http://localhost:" + environment.getProperty("local.server.port") + "/api/graphql";
    }

    private HttpSyncGraphQlClient client(String user, String password) {
        return HttpSyncGraphQlClient.create(RestClient.builder()
                .baseUrl(url())
                .defaultHeaders(h -> h.setBasicAuth(user, password))
                .build());
    }

    @SuppressWarnings("unchecked")
    private static <T> T path(ClientGraphQlResponse response, String path) {
        assertThat(response.getErrors()).as("errors").isEmpty();
        return (T) response.field(path).getValue();
    }

    @Test
    void clerkStartsUnderwriterApproves() {
        HttpSyncGraphQlClient bob = client("bob", "bob");
        HttpSyncGraphQlClient alice = client("alice", "alice");

        // the clerk starts the application with typed variables
        String instanceId = path(bob.document("""
                                mutation {
                                  startProcessInstance(
                                    processDefinitionKey: "loan-application",
                                    businessKey: "loan-4711",
                                    variables: [
                                      {key: "applicant", value: "Erika Mustermann"},
                                      {key: "amount", value: "25000", valueType: INTEGER}
                                    ]) { id ended }
                                }""").executeSync(), "startProcessInstance.id");

        // the process waits for the documents: nothing to review yet
        List<?> before = path(
                alice.document("{ tasks(candidateGroup: \"underwriters\") { id } }")
                        .executeSync(),
                "tasks");
        assertThat(before).isEmpty();

        // the clerk reports the documents by message
        String resultType = path(
                bob.document("mutation { correlateMessage(messageName: \"documents-received\","
                                + " businessKey: \"loan-4711\") { resultType } }")
                        .executeSync(),
                "correlateMessage.resultType");
        assertThat(resultType).isEqualTo("Execution");

        // the clerk is not allowed to see tasks
        List<?> clerkTasks = path(bob.document("{ tasks { id } }").executeSync(), "tasks");
        assertThat(clerkTasks).isEmpty();

        // the underwriter finds the task with its variables, claims it and approves
        ClientGraphQlResponse found = alice.document("{ tasks(candidateGroup: \"underwriters\") {"
                        + " id name processInstance { businessKey }"
                        + " variables(names: [\"applicant\", \"amount\"]) { key value valueType } } }")
                .executeSync();
        Map<String, Object> task = path(found, "tasks[0]");
        assertThat(task).containsEntry("name", "Review application");
        String taskId = (String) task.get("id");
        assertThat((List<Map<String, Object>>) task.get("variables"))
                .extracting(v -> v.get("key") + "=" + v.get("value") + ":" + v.get("valueType"))
                .containsExactlyInAnyOrder("applicant=Erika Mustermann:STRING", "amount=25000:INTEGER");

        assertThat((String) path(
                        alice.document("mutation($id: ID!) { claimTask(taskId: $id) { assignee } }")
                                .variable("id", taskId)
                                .executeSync(),
                        "claimTask.assignee"))
                .isEqualTo("alice");
        Object completed = alice.document("mutation($id: ID!) { completeTask(taskId: $id,"
                        + " variables: [{key: \"approved\", value: \"true\", valueType: BOOLEAN}]) { id } }")
                .variable("id", taskId)
                .executeSync()
                .field("completeTask")
                .getValue();
        assertThat(completed).as("the instance ended with the task").isNull();

        // history shows the way through the model and the outcome
        ClientGraphQlResponse history = alice.document(
                        "query($id: String!) { historicProcessInstances(processInstanceId: $id) {"
                                + " state businessKey activityInstances { activityId } variables { key value } } }")
                .variable("id", instanceId)
                .executeSync();
        assertThat((String) path(history, "historicProcessInstances[0].state")).isEqualTo("COMPLETED");
        assertThat((List<Map<String, Object>>) path(history, "historicProcessInstances[0].activityInstances"))
                .extracting(a -> a.get("activityId"))
                .contains("application-received", "documents-received", "review-application", "loan-approved")
                .doesNotContain("loan-rejected");
    }

    @Test
    void theClerkCannotWorkOnTasks() {
        HttpSyncGraphQlClient bob = client("bob", "bob");
        HttpSyncGraphQlClient alice = client("alice", "alice");
        String instanceId = path(
                bob.document("mutation { startProcessInstance(processDefinitionKey: \"loan-application\") { id } }")
                        .executeSync(),
                "startProcessInstance.id");
        bob.document("mutation($id: String!) { correlateMessage(messageName: \"documents-received\","
                        + " processInstanceId: $id) { resultType } }")
                .variable("id", instanceId)
                .executeSync();
        String taskId = path(
                alice.document("query($id: String!) { tasks(processInstanceId: $id) { id } }")
                        .variable("id", instanceId)
                        .executeSync(),
                "tasks[0].id");

        ClientGraphQlResponse response = bob.document("mutation($id: ID!) { completeTask(taskId: $id) { id } }")
                .variable("id", taskId)
                .executeSync();

        assertThat(response.getErrors())
                .singleElement()
                .satisfies(e -> assertThat(e.getMessage()).contains("does not exist or is not visible to you"));
    }

    @Test
    void unknownUsersAndWrongPasswordsAreRejectedWithHttp401() {
        // a failed login locks that account for a while, so this uses the admin user no other test needs
        for (String[] credentials : new String[][] {{"demo", "wrong"}, {"mallory", "x"}}) {
            int status = RestClient.create()
                    .post()
                    .uri(url())
                    .headers(h -> h.setBasicAuth(credentials[0], credentials[1]))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("query", "{ processDefinitions { key } }"))
                    .exchange((req, res) -> res.getStatusCode().value());
            assertThat(status).as(credentials[0]).isEqualTo(401);
        }
        int anonymous = RestClient.create()
                .post()
                .uri(url())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", "{ processDefinitions { key } }"))
                .exchange((req, res) -> res.getStatusCode().value());
        assertThat(anonymous).isEqualTo(401);
    }
}
