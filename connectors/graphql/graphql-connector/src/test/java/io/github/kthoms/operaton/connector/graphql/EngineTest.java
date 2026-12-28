/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The connector and the delegate from BPMN on the embedded engine, against a real GraphQL server
 * and WireMock: connector parameters from process variables, output mappings, the BPMN error and
 * its boundary event, results kept as process variables, and failures that reach the engine.
 */
class EngineTest extends AbstractEngineTest {

    @BeforeEach
    void deployProcesses() {
        deploy("graphql-test");
    }

    // --- the connector -----------------------------------------------------------------------------

    @Test
    void findCustomerMapsTheAnswerToProcessVariablesAndSendsTheVariablesAsJson() {
        ProcessInstance instance = start("graphql-find-customer", Map.of("customerId", "C-1"));

        assertThat(historic(instance, "httpStatus")).isEqualTo(200);
        assertThat(historic(instance, "customerName")).isEqualTo("Acme");
        assertThat(historic(instance, "customerTier")).isEqualTo("GOLD");
        assertThat(historic(instance, "resultName")).isEqualTo("Acme");
        assertThat(historic(instance, "hadErrors")).isEqualTo(false);
        assertThat(SERVER.requests()).hasSize(1);
        TestGraphqlServer.Received request = SERVER.requests().get(0);
        assertThat(request.authorization()).isEqualTo("Bearer " + TestGraphqlServer.TOKEN);
        assertThat(request.body().get("operationName")).isEqualTo("FindCustomer");
        assertThat(request.body().get("variables")).isEqualTo(Map.of("id", "C-1"));
    }

    @Test
    void aHostileCustomerIdStaysOneVariableValueAndTheMappingOfTheMissingCustomerFailsTheTask() {
        String hostile =
                "C-1\") { id } } mutation { createAccount(input: {customerId: \"C-1\", plan: \"x\"}) { id } } #";

        // the server finds no customer: data.customer is null, the mapping '/customer/name' does not resolve
        assertThatThrownBy(() -> start("graphql-find-customer", Map.of("customerId", hostile)))
                .hasStackTraceContaining("graphql: mapping 'name'")
                .hasStackTraceContaining("'/customer/name'");

        assertThat(SERVER.accountsCreated()).isZero();
        assertThat(SERVER.requests().get(0).body().get("variables")).isEqualTo(Map.of("id", hostile));
        assertThat(SERVER.requests().get(0).body().get("query").toString()).doesNotContain("createAccount");
    }

    @Test
    void aMutationCreatesTheAccountOnceAndTheProcessEndsAtCreated() {
        ProcessInstance instance = start("graphql-create-account", Map.of("customerId", "C-1"));

        assertThat(endedActivities(instance)).contains("end-created").doesNotContain("end-rejected");
        assertThat(historic(instance, "accountId")).isEqualTo("A-1");
        assertThat(historic(instance, "accountStatus")).isEqualTo("ACTIVE");
        assertThat(SERVER.accountsCreated()).isEqualTo(1);
    }

    @Test
    void graphqlErrorsAreCaughtByTheErrorBoundaryEventWithTheCodeAndTheErrorList() {
        ProcessInstance instance = start("graphql-create-account", Map.of("customerId", "C-404"));

        assertThat(endedActivities(instance)).contains("end-rejected").doesNotContain("end-created");
        assertThat(historic(instance, "errorCode")).isEqualTo("GRAPHQL_ERRORS");
        String errorList = historic(instance, "errorList").toString();
        assertThat(errorList).startsWith("1 GraphQL error(s); first: ").contains("unknown customer C-404");
        assertThat(historic(instance, "accountId")).isNull();
        assertThat(SERVER.accountsCreated()).isZero();
    }

    @Test
    void partialDataAndErrorsAreBothAvailableWhenBpmnErrorsAreSwitchedOff() {
        ProcessInstance instance = start("graphql-partial", Map.of());

        assertThat(historic(instance, "hadErrors")).isEqualTo(true);
        assertThat(historic(instance, "errorCount")).isEqualTo(1);
        assertThat(historic(instance, "firstError").toString()).contains("mail service unavailable");
        assertThat(historic(instance, "customerCount")).isEqualTo(3);
        assertThat(historic(instance, "firstEmail")).isEqualTo("ops@acme.example");
        assertThat(historic(instance, "secondEmail")).isNull();
    }

    @Test
    void aListedHttpFailureIsCaughtByTheErrorBoundaryEvent() {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql")).willReturn(aResponse().withStatus(404)));

        ProcessInstance instance = start("graphql-http-error", Map.of("bpmnErrorOn", "NOT_FOUND"));

        assertThat(endedActivities(instance)).contains("end-failed").doesNotContain("end-ok");
        assertThat(historic(instance, "errorCode")).isEqualTo("GRAPHQL_NOT_FOUND");
        assertThat(historic(instance, "errorMessage").toString()).contains("HTTP 404");
        WIREMOCK.verify(postRequestedFor(urlEqualTo("/graphql"))
                .withHeader("Authorization", equalTo("Bearer " + TestEndpoints.TOKEN))
                .withHeader("X-Tenant", equalTo("acme")));
    }

    @Test
    void anUnlistedHttpFailureFailsTheTaskLeavesNoInstanceAndTheMessageCarriesNoBody() {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(500).withBody("{\"trace\":\"TOP-SECRET-TRACE\"}")));

        assertThatThrownBy(() -> start("graphql-http-error", Map.of("bpmnErrorOn", List.of("NOT_FOUND"))))
                .hasStackTraceContaining("GraphQL endpoint 'shop' answered HTTP 500")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("TOP-SECRET-TRACE"));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void theDefaultEndpointServesCallsThatNameNoEndpointAndAnOkAnswerCompletesTheProcess() {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(200).withBody("{\"data\":{\"ping\":\"pong\"}}")));

        ProcessInstance instance = start("graphql-http-error", Map.of("bpmnErrorOn", "NOT_FOUND"));

        assertThat(endedActivities(instance)).contains("end-ok");
        assertThat(historic(instance, "pong")).isEqualTo("pong");
    }

    @Test
    void anUnknownParameterFailsTheTaskNamingIt() {
        assertThatThrownBy(() -> start("graphql-unknown-parameter", Map.of()))
                .hasStackTraceContaining("unknown parameter 'pointer'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // --- the delegate ------------------------------------------------------------------------------

    @Test
    void theDelegateWritesScalarsAndJsonTextsAsPrefixedVariablesAndLeavesStructuresOut() {
        ProcessInstance instance = start("graphql-delegate", Map.of("customerId", "C-1"));
        String id = instance.getId();

        assertThat(engine.getRuntimeService().getVariable(id, "custStatus")).isEqualTo(200);
        assertThat(engine.getRuntimeService().getVariable(id, "custHasErrors")).isEqualTo(false);
        assertThat(engine.getRuntimeService().getVariable(id, "custResult")).isEqualTo("GOLD");
        assertThat(engine.getRuntimeService().getVariable(id, "custResultJson")).isEqualTo("\"GOLD\"");
        assertThat(engine.getRuntimeService().getVariable(id, "custName")).isEqualTo("Acme");
        assertThat(engine.getRuntimeService().getVariable(id, "custCustomer"))
                .isEqualTo("{\"id\":\"C-1\",\"name\":\"Acme\",\"tier\":\"GOLD\"}");
        assertThat(engine.getRuntimeService().getVariable(id, "custDataJson"))
                .isEqualTo("{\"customer\":{\"id\":\"C-1\",\"name\":\"Acme\",\"tier\":\"GOLD\"}}");
        assertThat(engine.getRuntimeService().getVariable(id, "custErrorsJson")).isEqualTo("[]");
        // maps and lists are not stored as (Java-serialized) variables
        assertThat(engine.getRuntimeService().getVariables(id).keySet())
                .doesNotContain("custData", "custErrors", "custMapped", "custMappedJson", "custMappedjson");
        // the process continues: complete the user task
        Task task =
                engine.getTaskService().createTaskQuery().processInstanceId(id).singleResult();
        engine.getTaskService().complete(task.getId());
        assertThat(endedActivities(instance)).contains("end-de");
    }

    @Test
    void theDelegateReadsOnlyItsParametersAndLeavesOtherLocalVariablesAlone() {
        ProcessInstance instance = start("graphql-delegate-unrelated-locals", Map.of());

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "graphqlStatus"))
                .isEqualTo(200);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "graphqlResult"))
                .isNull();
    }

    @Test
    void aLocalVariableNamedLikeACredentialIsRefusedNamingTheVariableNeverItsValue() {
        assertThatThrownBy(() -> start("graphql-delegate-credential-local", Map.of()))
                .hasStackTraceContaining("parameter 'token' is not accepted")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("hunter2-must-never-be-echoed"));
        assertThat(SERVER.requests()).isEmpty();
    }

    // --- ERR-9: a confirmed mutation is never failed by reading its answer -----------------------------

    private static void stubPing(String body) {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(200).withBody(body)));
    }

    @Test
    void aMutationAnswerWhosePointerDoesNotResolveCompletesTheTaskAndLeavesThoseVariablesUnset() {
        stubPing("{\"data\":{\"ping\":\"pong\"}}");

        ProcessInstance instance = start("graphql-confirmed-delegate", Map.of());

        assertThat(endedActivities(instance)).contains("end-cd");
        assertThat(historic(instance, "graphqlStatus")).isEqualTo(200);
        assertThat(historic(instance, "graphqlOk")).isEqualTo("pong");
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("graphqlResult")
                        .count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("graphqlGone")
                        .count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("graphqlResultJson")
                        .count())
                .isZero();
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aMutationAnswerThatIsNotAGraphqlResponseCompletesTheTaskWithOnlyTheStatus() {
        stubPing("<html>gateway page</html>");

        ProcessInstance instance = start("graphql-confirmed-delegate", Map.of());

        assertThat(endedActivities(instance)).contains("end-cd");
        assertThat(historic(instance, "graphqlStatus")).isEqualTo(200);
        assertThat(historic(instance, "graphqlHasErrors")).isNull();
        assertThat(historic(instance, "graphqlDataJson")).isNull();
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
    }

    @Test
    void theConnectorCompletesTheTaskOfAConfirmedMutationWhosePointerDoesNotResolve() {
        stubPing("{\"data\":{\"ping\":\"pong\"}}");

        ProcessInstance instance = start("graphql-confirmed-connector", Map.of());

        assertThat(endedActivities(instance)).contains("end-cc");
        assertThat(historic(instance, "httpStatus")).isEqualTo(200);
    }

    @Test
    void aQueryWhosePointerDoesNotResolveStillFailsTheTask() {
        // a query (a retry is harmless): the unresolved mapping of a model mistake is loud
        assertThatThrownBy(() -> start("graphql-find-customer", Map.of("customerId", "C-404")))
                .hasStackTraceContaining("graphql: mapping 'name'");
    }

    @Test
    void aMutationFailureBeforeTheAnswerIsConfirmedStaysLoud() {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql")).willReturn(aResponse().withStatus(500)));

        assertThatThrownBy(() -> start("graphql-confirmed-delegate", Map.of()))
                .hasStackTraceContaining("answered HTTP 500");
    }

    // --- the string-variable-limit ---------------------------------------------------------------------

    private static void stubText(int length) {
        WIREMOCK.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"data\":{\"text\":\"" + "x".repeat(length) + "\"}}")));
    }

    private static boolean isJsonObjectValue(String instanceId, String variable) {
        TypedValue stored = engine.getRuntimeService().getVariableTyped(instanceId, variable);
        if (stored instanceof ObjectValue value) {
            assertThat(value.getSerializationDataFormat()).isEqualTo("application/json");
            return true;
        }
        assertThat(stored.getType().getName()).isEqualTo("string");
        return false;
    }

    @Test
    void aTextOfExactlyTheStringVariableLimitIsAStringOneCharacterMoreIsAJsonObjectValue() {
        // endpoint 'small' has a string-variable-limit of 40
        for (int length : new int[] {39, 40, 41, 100}) {
            stubText(length);
            ProcessInstance instance = start("graphql-long-delegate", Map.of("endpointName", "small"));
            String id = instance.getId();

            assertThat(isJsonObjectValue(id, "graphqlResult"))
                    .as("result of %d characters", length)
                    .isEqualTo(length > 40);
            assertThat(engine.getRuntimeService().getVariable(id, "graphqlResult"))
                    .isEqualTo("x".repeat(length));
            // the JSON text of the result has two quotes more
            assertThat(isJsonObjectValue(id, "graphqlResultJson"))
                    .as("resultJson of %d characters", length)
                    .isEqualTo(length + 2 > 40);
            assertThat(engine.getRuntimeService().getVariable(id, "graphqlResultJson"))
                    .isEqualTo("\"" + "x".repeat(length) + "\"");
            // {"text":"..."} has 10 characters more
            assertThat(isJsonObjectValue(id, "graphqlDataJson")).isTrue();
            assertThat(historic(instance, "graphqlResult")).isEqualTo("x".repeat(length));
        }
    }

    @Test
    void theDefaultLimitIs2000() {
        for (int length : new int[] {1990, 2000, 2001}) {
            stubText(length);
            ProcessInstance instance = start("graphql-long-delegate", Map.of("endpointName", "shop"));

            assertThat(isJsonObjectValue(instance.getId(), "graphqlResult"))
                    .as("result of %d characters", length)
                    .isEqualTo(length > 2000);
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "graphqlResult"))
                    .isEqualTo("x".repeat(length));
        }
    }

    @Test
    void theConnectorResultMappedWithSpinIsStoredAsAJsonVariable() {
        stubText(5000);

        ProcessInstance instance = start("graphql-long-spin", Map.of());

        Object stored = engine.getRuntimeService().getVariable(instance.getId(), "dataDocument");
        assertThat(stored).isInstanceOf(org.operaton.spin.json.SpinJsonNode.class);
        assertThat(stored.toString()).isEqualTo("{\"text\":\"" + "x".repeat(5000) + "\"}");
    }
}
