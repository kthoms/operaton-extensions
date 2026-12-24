/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The client against a real GraphQL server ({@link TestGraphqlServer}, graphql-java): what the
 * server does with the documents, variables and operation names the connector sends, and what its
 * answers look like for success, request errors, resolver errors with partial data, a non-null
 * violation and a mutation.
 */
class ServerTest {

    private static TestGraphqlServer server;
    private static GraphqlClient client;

    @BeforeAll
    static void start() {
        server = new TestGraphqlServer();
        client = new GraphqlClient("real", realConfig(TestGraphqlServer.TOKEN), duration -> {}, Clock.systemUTC());
    }

    @AfterAll
    static void stop() {
        client.close();
        server.close();
    }

    @BeforeEach
    void reset() {
        server.reset();
    }

    private static GraphqlEndpointConfig realConfig(String token) {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl(server.url());
        config.setAuthentication("bearer");
        config.setToken(token);
        config.validate("real");
        return config;
    }

    private static Map<String, Object> call(String query, Object... variables) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("query", query);
        if (variables.length > 0) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < variables.length; i += 2) {
                map.put((String) variables[i], variables[i + 1]);
            }
            parameters.put("variables", map);
        }
        return parameters;
    }

    private static Map<String, Object> withoutBpmnErrors(Map<String, Object> parameters) {
        parameters.put("bpmnErrorOn", List.of());
        return parameters;
    }

    @Test
    void aQueryWithVariablesReturnsTheDataTheServerComputed() {
        Map<String, Object> result =
                client.execute(call("query Find($id: ID!) { customer(id: $id) { id name tier } }", "id", "C-1"), true);

        assertThat(result.get("status")).isEqualTo(200);
        assertThat(result.get("hasErrors")).isEqualTo(false);
        assertThat(result.get("dataJson"))
                .isEqualTo("{\"customer\":{\"id\":\"C-1\",\"name\":\"Acme\",\"tier\":\"GOLD\"}}");
        assertThat(server.requests()).hasSize(1);
        assertThat(server.requests().get(0).authorization()).isEqualTo("Bearer " + TestGraphqlServer.TOKEN);
    }

    @Test
    void aVariableWithAHostileValueIsOneValueTheServerCoercesNotQuerySyntax() {
        String hostile =
                "C-1\") { id } } mutation { createAccount(input: {customerId: \"C-1\", plan: \"x\"}) { id } } #";
        Map<String, Object> result =
                client.execute(call("query Find($id: ID!) { customer(id: $id) { id name } }", "id", hostile), true);

        assertThat(((Map<?, ?>) result.get("data")).get("customer")).isNull();
        // the injected mutation did not run
        assertThat(server.accountsCreated()).isZero();
        assertThat(server.requests().get(0).body().get("query"))
                .isEqualTo("query Find($id: ID!) { customer(id: $id) { id name } }");
    }

    @Test
    void numberVariablesAreCoercedToTheDeclaredType() {
        Map<String, Object> result =
                client.execute(call("query($limit: Int) { customers(limit: $limit) { id } }", "limit", 2), true);

        assertThat(result.get("dataJson")).isEqualTo("{\"customers\":[{\"id\":\"C-1\"},{\"id\":\"C-2\"}]}");
    }

    @Test
    void theOperationNameSelectsOneOperationOfADocumentWithSeveral() {
        String document =
                "query First { customer(id: \"C-1\") { name } } query Second { customer(id: \"C-3\") { name } }";
        Map<String, Object> parameters = call(document);
        parameters.put("operationName", "Second");
        parameters.put("mappings", Map.of("name", "/customer/name"));

        Map<String, Object> result = client.execute(parameters, true);

        assertThat(((Map<?, ?>) result.get("mapped")).get("name")).isEqualTo("Initech");
        assertThat(server.requests().get(0).body().get("operationName")).isEqualTo("Second");
    }

    @Test
    void aDocumentWithSeveralOperationsAndNoOperationNameIsARequestError() {
        String document =
                "query First { customer(id: \"C-1\") { name } } query Second { customer(id: \"C-3\") { name } }";

        assertThatThrownBy(() -> client.execute(call(document), true)).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS");
            assertThat(e.getMessage()).contains("operation");
        });
        Map<String, Object> result = client.execute(withoutBpmnErrors(call(document)), true);
        assertThat(result.get("status")).isEqualTo(400);
        assertThat(result.get("data")).isNull();
    }

    @Test
    void aValidationErrorIsAnHttp400WithTheErrorList() {
        Map<String, Object> result =
                client.execute(withoutBpmnErrors(call("{ customer(id: \"C-1\") { nmae } }")), true);

        assertThat(result.get("status")).isEqualTo(400);
        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat(result.get("data")).isNull();
        assertThat((String) result.get("errorsJson")).contains("nmae").contains("\"locations\"");

        assertThatThrownBy(() -> client.execute(call("{ customer(id: \"C-1\") { nmae } }"), true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getMessage()).contains("nmae"));
    }

    @Test
    void aVariableOfTheWrongTypeIsARequestError() {
        Map<String, Object> result = client.execute(
                withoutBpmnErrors(call("query($limit: Int) { customers(limit: $limit) { id } }", "limit", "many")),
                true);

        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat(result.get("status")).isEqualTo(400);
    }

    @Test
    void aResolverErrorOnANullableFieldGivesPartialDataWithTheErrorAndItsPath() {
        Map<String, Object> parameters = withoutBpmnErrors(call("{ customers { id name email } }"));
        parameters.put("mappings", Map.of("secondEmail", "/customers/1/email", "first", "/customers/0"));

        Map<String, Object> result = client.execute(parameters, true);

        assertThat(result.get("status")).isEqualTo(200);
        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat((List<?>) ((Map<?, ?>) result.get("data")).get("customers")).hasSize(3);
        @SuppressWarnings("unchecked")
        Map<String, Object> mapped = (Map<String, Object>) result.get("mapped");
        assertThat(mapped.get("secondEmail")).isNull();
        assertThat(mapped.get("first")).isEqualTo(Map.of("id", "C-1", "name", "Acme", "email", "ops@acme.example"));
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) ((List<?>) result.get("errors")).get(0);
        assertThat((String) error.get("message")).contains("mail service unavailable");
        assertThat(error.get("path")).isEqualTo(List.of("customers", 1L, "email"));
    }

    @Test
    void partialDataBecomesABpmnErrorByDefault() {
        assertThatThrownBy(() -> client.execute(call("{ customers { id email } }"), true))
                .isInstanceOfSatisfying(BpmnError.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS");
                    assertThat(e.getMessage())
                            .startsWith("1 GraphQL error(s); first: ")
                            .contains("mail service unavailable")
                            .doesNotContain("\"path\"");
                });
    }

    @Test
    void aNonNullViolationNullsTheNearestNullableParentAndReportsTheError() {
        Map<String, Object> result =
                client.execute(withoutBpmnErrors(call("{ customer(id: \"C-1\") { name secret } }")), true);

        assertThat(result.get("dataJson")).isEqualTo("{\"customer\":null}");
        assertThat(result.get("hasErrors")).isEqualTo(true);
        assertThat((String) result.get("errorsJson")).contains("secret is not readable");
    }

    @Test
    void aMutationChangesTheRemoteSystemExactlyOnce() {
        Map<String, Object> parameters = call(
                "mutation Create($input: AccountInput!) { createAccount(input: $input) { id status plan } }",
                "input",
                Map.of("customerId", "C-1", "plan", "PRO"));
        parameters.put("operationName", "Create");
        parameters.put("resultPointer", "/createAccount/id");

        Map<String, Object> result = client.execute(parameters, true);

        assertThat(result.get("result")).isEqualTo("A-1");
        assertThat(result.get("dataJson"))
                .isEqualTo("{\"createAccount\":{\"id\":\"A-1\",\"status\":\"ACTIVE\",\"plan\":\"PRO\"}}");
        assertThat(server.accountsCreated()).isEqualTo(1);
        assertThat(client.execute(call("{ accountCount }"), true).get("dataJson"))
                .isEqualTo("{\"accountCount\":1}");
    }

    @Test
    void aFailingMutationWithANonNullResultHasNullDataAndTheServersError() {
        Map<String, Object> parameters = call(
                "mutation($input: AccountInput!) { createAccount(input: $input) { id } }",
                "input",
                Map.of("customerId", "C-404", "plan", "PRO"));

        assertThatThrownBy(() -> client.execute(parameters, true)).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("GRAPHQL_ERRORS");
            assertThat(e.getMessage()).contains("unknown customer C-404").doesNotContain("\"path\"");
        });
        assertThat(server.accountsCreated()).isZero();

        Map<String, Object> result = client.execute(withoutBpmnErrors(parameters), true);
        assertThat(result.get("data")).isNull();
        assertThat(result.get("status")).isEqualTo(200);
    }

    @Test
    void aWrongTokenIsAnHttp401AndNeverABpmnError() {
        try (GraphqlClient wrong =
                new GraphqlClient("wrong", realConfig("not-the-token"), duration -> {}, Clock.systemUTC())) {
            // the server's 401 body even carries an error list: the status decides
            assertThatThrownBy(() -> wrong.execute(call("{ accountCount }"), true))
                    .isInstanceOfSatisfying(
                            GraphqlApiException.class,
                            e -> assertThat(e.getHttpStatus()).isEqualTo(401));
        }
    }
}
