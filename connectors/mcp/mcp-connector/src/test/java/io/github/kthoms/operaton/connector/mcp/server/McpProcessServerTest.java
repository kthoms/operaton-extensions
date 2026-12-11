/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mcp.McpException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Authentication of bearer tokens and the engine requirements of the inbound side. */
class McpProcessServerTest {

    private static McpServerConfig config(List<String> tokens, boolean anonymous) {
        McpServerConfig config = new McpServerConfig();
        config.setName("Demo");
        config.setBearerTokens(tokens);
        config.setAllowAnonymous(anonymous);
        if (anonymous) {
            config.setAllowedOrigins(List.of("http://localhost:*"));
        }
        McpServerConfig.Tool tool = new McpServerConfig.Tool();
        tool.setProcessDefinitionKey("order");
        tool.setDescription("Places an order");
        config.getTools().put("place_order", tool);
        return config;
    }

    private static ProcessEngine engine(String name, String history) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory(history);
        return configuration.buildProcessEngine();
    }

    @Test
    void eachTokenIsAClientByItsDigestNotItsPosition() {
        ProcessEngine engine = engine("mcp-auth", "full");
        try {
            McpProcessServer both = new McpProcessServer(engine, config(List.of("first", "second"), false));
            String first = both.authenticate("Bearer first");
            String second = both.authenticate("Bearer second");
            assertThat(first).matches("client-[0-9a-f]{12}");
            assertThat(second).matches("client-[0-9a-f]{12}").isNotEqualTo(first);
            assertThat(both.authenticate("bearer second")).isEqualTo(second);
            assertThat(both.authenticate("Bearer   second  ")).isEqualTo(second);
            for (String refused : new String[] {
                null, "", "Bearer", "Bearer ", "Bearer third", "Basic first", "first", "Bearer firstsecond"
            }) {
                assertThat(both.authenticate(refused))
                        .as(String.valueOf(refused))
                        .isNull();
            }
            // revoking the first token must not hand its clients identity to the second
            McpProcessServer revoked = new McpProcessServer(engine, config(List.of("second"), false));
            assertThat(revoked.authenticate("Bearer second")).isEqualTo(second);
            assertThat(revoked.authenticate("Bearer first")).isNull();
            // reordering changes nothing either
            McpProcessServer reordered = new McpProcessServer(engine, config(List.of("second", "first"), false));
            assertThat(reordered.authenticate("Bearer first")).isEqualTo(first);
        } finally {
            engine.close();
        }
    }

    @Test
    void namedClientsKeepTheirNameAndTheirToolRestrictions() {
        ProcessEngine engine = engine("mcp-clients", "full");
        try {
            McpServerConfig config = config(List.of(), false);
            config.setBearerTokens(List.of("bare"));
            McpServerConfig.Client assistant = new McpServerConfig.Client();
            assistant.setToken("assistant-token");
            assistant.setTools(List.of("place_order"));
            McpServerConfig.Client admin = new McpServerConfig.Client();
            admin.setToken("admin-token");
            config.getClients().put("assistant", assistant);
            config.getClients().put("admin", admin);
            McpProcessServer server = new McpProcessServer(engine, config);

            assertThat(server.authenticate("Bearer assistant-token")).isEqualTo("assistant");
            assertThat(server.authenticate("Bearer admin-token")).isEqualTo("admin");
            String bare = server.authenticate("Bearer bare");
            assertThat(bare).startsWith("client-");

            assertThat(server.mayCall("assistant", "place_order")).isTrue();
            assertThat(server.mayCall("assistant", McpProcessServer.STATUS_TOOL))
                    .isFalse();
            assertThat(server.mayCall("admin", "place_order")).isTrue();
            assertThat(server.mayCall(bare, McpProcessServer.STATUS_TOOL)).isTrue();
            assertThat(server.mayCall("someone-else", "place_order")).isFalse();
        } finally {
            engine.close();
        }
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotChangeWhatTheServerUses() {
        ProcessEngine engine = engine("mcp-snapshot", "full");
        try {
            McpServerConfig config = config(List.of("good"), false);
            McpServerConfig.Client assistant = new McpServerConfig.Client();
            assistant.setToken("assistant-token");
            assistant.setTools(List.of("place_order"));
            config.getClients().put("assistant", assistant);
            McpProcessServer server = new McpProcessServer(engine, config);

            config.setBearerTokens(List.of("evil"));
            config.getClients().get("assistant").setTools(List.of());
            config.getClients().get("assistant").setToken("evil-client");
            config.setAllowAnonymous(true);

            assertThat(server.authenticate("Bearer evil")).isNull();
            assertThat(server.authenticate("Bearer evil-client")).isNull();
            assertThat(server.authenticate("Bearer good")).startsWith("client-");
            assertThat(server.authenticate("Bearer assistant-token")).isEqualTo("assistant");
            assertThat(server.mayCall("assistant", McpProcessServer.STATUS_TOOL))
                    .isFalse();
        } finally {
            engine.close();
        }
    }

    @Test
    void anonymousServersKnowOnlyOneClient() {
        ProcessEngine engine = engine("mcp-anon", "full");
        try {
            McpProcessServer server = new McpProcessServer(engine, config(List.of(), true));
            assertThat(server.authenticate(null)).isEqualTo("anonymous");
            assertThat(server.authenticate("Bearer whatever")).isEqualTo("anonymous");
        } finally {
            engine.close();
        }
    }

    @Test
    void theHistoryMustReachTheVariables() {
        for (String level : new String[] {"none", "activity"}) {
            ProcessEngine engine = engine("mcp-history-" + level, level);
            try {
                assertThatThrownBy(() -> new McpProcessServer(engine, config(List.of("t"), false)))
                        .isInstanceOf(McpException.class)
                        .hasMessageContaining("history level is '" + level + "', it must be audit or full");
            } finally {
                engine.close();
            }
        }
        ProcessEngine audit = engine("mcp-history-audit", "audit");
        try {
            new McpProcessServer(audit, config(List.of("t"), false));
        } finally {
            audit.close();
        }
    }

    @Test
    void anInvalidConfigurationIsRejectedBeforeAnythingElse() {
        ProcessEngine engine = engine("mcp-invalid-config", "full");
        try {
            assertThatThrownBy(() -> new McpProcessServer(engine, config(List.of(), false)))
                    .hasMessageContaining("configure bearer-tokens");
        } finally {
            engine.close();
        }
    }

    @Test
    void twoTokensWithTheSameClientIdFailLoudly() {
        McpProcessServer.requireDistinctClients(List.of("client-aaaaaaaaaaaa", "client-bbbbbbbbbbbb", "assistant"));
        assertThatThrownBy(() -> McpProcessServer.requireDistinctClients(
                        List.of("client-aaaaaaaaaaaa", "assistant", "client-aaaaaaaaaaaa")))
                .isInstanceOf(McpException.class)
                .hasMessageContaining("share the client id 'client-aaaaaaaaaaaa'");
    }
}
