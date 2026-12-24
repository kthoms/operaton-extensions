/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A real GraphQL server (graphql-java, MIT, test scope only) behind the JDK's {@link HttpServer}:
 * it parses, validates and executes the documents the connector sends, so the tests establish what
 * a production GraphQL server does with the request and what its answers look like: variables
 * coercion, {@code operationName}, validation errors (HTTP 400), resolver errors with partial data
 * (HTTP 200) and a non-null violation. It answers HTTP 401 without the bearer token {@link #TOKEN}.
 * The schema is a small customer onboarding backend.
 */
final class TestGraphqlServer implements AutoCloseable {

    /** The throwaway bearer token of the test server. */
    static final String TOKEN = "test-server-token";

    private static final String SDL = """
            type Query {
              customer(id: ID!): Customer
              customers(limit: Int): [Customer!]!
              accountCount: Int!
            }
            type Mutation {
              createAccount(input: AccountInput!): Account!
            }
            input AccountInput { customerId: ID!, plan: String! }
            type Customer {
              id: ID!
              name: String!
              email: String
              tier: String
              secret: String!
            }
            type Account { id: ID!, customerId: ID!, plan: String!, status: String! }
            """;

    /** One request the server received. */
    record Received(String authorization, Map<String, Object> body) {}

    private final HttpServer server;
    private final GraphQL graphQL;
    private final AtomicInteger accounts = new AtomicInteger();
    private final List<Received> requests = new CopyOnWriteArrayList<>();

    TestGraphqlServer() {
        RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
                .type(
                        "Query",
                        type -> type.dataFetcher("customer", env -> customer(env.getArgument("id")))
                                .dataFetcher("customers", env -> {
                                    int limit = env.getArgumentOrDefault("limit", 10);
                                    List<Map<String, Object>> list = new ArrayList<>();
                                    for (String id : List.of("C-1", "C-2", "C-3")) {
                                        list.add(customer(id));
                                    }
                                    return list.subList(0, Math.min(limit, list.size()));
                                })
                                .dataFetcher("accountCount", env -> accounts.get()))
                .type(
                        "Customer",
                        type -> type.dataFetcher("email", env -> {
                                    Map<String, Object> customer = env.getSource();
                                    if ("C-2".equals(customer.get("id"))) {
                                        // a resolver error on a nullable field: partial data with errors, HTTP 200
                                        throw new IllegalStateException("mail service unavailable");
                                    }
                                    return customer.get("email");
                                })
                                .dataFetcher("secret", env -> {
                                    throw new IllegalStateException("secret is not readable");
                                }))
                .type(
                        "Mutation",
                        type -> type.dataFetcher("createAccount", env -> {
                            Map<String, Object> input = env.getArgument("input");
                            if (customer((String) input.get("customerId")) == null) {
                                throw new IllegalArgumentException("unknown customer " + input.get("customerId"));
                            }
                            int id = accounts.incrementAndGet();
                            Map<String, Object> account = new LinkedHashMap<>();
                            account.put("id", "A-" + id);
                            account.put("customerId", input.get("customerId"));
                            account.put("plan", input.get("plan"));
                            account.put("status", "ACTIVE");
                            return account;
                        }))
                .build();
        this.graphQL = GraphQL.newGraphQL(
                        new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(SDL), wiring))
                .build();
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the test GraphQL server", e);
        }
        server.createContext("/graphql", this::handle);
        server.start();
    }

    private static Map<String, Object> customer(String id) {
        return switch (id) {
            case "C-1" ->
                new LinkedHashMap<>(Map.of("id", "C-1", "name", "Acme", "email", "ops@acme.example", "tier", "GOLD"));
            case "C-2" -> new LinkedHashMap<>(Map.of("id", "C-2", "name", "Globex", "email", "x", "tier", "SILVER"));
            case "C-3" -> new LinkedHashMap<>(Map.of("id", "C-3", "name", "Initech", "email", "y", "tier", "BRONZE"));
            default -> null;
        };
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] request = exchange.getRequestBody().readAllBytes();
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            if (!("Bearer " + TOKEN).equals(authorization)) {
                respond(exchange, 401, "{\"errors\":[{\"message\":\"unauthorized\"}]}");
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                respond(exchange, 405, "{\"errors\":[{\"message\":\"POST only\"}]}");
                return;
            }
            Map<String, Object> body = Json.readObject(new String(request, StandardCharsets.UTF_8));
            requests.add(new Received(authorization, body));
            @SuppressWarnings("unchecked")
            Map<String, Object> variables = (Map<String, Object>) body.get("variables");
            ExecutionResult result = graphQL.execute(ExecutionInput.newExecutionInput()
                    .query((String) body.get("query"))
                    .operationName((String) body.get("operationName"))
                    .variables(variables == null ? Map.of() : variables)
                    .build());
            Map<String, Object> specification = result.toSpecification();
            // GraphQL over HTTP: an answer without 'data' is a request error, HTTP 400
            int status = specification.containsKey("data") ? 200 : 400;
            respond(exchange, status, Json.write(specification));
        }
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/graphql-response+json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/graphql";
    }

    /** The accounts the {@code createAccount} mutation created: what the effect on the remote system is. */
    int accountsCreated() {
        return accounts.get();
    }

    /** The requests received so far. */
    List<Received> requests() {
        return List.copyOf(requests);
    }

    void reset() {
        accounts.set(0);
        requests.clear();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
