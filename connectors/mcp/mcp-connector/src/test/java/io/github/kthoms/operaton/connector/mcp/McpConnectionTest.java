/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The connection settings and the service's resolution rules, as tables over every rule. */
class McpConnectionTest {

    private static McpConnection connection(Consumer<McpConnection> customizer) {
        McpConnection connection = new McpConnection();
        connection.setUrl("https://tools.example.com/mcp");
        customizer.accept(connection);
        return connection;
    }

    @Test
    void validationRulesOneByOne() {
        assertInvalid("url is required", c -> c.setUrl(" "));
        assertInvalid("absolute http(s) URL", c -> c.setUrl("ftp://tools.example.com/mcp"));
        assertInvalid("absolute http(s) URL", c -> c.setUrl("/mcp"));
        assertInvalid("must not contain user info", c -> c.setUrl("https://u:p@tools.example.com/mcp"));
        assertInvalid("must not have a fragment", c -> c.setUrl("https://tools.example.com/mcp#x"));
        assertInvalid("either bearer-token or api-key", c -> {
            c.setBearerToken("a");
            c.setApiKey("b");
        });
        assertInvalid("api-key-header must not be blank", c -> {
            c.setApiKey("b");
            c.setApiKeyHeader(" ");
        });
        assertInvalid("connect-timeout must be a positive duration", c -> c.setConnectTimeout(Duration.ZERO));
        assertInvalid("request-timeout must be a positive duration", c -> c.setRequestTimeout(Duration.ofSeconds(-1)));
        assertInvalid("cannot be overridden", c -> c.getHeaders().put("Authorization", "x"));
        assertInvalid("cannot be overridden", c -> c.getHeaders().put("Mcp-Session-Id", "x"));
        assertInvalid("a header name is blank", c -> c.getHeaders().put(" ", "x"));
        assertInvalid("credentials would be sent over plain http", c -> {
            c.setUrl("http://tools.example.com/mcp");
            c.setBearerToken("a");
        });
        assertInvalid("credentials would be sent over plain http", c -> {
            c.setUrl("http://tools.example.com/mcp");
            c.getHeaders().put("X-Key", "v");
        });
    }

    private static void assertInvalid(String message, Consumer<McpConnection> customizer) {
        assertThatThrownBy(() -> connection(customizer).validate("t"))
                .isInstanceOf(McpException.class)
                .hasMessageContaining("MCP connection 't': ")
                .hasMessageContaining(message);
    }

    @Test
    void plainHttpIsAllowedForLoopbackAndWhenExplicitlyTrusted() {
        connection(c -> {
                    c.setUrl("http://localhost:8080/mcp");
                    c.setBearerToken("a");
                })
                .validate("local");
        connection(c -> {
                    c.setUrl("http://127.0.0.1:8080/mcp");
                    c.setApiKey("a");
                })
                .validate("loopback");
        connection(c -> {
                    c.setUrl("http://tools.internal/mcp");
                    c.setBearerToken("a");
                    c.setAllowInsecureHttp(true);
                })
                .validate("trusted");
        connection(c -> c.setUrl("http://tools.example.com/mcp")).validate("no credentials, nothing to protect");
    }

    @Test
    void theUrlIsSplitIntoBaseUriAndEndpoint() {
        McpConnection withPath = connection(c -> c.setUrl("https://tools.example.com:8443/api/mcp?tenant=a"));
        assertThat(withPath.baseUri()).isEqualTo("https://tools.example.com:8443");
        assertThat(withPath.endpoint()).isEqualTo("/api/mcp?tenant=a");

        McpConnection streamable = connection(c -> c.setUrl("https://tools.example.com"));
        assertThat(streamable.endpoint()).isEqualTo("/mcp");

        McpConnection sse = connection(c -> {
            c.setUrl("https://tools.example.com/");
            c.setTransport(McpConnection.Transport.SSE);
        });
        assertThat(sse.endpoint()).isEqualTo("/sse");
    }

    @Test
    void theTransportNamesAreParsedLeniently() {
        assertThat(McpConnection.Transport.parse("streamable-http")).isEqualTo(McpConnection.Transport.STREAMABLE_HTTP);
        assertThat(McpConnection.Transport.parse("STREAMABLE_HTTP")).isEqualTo(McpConnection.Transport.STREAMABLE_HTTP);
        assertThat(McpConnection.Transport.parse(" SSE ")).isEqualTo(McpConnection.Transport.SSE);
        assertThatThrownBy(() -> McpConnection.Transport.parse("websocket"))
                .isInstanceOf(McpException.class)
                .hasMessageContaining("streamable-http or sse");
    }

    @Test
    void toStringNeverShowsCredentials() {
        McpConnection connection = connection(c -> {
            c.setBearerToken("super-secret");
            c.getHeaders().put("X-Key", "also-secret");
        });
        assertThat(connection.toString()).doesNotContain("super-secret").doesNotContain("also-secret");
        assertThat(connection.toString()).contains("credentials=configured");
    }

    @Test
    void redactReplacesEveryCredentialOfTheConnection() {
        McpConnection connection = connection(c -> {
            c.setBearerToken("tok-123");
            c.getHeaders().put("X-Key", "key-456");
        });
        assertThat(McpService.redact("bad tok-123 and key-456 and tok-123", connection))
                .isEqualTo("bad [redacted] and [redacted] and [redacted]");
    }

    @Test
    void theServiceRejectsInvalidPluginSettingsAtStartup() {
        assertThatThrownBy(() -> new McpService(Map.of(), List.of(" "), Duration.ofSeconds(1), 10))
                .hasMessageContaining("blank entry");
        assertThatThrownBy(() ->
                        new McpService(Map.of(), List.of("https://a.example.com/x?y=1"), Duration.ofSeconds(1), 10))
                .hasMessageContaining("must not have a query");
        assertThatThrownBy(() -> new McpService(Map.of(), List.of(), Duration.ZERO, 10))
                .hasMessageContaining("default-request-timeout");
        assertThatThrownBy(() -> new McpService(Map.of(), List.of(), Duration.ofSeconds(1), 0))
                .hasMessageContaining("max-result-chars");
        assertThatThrownBy(() -> {
                    java.util.LinkedHashMap<String, McpConnection> connections = new java.util.LinkedHashMap<>();
                    connections.put("broken", new McpConnection());
                    new McpService(connections, List.of(), Duration.ofSeconds(1), 10);
                })
                .hasMessageContaining("MCP connection 'broken': url is required");
    }

    @Test
    void allowedUrlsMatchOriginAndPathPrefixOnly() {
        McpService service = new McpService(
                Map.of(),
                List.of("https://tools.example.com/agents", "http://localhost:9000"),
                Duration.ofSeconds(1),
                10);
        assertThat(service.resolve(null, "https://tools.example.com/agents/mcp", null)
                        .connection()
                        .getUrl())
                .isEqualTo("https://tools.example.com/agents/mcp");
        assertThat(service.resolve(null, "http://localhost:9000/mcp", null).name())
                .isNull();
        for (String refused : List.of(
                "https://tools.example.com/other/mcp",
                "https://tools.example.com/agentsX/mcp",
                "https://tools.example.com/agents/../secret/mcp",
                "https://evil.example.com/agents/mcp",
                "http://tools.example.com/agents/mcp",
                "http://localhost:9001/mcp")) {
            assertThatThrownBy(() -> service.resolve(null, refused, null))
                    .as(refused)
                    .isInstanceOf(McpException.class)
                    .hasMessageContaining("not covered by allowed-urls");
        }
    }

    @Test
    void withoutAllowedUrlsEveryUrlCallIsRefused() {
        McpService service = new McpService(Map.of(), List.of(), Duration.ofSeconds(1), 10);
        assertThatThrownBy(() -> service.resolve(null, "https://tools.example.com/mcp", null))
                .hasMessageContaining("no allowed-urls are configured");
    }

    @Test
    void encodedOrAmbiguousPathsOfAUrlInputAreRefusedAndTheNormalizedPathIsTheSentOne() {
        McpService service =
                new McpService(Map.of(), List.of("https://tools.example.com/agents"), Duration.ofSeconds(1), 10);
        for (String refused : List.of(
                "https://tools.example.com/agents/%2e%2e/secret/mcp",
                "https://tools.example.com/agents/%2E%2E/secret/mcp",
                "https://tools.example.com/agents/.%2e/secret/mcp",
                "https://tools.example.com/agents%2f..%2fsecret/mcp",
                "https://tools.example.com/agents/a%2Fb/mcp",
                "https://tools.example.com/agents/a%5cb/mcp",
                "https://tools.example.com/agents/..;/secret/mcp",
                "https://tools.example.com/agents;x=1/mcp")) {
            assertThatThrownBy(() -> service.resolve(null, refused, null))
                    .as(refused)
                    .isInstanceOf(McpException.class)
                    .hasMessageContaining("must not contain an encoded dot, slash or backslash");
        }
        // a literal dot segment that stays below the prefix is allowed and sent resolved
        assertThat(service.resolve(null, "https://tools.example.com/agents/x/../mcp", null)
                        .connection()
                        .getUrl())
                .isEqualTo("https://tools.example.com/agents/mcp");
        assertThatThrownBy(() -> service.resolve(null, "https://tools.example.com/agents/../x/mcp", null))
                .hasMessageContaining("not covered by allowed-urls");
    }

    @Test
    void headersOfAProcessObeyThePlainHttpRuleOfCredentials() {
        McpService service = new McpService(
                Map.of(), List.of("http://tools.internal", "http://localhost:9000"), Duration.ofSeconds(1), 10);
        McpService.Target remote = service.resolve(null, "http://tools.internal/mcp", null);
        McpService.requireSecureForHeaders(remote, Map.of());
        assertThatThrownBy(() -> McpService.requireSecureForHeaders(remote, Map.of("X-Key", "v")))
                .isInstanceOf(McpException.class)
                .hasMessageContaining("input headers: credentials would be sent over plain http");
        McpService.requireSecureForHeaders(
                service.resolve(null, "http://localhost:9000/mcp", null), Map.of("X-Key", "v"));
    }

    @Test
    void theQueryOfTheUrlIsNeverShownAndIsRedacted() {
        McpConnection connection = connection(c -> c.setUrl("https://tools.example.com/mcp?apikey=topsecret#frag"));
        assertThat(connection.displayUrl()).isEqualTo("https://tools.example.com/mcp");
        assertThat(connection.toString()).doesNotContain("topsecret");
        assertThat(McpService.redact("GET /mcp?apikey=topsecret failed", connection))
                .isEqualTo("GET /mcp?[redacted] failed");
        assertThat(new McpConnection().displayUrl()).isEqualTo("(no url)");
    }

    @Test
    void aCauseChainIsCopiedWithRedactedMessagesAndTheSameStackTrace() {
        McpConnection connection = connection(c -> c.setBearerToken("tok-123"));
        RuntimeException root = new IllegalStateException("echoed tok-123");
        RuntimeException top = new RuntimeException("wrapped tok-123", root);

        Throwable copy = McpService.sanitize(top, connection);

        assertThat(copy.getMessage()).isEqualTo("java.lang.RuntimeException: wrapped [redacted]");
        assertThat(copy.getCause().getMessage()).isEqualTo("java.lang.IllegalStateException: echoed [redacted]");
        assertThat(copy.getStackTrace()).isEqualTo(top.getStackTrace());
    }

    @Test
    void aServerTextIsRedactedAndCutToTheLengthOfAnErrorMessage() {
        McpConnection connection = connection(c -> c.setBearerToken("tok-123"));
        String text = McpService.redactAndCut("tok-123 " + "x".repeat(500), connection);
        assertThat(text).startsWith("[redacted] xxx").hasSize(203).endsWith("...");
    }
}
