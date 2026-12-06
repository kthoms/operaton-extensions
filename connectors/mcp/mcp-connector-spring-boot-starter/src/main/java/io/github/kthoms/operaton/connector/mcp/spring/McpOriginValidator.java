/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.spring;

import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.server.transport.HeaderAccessor;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * The Origin and Host check of the MCP endpoint (DNS-rebinding protection, which the MCP specification requires
 * of a Streamable HTTP server). With {@code allowed-origins} or {@code allowed-hosts} configured the SDK's
 * validator applies them. With neither, a request is accepted only without an {@code Origin} header (every
 * non-browser client) or with an {@code Origin} whose host and port are those of the {@code Host} header, so a page
 * from another site that rebinds to this server is refused.
 */
final class McpOriginValidator implements ServerHttpHeaderValidator {

    private final ServerHttpHeaderValidator origins;
    private final ServerHttpHeaderValidator hosts;

    private McpOriginValidator(ServerHttpHeaderValidator origins, ServerHttpHeaderValidator hosts) {
        this.origins = origins;
        this.hosts = hosts;
    }

    /**
     * The Origin rule is always applied: the listed origins when there are any, else the server's own host (the
     * SDK validator alone would refuse every origin when only hosts are listed). The Host rule is added when hosts
     * are listed.
     */
    static ServerHttpHeaderValidator of(List<String> allowedOrigins, List<String> allowedHosts) {
        ServerHttpHeaderValidator origin = allowedOrigins.isEmpty()
                ? McpOriginValidator::validateOwnHost
                : DefaultServerTransportSecurityValidator.builder()
                        .allowedOrigins(allowedOrigins)
                        .build();
        ServerHttpHeaderValidator host = allowedHosts.isEmpty()
                ? ServerHttpHeaderValidator.NOOP
                : withoutOrigin(DefaultServerTransportSecurityValidator.builder()
                        .allowedHosts(allowedHosts)
                        .build());
        return new McpOriginValidator(origin, host);
    }

    /** The SDK validator checks both headers; this view hides the Origin so that only the Host is judged. */
    private static ServerHttpHeaderValidator withoutOrigin(ServerHttpHeaderValidator hostValidator) {
        return headers -> hostValidator.validate(new HeaderAccessor() {
            @Override
            public List<String> getHeader(String name) {
                return name.equalsIgnoreCase("Origin") ? List.of() : headers.getHeader(name);
            }

            @Override
            public List<String> getHeaderNames() {
                return headers.getHeaderNames();
            }
        });
    }

    @Override
    public void validate(HeaderAccessor headers) throws ServerTransportSecurityException {
        origins.validate(headers);
        hosts.validate(headers);
    }

    private static void validateOwnHost(HeaderAccessor headers) throws ServerTransportSecurityException {
        List<String> origins = headers.getHeader("Origin");
        if (origins == null || origins.isEmpty()) {
            return;
        }
        if (origins.size() > 1) {
            throw new ServerTransportSecurityException(403, "Invalid Origin header");
        }
        List<String> hosts = headers.getHeader("Host");
        if (hosts == null || hosts.size() != 1 || hosts.get(0).isBlank()) {
            throw new ServerTransportSecurityException(403, "Invalid Origin header");
        }
        URI origin;
        try {
            origin = URI.create(origins.get(0));
        } catch (IllegalArgumentException e) {
            throw new ServerTransportSecurityException(403, "Invalid Origin header");
        }
        if (origin.getHost() == null) {
            throw new ServerTransportSecurityException(403, "Invalid Origin header");
        }
        String originAuthority = origin.getPort() < 0 ? origin.getHost() : origin.getHost() + ":" + origin.getPort();
        String host = hosts.get(0).trim();
        // the Host header carries the port the client used; an Origin without a port means the scheme's default
        boolean same = originAuthority.equalsIgnoreCase(host)
                || (origin.getPort() < 0
                        && host.toLowerCase(Locale.ROOT)
                                .startsWith(origin.getHost().toLowerCase(Locale.ROOT) + ":")
                        && host.endsWith(":" + defaultPort(origin.getScheme())));
        if (!same) {
            throw new ServerTransportSecurityException(403, "Invalid Origin header");
        }
    }

    private static String defaultPort(String scheme) {
        return "https".equalsIgnoreCase(scheme) ? "443" : "80";
    }
}
