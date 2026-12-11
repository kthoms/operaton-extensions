/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.example;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A stand-in for the Telegram Bot API on a real HTTP port: it answers the methods the example uses in the documented
 * wire format, keeps the updates a test queues until a later {@code getUpdates} call confirms them with an offset (as
 * Telegram does) and records every request.
 */
final class StubBotApi {

    record Call(String method, String body) {}

    private static final Pattern OFFSET = Pattern.compile("\"offset\":(\\d+)");
    private static final Pattern UPDATE_ID = Pattern.compile("\"update_id\":(\\d+)");

    private final HttpServer server;
    private final List<Call> calls = new ArrayList<>();
    private final Map<String, Deque<String>> scripted = new HashMap<>();
    private final List<String> pending = new ArrayList<>();
    private final AtomicLong messageIds = new AtomicLong(1000);

    StubBotApi() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "stub-bot-api");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    synchronized void reset() {
        calls.clear();
        scripted.clear();
        pending.clear();
        messageIds.set(1000);
    }

    /** Queues an update for {@code getUpdates}. */
    synchronized void addUpdate(String json) {
        pending.add(json);
    }

    /** The next call of {@code method} is answered with HTTP {@code status} and {@code body}. */
    synchronized void failNext(String method, int status, String body) {
        scripted.computeIfAbsent(method, m -> new ArrayDeque<>()).add(status + ":" + body);
    }

    synchronized List<Call> calls(String method) {
        return calls.stream().filter(c -> c.method().equals(method)).toList();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String[] parts = exchange.getRequestURI().getPath().split("/");
        String method = parts.length > 2 ? parts[2] : "";
        int status = 200;
        String answer;
        synchronized (this) {
            calls.add(new Call(method, body));
            Deque<String> queue = scripted.get(method);
            String script = queue == null ? null : queue.poll();
            if (script != null) {
                status = Integer.parseInt(script.substring(0, script.indexOf(':')));
                answer = script.substring(script.indexOf(':') + 1);
            } else {
                answer = answer(method, body);
            }
        }
        byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private String answer(String method, String body) {
        return switch (method) {
            case "sendMessage", "editMessageText" ->
                "{\"ok\":true,\"result\":{\"message_id\":"
                        + messageIds.incrementAndGet()
                        + ",\"chat\":{\"id\":42,\"type\":\"private\"},\"date\":1700000000}}";
            case "getUpdates" -> getUpdates(body);
            case "deleteWebhook", "answerCallbackQuery" -> "{\"ok\":true,\"result\":true}";
            default -> "{\"ok\":false,\"error_code\":404,\"description\":\"Not Found\"}";
        };
    }

    private String getUpdates(String body) {
        Matcher offset = OFFSET.matcher(body);
        long confirmed = offset.find() ? Long.parseLong(offset.group(1)) : Long.MIN_VALUE;
        pending.removeIf(update -> {
            Matcher id = UPDATE_ID.matcher(update);
            return id.find() && Long.parseLong(id.group(1)) < confirmed;
        });
        if (pending.isEmpty()) {
            try {
                Thread.sleep(50); // a long poll that found nothing
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return "{\"ok\":true,\"result\":[" + String.join(",", pending) + "]}";
    }
}
