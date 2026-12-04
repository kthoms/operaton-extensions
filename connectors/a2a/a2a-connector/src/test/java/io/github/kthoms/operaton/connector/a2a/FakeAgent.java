/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A remote A2A 1.0 agent for tests (JSON-RPC binding): serves an Agent Card written after the spec's
 * sample and answers JSON-RPC calls from queues of canned result or error bodies per method. An
 * unexpected call (empty queue) answers HTTP 500, so it fails the test.
 */
final class FakeAgent implements AutoCloseable {

    static final ObjectMapper JSON = new ObjectMapper();

    record Recorded(String method, Map<String, List<String>> headers, JsonNode body) {
        String header(String name) {
            return headers.entrySet().stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(name))
                    .findFirst()
                    .map(e -> e.getValue().get(0))
                    .orElse(null);
        }
    }

    private final HttpServer server;

    private record Reply(int status, String body) {}

    private final Map<String, Deque<Reply>> replies = new ConcurrentHashMap<>();
    private final List<Recorded> calls = new CopyOnWriteArrayList<>();
    private final List<Recorded> cardRequests = new CopyOnWriteArrayList<>();
    private volatile String cardOverride;

    FakeAgent() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/.well-known/agent-card.json", this::card);
        server.createContext("/rpc", this::rpc);
        server.start();
    }

    /** Answers the Agent Card request with a card whose JSON-RPC interface is {@code rpcUrl}. */
    void cardWithEndpoint(String rpcUrl) {
        cardOverride = "{\"name\":\"Moved\",\"description\":\"d\",\"version\":\"1\",\"supportedInterfaces\":"
                + "[{\"url\":\"" + rpcUrl + "\",\"protocolBinding\":\"JSONRPC\",\"protocolVersion\":\"1.0\"}],"
                + "\"capabilities\":{},\"defaultInputModes\":[],\"defaultOutputModes\":[],\"skills\":[]}";
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<Recorded> calls() {
        return List.copyOf(calls);
    }

    List<Recorded> cardRequests() {
        return List.copyOf(cardRequests);
    }

    void reset() {
        replies.clear();
        calls.clear();
        cardRequests.clear();
        cardOverride = null;
    }

    void cardOverride(String json) {
        cardOverride = json;
    }

    /** Queues a JSON-RPC {@code result} object (as JSON text) for the next call of {@code method}. */
    void result(String method, String resultJson) {
        queue(method, "{\"jsonrpc\":\"2.0\",\"id\":\"x\",\"result\":" + resultJson + "}");
    }

    void error(String method, int code, String message, String reason) {
        queue(
                method,
                "{\"jsonrpc\":\"2.0\",\"id\":\"x\",\"error\":{\"code\":" + code + ",\"message\":\"" + message
                        + "\",\"data\":[{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\",\"reason\":\"" + reason
                        + "\",\"domain\":\"a2a-protocol.org\"}]}}");
    }

    private void queue(String method, String body) {
        queue(method, 200, body);
    }

    private void queue(String method, int status, String body) {
        replies.computeIfAbsent(method, k -> new ArrayDeque<>()).add(new Reply(status, body));
    }

    /** Queues a raw HTTP answer (status and body as they are) for the next call of {@code method}. */
    void httpReply(String method, int status, String body) {
        queue(method, status, body);
    }

    static String task(String id, String state, String statusText, String artifactText) {
        String status = "{\"state\":\"TASK_STATE_" + state + "\""
                + (statusText == null
                        ? ""
                        : ",\"message\":{\"messageId\":\"m\",\"role\":\"ROLE_AGENT\",\"parts\":[{\"text\":\""
                                + statusText + "\"}]}")
                + "}";
        String artifacts = artifactText == null
                ? ""
                : ",\"artifacts\":[{\"artifactId\":\"a1\",\"name\":\"answer\",\"parts\":[{\"text\":\"" + artifactText
                        + "\",\"mediaType\":\"text/plain\"}]}]";
        return "{\"id\":\"" + id + "\",\"contextId\":\"ctx-1\",\"status\":" + status + artifacts + "}";
    }

    private void card(HttpExchange exchange) throws IOException {
        cardRequests.add(new Recorded("card", exchange.getRequestHeaders(), null));
        String body = cardOverride != null
                ? cardOverride
                : "{\"name\":\"Research Agent\",\"description\":\"Researches things\","
                        + "\"supportedInterfaces\":[{\"url\":\"" + baseUrl() + "/rpc\",\"protocolBinding\":\"JSONRPC\","
                        + "\"protocolVersion\":\"1.0\"}],\"version\":\"1.0.0\","
                        + "\"capabilities\":{\"streaming\":false,\"pushNotifications\":false},"
                        + "\"defaultInputModes\":[\"text/plain\"],\"defaultOutputModes\":[\"text/plain\"],"
                        + "\"skills\":[{\"id\":\"research\",\"name\":\"Research\",\"description\":\"d\",\"tags\":[\"t\"]}]}";
        write(exchange, 200, body);
    }

    private void rpc(HttpExchange exchange) throws IOException {
        JsonNode body = JSON.readTree(exchange.getRequestBody());
        String method = body.get("method").asText();
        calls.add(new Recorded(method, exchange.getRequestHeaders(), body));
        Deque<Reply> queue = replies.get(method);
        Reply reply = queue == null ? null : queue.poll();
        if (reply == null) {
            write(exchange, 500, "unexpected call " + method);
            return;
        }
        write(exchange, reply.status(), reply.body());
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
