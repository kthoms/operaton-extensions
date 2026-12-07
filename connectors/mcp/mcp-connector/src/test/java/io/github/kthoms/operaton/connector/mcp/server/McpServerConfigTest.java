/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.server;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mcp.McpException;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Every rule of the inbound configuration, one case each. */
class McpServerConfigTest {

    private static McpServerConfig valid() {
        McpServerConfig config = new McpServerConfig();
        config.setName("Demo");
        config.setBearerTokens(List.of("tok"));
        McpServerConfig.Tool tool = new McpServerConfig.Tool();
        tool.setProcessDefinitionKey("order");
        tool.setDescription("Places an order");
        McpServerConfig.Input input = new McpServerConfig.Input();
        input.setDescription("The item");
        tool.getInputs().put("item", input);
        config.getTools().put("place_order", tool);
        return config;
    }

    private static McpServerConfig.Client client(String token) {
        McpServerConfig.Client client = new McpServerConfig.Client();
        client.setToken(token);
        return client;
    }

    private static McpServerConfig.Tool tool(McpServerConfig config) {
        return config.getTools().get("place_order");
    }

    private static void assertInvalid(String message, Consumer<McpServerConfig> customizer) {
        McpServerConfig config = valid();
        customizer.accept(config);
        assertThatThrownBy(config::validate)
                .isInstanceOf(McpException.class)
                .hasMessageStartingWith("MCP server: ")
                .hasMessageContaining(message);
    }

    @Test
    void aCompleteConfigurationIsValid() {
        assertThatCode(valid()::validate).doesNotThrowAnyException();
        McpServerConfig anonymous = valid();
        anonymous.setBearerTokens(List.of());
        anonymous.setAllowAnonymous(true);
        anonymous.setAllowedOrigins(List.of("http://localhost:*"));
        assertThatCode(anonymous::validate).doesNotThrowAnyException();
    }

    @Test
    void everyInvalidSettingIsNamed() {
        assertInvalid("name is required", c -> c.setName(" "));
        assertInvalid("version must not be blank", c -> c.setVersion(""));
        assertInvalid("configure at least one tool", c -> c.getTools().clear());
        assertInvalid("a bearer token is blank", c -> c.setBearerTokens(List.of("a", " ")));
        assertInvalid("configure bearer-tokens or clients, or set allow-anonymous", c -> c.setBearerTokens(List.of()));
        assertInvalid("contradicts the configured bearer-tokens/clients", c -> c.setAllowAnonymous(true));
        assertInvalid("an anonymous server needs allowed-origins or allowed-hosts", c -> {
            c.setBearerTokens(List.of());
            c.setAllowAnonymous(true);
        });
        assertInvalid("an allowed origin is blank", c -> c.setAllowedOrigins(List.of(" ")));
        assertInvalid("an allowed host is blank", c -> c.setAllowedHosts(List.of("")));
        assertInvalid("leading or trailing whitespace", c -> c.setBearerTokens(List.of("x ")));
        assertInvalid("leading or trailing whitespace", c -> c.setBearerTokens(List.of(" x")));
        assertInvalid(
                "the token has leading or trailing whitespace",
                c -> c.getClients().put("agent", client("t\n")));
        assertInvalid("a bearer token is listed twice", c -> c.setBearerTokens(List.of("a", "a")));
        assertInvalid("blocking-timeout must not exceed", c -> c.setBlockingTimeout(Duration.ofMinutes(2)));
        assertInvalid("the name must consist of 1 to 64", c -> c.getClients().put("bad name", client("x")));
        assertInvalid("reserved for generated client ids", c -> c.getClients().put("anonymous", client("x")));
        assertInvalid("reserved for generated client ids", c -> c.getClients().put("client-abc", client("x")));
        assertInvalid("token is required", c -> c.getClients().put("agent", client(" ")));
        assertInvalid("also used by another client", c -> {
            c.getClients().put("one", client("same"));
            c.getClients().put("two", client("same"));
        });
        assertInvalid("also used by another client", c -> c.getClients().put("agent", client("tok")));
        assertInvalid("which is not a tool of this server", c -> {
            McpServerConfig.Client agent = client("agent-token");
            agent.setTools(List.of("no_such_tool"));
            c.getClients().put("agent", agent);
        });
        assertInvalid("blocking-timeout must not be negative", c -> c.setBlockingTimeout(Duration.ofMillis(-1)));
        assertInvalid("poll-interval must be positive", c -> c.setPollInterval(Duration.ZERO));
        assertInvalid("the name must consist of 1 to 128", c -> c.getTools().put("bad name", tool(c)));
        assertInvalid(
                "taken by the built-in status tool", c -> c.getTools().put("get_process_instance_status", tool(c)));
        assertInvalid("process-definition-key is required", c -> tool(c).setProcessDefinitionKey(null));
        assertInvalid("description is required", c -> tool(c).setDescription(" "));
        assertInvalid("an output variable name is blank", c -> tool(c).setOutputVariables(List.of("ok", "")));
        assertInvalid(
                "type must be one of", c -> tool(c).getInputs().get("item").setType("date"));
        assertInvalid(
                "description is required", c -> tool(c).getInputs().get("item").setDescription(null));
        assertInvalid(
                "reserved for the server's own process variable",
                c -> tool(c).getInputs().put("mcpClient", new McpServerConfig.Input()));
        assertInvalid(
                "reserved for the server's own process variable",
                c -> tool(c).getInputs().put("mcpTool", new McpServerConfig.Input()));
    }

    @Test
    void namedClientsMayNameTheStatusToolAndConfiguredTools() {
        McpServerConfig config = valid();
        config.setBearerTokens(List.of());
        McpServerConfig.Client agent = client("agent-token");
        agent.setTools(List.of("place_order", McpProcessServer.STATUS_TOOL));
        config.getClients().put("agent", agent);
        assertThatCode(config::validate).doesNotThrowAnyException();
    }

    @Test
    void theStatusToolNameIsOnlyReservedWhileTheToolIsOn() {
        McpServerConfig config = valid();
        config.setStatusTool(false);
        config.getTools().put("get_process_instance_status", tool(config));
        assertThatCode(config::validate).doesNotThrowAnyException();
    }
}
