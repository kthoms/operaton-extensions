/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;

/**
 * A real HTTP(S) server that speaks the OpenAI embeddings API with a deterministic embedding model: a
 * text becomes the normalized word-hash histogram of its words (256 dimensions), so texts that share words
 * are close and texts that share none are orthogonal. Stands in for the embedding provider, which a test
 * cannot call with real credentials.
 */
public final class FakeEmbeddingsServer implements AutoCloseable {

    public static final int DIMENSIONS = 256;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern WORD = Pattern.compile("[a-z0-9]+");

    private final HttpServer server;
    private final boolean tls;
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> apiKeys = new CopyOnWriteArrayList<>();
    private final List<Integer> batchSizes = new CopyOnWriteArrayList<>();
    private volatile int failStatus;
    private volatile String failBody = "";
    private volatile boolean dropOneVector;
    private volatile int vectorSize = DIMENSIONS;

    /** Plain HTTP on a free port of the loopback interface. */
    public FakeEmbeddingsServer() {
        this(null, false);
    }

    /** HTTPS with the given context; with {@code needClientAuth} a client certificate is required. */
    public FakeEmbeddingsServer(SSLContext sslContext, boolean needClientAuth) {
        try {
            InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
            if (sslContext == null) {
                server = HttpServer.create(address, 0);
                tls = false;
            } else {
                HttpsServer https = HttpsServer.create(address, 0);
                https.setHttpsConfigurator(new HttpsConfigurator(sslContext) {
                    @Override
                    public void configure(HttpsParameters params) {
                        javax.net.ssl.SSLParameters ssl = getSSLContext().getDefaultSSLParameters();
                        ssl.setNeedClientAuth(needClientAuth);
                        params.setSSLParameters(ssl);
                    }
                });
                server = https;
                tls = true;
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the fake embeddings server", e);
        }
        server.createContext("/v1/embeddings", this::handle);
        server.start();
    }

    public String baseUrl() {
        return (tls ? "https" : "http") + "://localhost:" + server.getAddress().getPort() + "/v1";
    }

    /** The Authorization headers of the requests so far. */
    public List<String> authorizations() {
        return new ArrayList<>(authorizations);
    }

    /** The {@code api-key} headers (the Azure OpenAI way to authenticate) of the requests so far, "" if none. */
    public List<String> apiKeys() {
        return new ArrayList<>(apiKeys);
    }

    /** The number of inputs of each request so far. */
    public List<Integer> batchSizes() {
        return new ArrayList<>(batchSizes);
    }

    public void reset() {
        authorizations.clear();
        apiKeys.clear();
        batchSizes.clear();
        failStatus = 0;
        dropOneVector = false;
        vectorSize = DIMENSIONS;
    }

    /** Answers every request with this status and body (the body echoes what a provider might). */
    public void failWith(int status, String body) {
        failStatus = status;
        failBody = body;
    }

    /** Answers with one vector fewer than there are inputs. */
    public void dropOneVector() {
        dropOneVector = true;
    }

    /** Answers with vectors of another size. */
    public void vectorSize(int size) {
        vectorSize = size;
    }

    /** The embedding of a text, as the server computes it. */
    public static float[] embed(String text, int size) {
        float[] vector = new float[size];
        Matcher words = WORD.matcher(text.toLowerCase(Locale.ROOT));
        boolean any = false;
        while (words.find()) {
            vector[Math.floorMod(words.group().hashCode(), size)] += 1f;
            any = true;
        }
        if (!any) {
            vector[0] = 1f;
        }
        double norm = 0;
        for (float v : vector) {
            norm += v * v;
        }
        norm = Math.sqrt(norm);
        for (int i = 0; i < size; i++) {
            vector[i] /= (float) norm;
        }
        return vector;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            authorizations.add(authorization == null ? "" : authorization);
            String apiKey = exchange.getRequestHeaders().getFirst("api-key");
            apiKeys.add(apiKey == null ? "" : apiKey);
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (failStatus != 0) {
                reply(exchange, failStatus, failBody);
                return;
            }
            JsonNode request = JSON.readTree(requestBody);
            List<String> inputs = new ArrayList<>();
            JsonNode input = request.get("input");
            if (input.isArray()) {
                input.forEach(node -> inputs.add(node.asText()));
            } else {
                inputs.add(input.asText());
            }
            batchSizes.add(inputs.size());
            ObjectNode response = JSON.createObjectNode();
            response.put("object", "list");
            response.put("model", request.path("model").asText());
            ArrayNode data = response.putArray("data");
            int count = dropOneVector ? inputs.size() - 1 : inputs.size();
            int tokens = 0;
            for (int i = 0; i < count; i++) {
                ObjectNode item = data.addObject();
                item.put("object", "embedding");
                item.put("index", i);
                ArrayNode vector = item.putArray("embedding");
                for (float v : embed(inputs.get(i), vectorSize)) {
                    vector.add(v);
                }
                tokens += inputs.get(i).split("\\s+").length;
            }
            ObjectNode usage = response.putObject("usage");
            usage.put("prompt_tokens", tokens);
            usage.put("total_tokens", tokens);
            reply(exchange, 200, JSON.writeValueAsString(response));
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
