/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import io.github.kthoms.operaton.connector.mcp.server.McpProcessServer;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Authenticates every request to the MCP endpoint with the bearer tokens of the {@link McpProcessServer}
 * before the SDK transport sees it, and hands the caller to the transport as a request attribute. A request
 * without a valid token gets 401 with {@code WWW-Authenticate: Bearer} and never reaches the process engine.
 */
class McpAuthenticationFilter implements Filter {

    /** Request attribute that carries the authenticated client to the transport's context extractor. */
    static final String CLIENT_ATTRIBUTE = McpAuthenticationFilter.class.getName() + ".client";

    private static final byte[] UNAUTHENTICATED =
            "{\"error\":\"A valid bearer token is required\"}".getBytes(StandardCharsets.UTF_8);

    private final McpProcessServer server;

    McpAuthenticationFilter(McpProcessServer server) {
        this.server = server;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest http = (HttpServletRequest) request;
        String client = server.authenticate(http.getHeader("Authorization"));
        if (client == null) {
            HttpServletResponse out = (HttpServletResponse) response;
            out.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            out.setHeader("WWW-Authenticate", "Bearer");
            out.setContentType("application/json");
            out.getOutputStream().write(UNAUTHENTICATED);
            return;
        }
        request.setAttribute(CLIENT_ATTRIBUTE, client);
        chain.doFilter(request, response);
    }
}
