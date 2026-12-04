/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiPlugin;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * HTTP Basic authentication against the engine's identity service ({@code IdentityService.checkPassword}).
 * A request without or with wrong credentials is answered with 401 and never reaches GraphQL. Use TLS:
 * Basic sends the password with every request.
 */
final class BasicAuthenticationFilter extends OncePerRequestFilter {

    static final String USER_ATTRIBUTE = BasicAuthenticationFilter.class.getName() + ".USER";

    private final GraphQlApiPlugin plugin;
    private final String realm;

    BasicAuthenticationFilter(GraphQlApiPlugin plugin, String realm) {
        this.plugin = plugin;
        this.realm = realm;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            challenge(response);
            return;
        }
        String[] credentials = decode(header.substring(6).trim());
        if (credentials == null
                || credentials[0].isEmpty()
                || !plugin.engine().getIdentityService().checkPassword(credentials[0], credentials[1])) {
            challenge(response);
            return;
        }
        request.setAttribute(USER_ATTRIBUTE, AuthenticatedUser.forUser(plugin.engine(), credentials[0]));
        chain.doFilter(request, response);
    }

    private static String[] decode(String token) {
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(token), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null; // not Base64: treated as missing credentials, answered with the 401 challenge
        }
        int colon = decoded.indexOf(':');
        return colon < 0 ? null : new String[] {decoded.substring(0, colon), decoded.substring(colon + 1)};
    }

    private void challenge(HttpServletResponse response) throws IOException {
        response.setHeader("WWW-Authenticate", "Basic realm=\"" + realm + "\", charset=\"UTF-8\"");
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
    }
}
