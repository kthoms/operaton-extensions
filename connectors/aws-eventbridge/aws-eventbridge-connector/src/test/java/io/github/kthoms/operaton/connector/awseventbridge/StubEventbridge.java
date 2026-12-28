/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A local HTTP server that speaks the PutEvents wire protocol of EventBridge (AWS JSON 1.1, header X-Amz-Target
 * {@code AWSEvents.PutEvents}) and answers from a script, so the answers LocalStack never gives (failed entries,
 * throttling, an unreadable body, a huge body) can be tested over a real HTTP connection with the real SDK client. The
 * wire format is the one of https://docs.aws.amazon.com/eventbridge/latest/APIReference/API_PutEvents.html.
 */
public final class StubEventbridge implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** One scripted answer. */
    public record Reply(int status, String errorType, String body) {}

    private final HttpServer server;
    private final Queue<Reply> script = new ArrayDeque<>();
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private final AtomicInteger calls = new AtomicInteger();

    public StubEventbridge() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    public String endpoint() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    /** Settings that point at this stub with throwaway credentials. */
    public AwsEventbridgeConfig config() {
        AwsEventbridgeConfig config = new AwsEventbridgeConfig();
        config.setEndpoint(endpoint());
        config.setRegion("us-east-1");
        config.setAccessKey("stub-access");
        config.setSecretKey("stub-secret");
        return config;
    }

    /** Queues an answer for the next call. */
    public synchronized StubEventbridge reply(Reply reply) {
        script.add(reply);
        return this;
    }

    /** An answer with the given entries: {@code "id"} for an accepted entry, {@code "!Code"} for a failed one. */
    public StubEventbridge entries(String... entries) {
        StringBuilder body = new StringBuilder("{\"FailedEntryCount\":");
        long failed =
                java.util.Arrays.stream(entries).filter(e -> e.startsWith("!")).count();
        body.append(failed).append(",\"Entries\":[");
        for (int i = 0; i < entries.length; i++) {
            if (i > 0) {
                body.append(',');
            }
            body.append(
                    entries[i].startsWith("!")
                            ? "{\"ErrorCode\":\"" + entries[i].substring(1) + "\",\"ErrorMessage\":\"stub says no\"}"
                            : "{\"EventId\":\"" + entries[i] + "\"}");
        }
        return reply(new Reply(200, null, body.append("]}").toString()));
    }

    /** The decoded request bodies, in the order of the calls. */
    public List<JsonNode> requests() {
        return requests;
    }

    public int calls() {
        return calls.get();
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] request = exchange.getRequestBody().readAllBytes();
        calls.incrementAndGet();
        requests.add(JSON.readTree(request));
        Reply reply;
        synchronized (this) {
            reply = script.poll();
        }
        if (reply == null) {
            reply = new Reply(500, "InternalFailure", "{\"message\":\"nothing scripted\"}");
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/x-amz-json-1.1");
        exchange.getResponseHeaders().add("x-amzn-RequestId", "stub-request-1");
        if (reply.errorType() != null) {
            exchange.getResponseHeaders().add("X-Amzn-ErrorType", reply.errorType());
        }
        exchange.sendResponseHeaders(reply.status(), body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
