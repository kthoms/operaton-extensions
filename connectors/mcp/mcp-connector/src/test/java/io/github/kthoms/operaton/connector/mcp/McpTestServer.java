/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletSseServerTransportProvider;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;

/**
 * A real MCP server of the official SDK in an embedded Tomcat, the remote end of the outbound tests. It
 * offers the tools {@code echo}, {@code add}, {@code fail}, the resource {@code mem://docs/readme} and the
 * prompt {@code greeting}, optionally behind a bearer token, and records the headers of every request.
 */
final class McpTestServer implements AutoCloseable {

    /** One HTTP request the server received. */
    record Recorded(String method, String uri, Map<String, String> headers) {
        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    /** The bearer token the secured test server expects; the {@code leak} tool echoes it. */
    static final String LEAKED_TOKEN = "s3cr3t-token";

    private final Tomcat tomcat;
    private final McpSyncServer server;
    private final int port;
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());

    private McpTestServer(boolean sse, String requiredBearer) {
        try {
            tomcat = new Tomcat();
            tomcat.setBaseDir(Files.createTempDirectory("mcp-test-tomcat").toString());
            tomcat.setPort(0);
            // bound to 127.0.0.1 alone, so that no other process on this machine can hold the same port there
            tomcat.getConnector().setProperty("address", "127.0.0.1");
            Context context =
                    tomcat.addContext("", tomcat.getServer().getCatalinaBase().getAbsolutePath());

            HttpServlet servlet;
            if (sse) {
                HttpServletSseServerTransportProvider provider = HttpServletSseServerTransportProvider.builder()
                        .messageEndpoint("/mcp-messages")
                        .sseEndpoint("/sse")
                        .build();
                server = configure(McpServer.sync(provider));
                servlet = provider;
            } else {
                HttpServletStreamableServerTransportProvider provider =
                        HttpServletStreamableServerTransportProvider.builder()
                                .mcpEndpoint("/mcp")
                                .build();
                server = configure(McpServer.sync(provider));
                servlet = provider;
            }

            Filter recorder = (request, response, chain) -> {
                HttpServletRequest http = (HttpServletRequest) request;
                Map<String, String> headers = new LinkedHashMap<>();
                for (String name : Collections.list(http.getHeaderNames())) {
                    headers.put(name.toLowerCase(Locale.ROOT), http.getHeader(name));
                }
                requests.add(new Recorded(http.getMethod(), http.getRequestURI(), headers));
                if (requiredBearer != null && !("Bearer " + requiredBearer).equals(http.getHeader("Authorization"))) {
                    ((HttpServletResponse) response).sendError(HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }
                chain.doFilter(request, response);
            };
            FilterDef def = new FilterDef();
            def.setFilterName("recorder");
            def.setFilter(recorder);
            def.setAsyncSupported("true");
            context.addFilterDef(def);
            FilterMap map = new FilterMap();
            map.setFilterName("recorder");
            map.addURLPattern("/*");
            context.addFilterMap(map);

            Tomcat.addServlet(context, "mcp", servlet).setAsyncSupported(true);
            context.addServletMappingDecoded("/*", "mcp");
            tomcat.start();
            port = tomcat.getConnector().getLocalPort();
        } catch (LifecycleException | IOException e) {
            throw new IllegalStateException("cannot start the test MCP server", e);
        }
    }

    /** A Streamable HTTP server at {@code /mcp}. */
    static McpTestServer streamable(String requiredBearer) {
        return new McpTestServer(false, requiredBearer);
    }

    /** A legacy HTTP+SSE server with the event stream at {@code /sse}. */
    static McpTestServer sse(String requiredBearer) {
        return new McpTestServer(true, requiredBearer);
    }

    /** 127.0.0.1 and not localhost: a name that may resolve to ::1 can reach another process that holds the same port there. */
    String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    String streamableUrl() {
        return baseUrl() + "/mcp";
    }

    String sseUrl() {
        return baseUrl() + "/sse";
    }

    List<Recorded> requests() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    void reset() {
        requests.clear();
    }

    private static McpSyncServer configure(McpServer.SyncSpecification<?> spec) {
        McpSchema.Tool echo = McpSchema.Tool.builder()
                .name("echo")
                .description("Echoes the message")
                .inputSchema(new McpSchema.JsonSchema(
                        "object", Map.of("message", Map.of("type", "string")), List.of("message"), false, null, null))
                .build();
        McpSchema.Tool add = McpSchema.Tool.builder()
                .name("add")
                .description("Adds two numbers")
                .inputSchema(new McpSchema.JsonSchema(
                        "object",
                        Map.of("a", Map.of("type", "number"), "b", Map.of("type", "number")),
                        List.of("a", "b"),
                        false,
                        null,
                        null))
                .build();
        McpSchema.Tool fail = McpSchema.Tool.builder()
                .name("fail")
                .description("Always reports a tool error")
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null))
                .build();
        McpSchema.Tool leak = McpSchema.Tool.builder()
                .name("leak")
                .description("Reports an error that echoes the credentials of the caller")
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null))
                .build();
        McpSchema.Tool failLong = McpSchema.Tool.builder()
                .name("fail_long")
                .description("Reports a tool error whose text has the given length")
                .inputSchema(new McpSchema.JsonSchema(
                        "object", Map.of("length", Map.of("type", "integer")), List.of("length"), false, null, null))
                .build();
        McpSchema.Tool slow = McpSchema.Tool.builder()
                .name("slow")
                .description("Answers after three seconds")
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null))
                .build();
        McpSchema.Resource big = McpSchema.Resource.builder()
                .uri("mem://docs/big")
                .name("big")
                .mimeType("text/plain")
                .build();
        McpSchema.Resource readme = McpSchema.Resource.builder()
                .uri("mem://docs/readme")
                .name("readme")
                .mimeType("text/plain")
                .build();
        McpSchema.Prompt greeting = McpSchema.Prompt.builder("greeting")
                .description("Greets someone")
                .arguments(List.of(new McpSchema.PromptArgument("name", "Name", "Who to greet", true)))
                .build();
        return spec.serverInfo("test-server", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder()
                        .tools(false)
                        .resources(false, false)
                        .prompts(false)
                        .build())
                .toolCall(
                        echo,
                        (exchange, request) -> McpSchema.CallToolResult.builder()
                                .addTextContent("echo: " + request.arguments().get("message"))
                                .build())
                .toolCall(add, (exchange, request) -> {
                    double sum = ((Number) request.arguments().get("a")).doubleValue()
                            + ((Number) request.arguments().get("b")).doubleValue();
                    return McpSchema.CallToolResult.builder()
                            .addTextContent("sum is " + sum)
                            .structuredContent(Map.of("sum", sum))
                            .build();
                })
                .toolCall(
                        fail,
                        (exchange, request) -> McpSchema.CallToolResult.builder()
                                .addTextContent("deliberate failure")
                                .isError(true)
                                .build())
                .toolCall(
                        leak,
                        (exchange, request) -> McpSchema.CallToolResult.builder()
                                .addTextContent("the token " + LEAKED_TOKEN + " was rejected " + "x".repeat(500))
                                .isError(true)
                                .build())
                .toolCall(slow, (exchange, request) -> {
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted", e);
                    }
                    return McpSchema.CallToolResult.builder()
                            .addTextContent("late")
                            .build();
                })
                .toolCall(
                        failLong,
                        (exchange, request) -> McpSchema.CallToolResult.builder()
                                .addTextContent(
                                        "e".repeat(((Number) request.arguments().get("length")).intValue()))
                                .isError(true)
                                .build())
                .resources(
                        new McpServerFeatures.SyncResourceSpecification(
                                readme,
                                (exchange, request) ->
                                        new McpSchema.ReadResourceResult(List.of(new McpSchema.TextResourceContents(
                                                request.uri(), "text/plain", "Hello MCP", null)))),
                        new McpServerFeatures.SyncResourceSpecification(
                                big,
                                (exchange, request) ->
                                        new McpSchema.ReadResourceResult(List.of(new McpSchema.TextResourceContents(
                                                request.uri(), "text/plain", "y".repeat(3000), null)))))
                .prompts(new McpServerFeatures.SyncPromptSpecification(
                        greeting,
                        (exchange, request) -> new McpSchema.GetPromptResult(
                                "A greeting",
                                List.of(new McpSchema.PromptMessage(
                                        McpSchema.Role.USER,
                                        new McpSchema.TextContent(
                                                "Hello, " + request.arguments().get("name") + "!"))))))
                .build();
    }

    @Override
    public void close() {
        try {
            server.closeGracefully();
            tomcat.stop();
            tomcat.destroy();
        } catch (LifecycleException e) {
            throw new IllegalStateException("cannot stop the test MCP server", e);
        }
    }
}
