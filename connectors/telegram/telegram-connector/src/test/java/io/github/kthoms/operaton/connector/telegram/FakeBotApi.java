/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.telegram.internal.Json;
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
import java.util.function.Predicate;

/**
 * A real HTTP server that speaks the Bot API's wire format (https://core.telegram.org/bots/api): every method answers
 * the documented shape, {@code getUpdates} holds the updates a test queued and confirms them with the {@code offset} as
 * Telegram does, and a test can script an answer for the next call of a method. It records every request.
 */
public final class FakeBotApi implements AutoCloseable {

    /** One request the server received. */
    public record Call(String method, String token, String contentType, byte[] body) {
        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        public Map<String, Object> json() {
            return Json.readObject(text());
        }
    }

    private record Scripted(int status, String body, long delayMillis) {}

    private final HttpServer server;
    private final List<Call> calls = new ArrayList<>();
    private final Map<String, Deque<Scripted>> scripted = new HashMap<>();
    private final List<Map<String, Object>> pending = new ArrayList<>();
    private final AtomicLong messageIds = new AtomicLong(100);

    public FakeBotApi() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-bot-api");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Scripts the answer of the next call of {@code method}; later calls answer normally again. */
    public synchronized void script(String method, int status, String body) {
        script(method, status, body, 0);
    }

    public synchronized void script(String method, int status, String body, long delayMillis) {
        scripted.computeIfAbsent(method, m -> new ArrayDeque<>()).add(new Scripted(status, body, delayMillis));
    }

    /** Queues an update for {@code getUpdates}. */
    public synchronized void addUpdate(String json) {
        pending.add(Json.readObject(json));
    }

    public synchronized List<Call> calls(String method) {
        return calls.stream().filter(c -> c.method().equals(method)).toList();
    }

    public synchronized List<Call> calls() {
        return List.copyOf(calls);
    }

    public synchronized void reset() {
        calls.clear();
        scripted.clear();
        pending.clear();
        messageIds.set(100);
    }

    /** How many queued updates Telegram would still deliver (not confirmed by an offset yet). */
    public synchronized int unconfirmedUpdates() {
        return pending.size();
    }

    public synchronized long countWhere(String method, Predicate<Call> predicate) {
        return calls.stream()
                .filter(c -> c.method().equals(method))
                .filter(predicate)
                .count();
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        String[] parts = exchange.getRequestURI().getPath().split("/");
        // /bot<token>/<method>
        String token = parts.length > 1 && parts[1].startsWith("bot") ? parts[1].substring(3) : "";
        String method = parts.length > 2 ? parts[2] : "";
        Call call = new Call(method, token, exchange.getRequestHeaders().getFirst("Content-Type"), body);
        Scripted script;
        synchronized (this) {
            calls.add(call);
            Deque<Scripted> queue = scripted.get(method);
            script = queue == null ? null : queue.poll();
        }
        int status = 200;
        String answer;
        if (script != null) {
            sleep(script.delayMillis());
            status = script.status();
            answer = script.body();
        } else {
            answer = answer(method, call);
        }
        byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep(long millis) {
        if (millis > 0) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private String answer(String method, Call call) {
        switch (method) {
            case "sendMessage":
            case "editMessageText":
                return ok(message(chatId(call), null));
            case "sendDocument":
                return ok(message(chatId(call), "\"document\":{\"file_id\":\"BQACdoc\",\"file_name\":\"x\"}"));
            case "sendPhoto":
                return ok(
                        message(
                                chatId(call),
                                "\"photo\":[{\"file_id\":\"AgACsmall\",\"width\":90,\"height\":90},{\"file_id\":\"AgAClarge\",\"width\":800,\"height\":800}]"));
            case "getUpdates":
                return getUpdates(call);
            case "deleteMessage":
            case "answerCallbackQuery":
            case "deleteWebhook":
            case "setWebhook":
                return "{\"ok\":true,\"result\":true}";
            default:
                return "{\"ok\":false,\"error_code\":404,\"description\":\"Not Found\"}";
        }
    }

    private static String ok(String result) {
        return "{\"ok\":true,\"result\":" + result + "}";
    }

    private String message(long chatId, String extra) {
        return "{\"message_id\":" + messageIds.incrementAndGet() + ",\"chat\":{\"id\":" + chatId
                + ",\"type\":\"private\"},\"date\":1700000000" + (extra == null ? "" : "," + extra) + "}";
    }

    private static long chatId(Call call) {
        if (call.contentType() != null && call.contentType().startsWith("application/json")) {
            Object chat = call.json().get("chat_id");
            if (chat instanceof Number number) {
                return number.longValue();
            }
        }
        return 42;
    }

    private String getUpdates(Call call) {
        Map<String, Object> request = call.json();
        long offset = request.get("offset") instanceof Number n ? n.longValue() : Long.MIN_VALUE;
        List<Object> deliver = new ArrayList<>();
        synchronized (this) {
            // an offset confirms (and so removes) every update before it, as Telegram does
            pending.removeIf(u -> ((Number) u.get("update_id")).longValue() < offset);
            int limit = request.get("limit") instanceof Number n ? n.intValue() : 100;
            for (Map<String, Object> update : pending) {
                if (deliver.size() < limit) {
                    deliver.add(update);
                }
            }
        }
        if (deliver.isEmpty()) {
            sleep(30); // a long poll that found nothing
        }
        return ok(Json.write(deliver));
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
