/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.kthoms.operaton.connector.a2a.A2aConnection;
import io.github.kthoms.operaton.connector.a2a.A2aPlugin;
import io.github.kthoms.operaton.connector.a2a.server.A2aServer;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class A2aStarterTest {

    private static final String PREFIX = "operaton.extensions.connector.a2a.";

    @Configuration
    @EnableWebMvc
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
            c.setJdbcUrl("jdbc:h2:mem:a2a-starter-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
            c.setJobExecutorActivate(false);
            c.setHistory("full");
            ProcessEngine engine = c.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("skill-auto.bpmn")
                    .deploy();
            return engine;
        }
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(EngineConfig.class)
            .withConfiguration(
                    AutoConfigurations.of(A2aConnectorAutoConfiguration.class, A2aServerAutoConfiguration.class));

    private WebApplicationContextRunner serverConfigured() {
        return runner.withPropertyValues(
                PREFIX + "server.enabled=true",
                PREFIX + "server.name=Test agent",
                PREFIX + "server.description=Echoes",
                PREFIX + "server.bearer-tokens=agent-secret",
                PREFIX + "server.skills.echo.process-definition-key=skill-auto",
                PREFIX + "server.skills.echo.description=Echo skill",
                PREFIX + "server.skills.echo.output-variables=result");
    }

    private static MockMvc mvc(AssertableWebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context).build();
    }

    private static final String SEND =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"SendMessage\",\"params\":{\"message\":"
                    + "{\"messageId\":\"m-1\",\"role\":\"ROLE_USER\",\"parts\":[{\"text\":\"ping\"}]}}}";

    @Test
    void bindsThePluginStringVariableLimitWithDefault2000() {
        runner.run(context -> assertThat(context.getBean(A2aPlugin.class).getStringVariableLimit())
                .isEqualTo(2000));
        runner.withPropertyValues(PREFIX + "string-variable-limit=4000")
                .run(context -> assertThat(context.getBean(A2aPlugin.class).getStringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withPropertyValues(PREFIX + "string-variable-limit=" + value).run(context -> {
                A2aPlugin plugin = context.getBean(A2aPlugin.class);
                // the plugin validates when the engine starts it (preInit)
                assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                        .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + value);
            });
        }
    }

    @Test
    void bindsTheServerStringVariableLimitWithDefault2000AndRefusesOutOfRangeValues() {
        serverConfigured()
                .run(context -> assertThat(context.getBean(A2aServer.class)).isNotNull());
        serverConfigured()
                .withPropertyValues(PREFIX + "server.string-variable-limit=4000")
                .run(context -> assertThat(context).hasNotFailed());
        for (String value : new String[] {"0", "-1", "4001"}) {
            serverConfigured()
                    .withPropertyValues(PREFIX + "server.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(
                                    "server.string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void theServerLimitDefaultsToThePluginLimitUnlessItIsSetItself() {
        serverConfigured()
                .withPropertyValues(PREFIX + "string-variable-limit=3000")
                .run(context -> {
                    context.getBean(A2aServer.class);
                    assertThat(context.getBean(A2aConnectorProperties.class)
                                    .getServer()
                                    .getStringVariableLimit())
                            .isEqualTo(3000);
                });
        serverConfigured()
                .withPropertyValues(PREFIX + "string-variable-limit=3000", PREFIX + "server.string-variable-limit=1500")
                .run(context -> {
                    context.getBean(A2aServer.class);
                    assertThat(context.getBean(A2aConnectorProperties.class)
                                    .getServer()
                                    .getStringVariableLimit())
                            .isEqualTo(1500);
                });
    }

    @Test
    void theAgentCardIsPublicAndNamesTheDerivedEndpoint() {
        serverConfigured()
                .run(context -> mvc(context)
                        .perform(get("/.well-known/agent-card.json"))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", "private, max-age=60"))
                        .andExpect(header().string("Vary", "Host"))
                        .andExpect(jsonPath("$.name").value("Test agent"))
                        .andExpect(jsonPath("$.supportedInterfaces[0].url").value("http://localhost/a2a"))
                        .andExpect(jsonPath("$.skills[0].id").value("echo")));
    }

    @Test
    void theRpcEndpointNeedsTheBearerTokenAndRunsTheProcess() {
        serverConfigured().run(context -> {
            MockMvc mvc = mvc(context);
            mvc.perform(post("/a2a")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(SEND)
                            .header("A2A-Version", "1.0"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"));
            mvc.perform(post("/a2a")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(SEND)
                            .header("A2A-Version", "1.0")
                            .header("Authorization", "Bearer agent-secret"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.task.status.state").value("TASK_STATE_COMPLETED"))
                    .andExpect(
                            jsonPath("$.result.task.artifacts[0].parts[0].text").value("Echo: ping"));
        });
    }

    @Test
    void namedClientsAreBoundFromTheirTokens() {
        runner.withPropertyValues(
                        PREFIX + "server.enabled=true",
                        PREFIX + "server.name=Test agent",
                        PREFIX + "server.description=Echoes",
                        PREFIX + "server.clients.partner.token=partner-secret",
                        PREFIX + "server.skills.echo.process-definition-key=skill-auto",
                        PREFIX + "server.skills.echo.description=Echo skill",
                        PREFIX + "server.skills.echo.output-variables=result")
                .run(context -> {
                    assertThat(context.getBean(A2aConnectorProperties.class)
                                    .getServer()
                                    .getClients()
                                    .get("partner")
                                    .getToken())
                            .isEqualTo("partner-secret");
                    mvc(context)
                            .perform(post("/a2a")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(SEND)
                                    .header("A2A-Version", "1.0")
                                    .header("Authorization", "Bearer partner-secret"))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.result.task.status.state").value("TASK_STATE_COMPLETED"));
                });
    }

    @Test
    void duplicateTokensStopTheStartup() {
        serverConfigured()
                .withPropertyValues(PREFIX + "server.clients.partner.token=agent-secret")
                .run(context ->
                        assertThat(context.getStartupFailure()).hasStackTraceContaining("also used by another client"));
    }

    @Test
    void aTooLargeRequestIsRejected() {
        serverConfigured()
                .withPropertyValues(PREFIX + "server.max-request-bytes=20")
                .run(context -> mvc(context)
                        .perform(post("/a2a")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(SEND)
                                .header("Authorization", "Bearer agent-secret"))
                        .andExpect(status().isPayloadTooLarge()));
    }

    @Test
    void theServerIsOffUnlessEnabled() {
        runner.run(context -> assertThat(context).doesNotHaveBean("a2aServer").hasSingleBean(A2aPlugin.class));
    }

    @Test
    void invalidServerConfigurationStopsTheStartup() {
        runner.withPropertyValues(PREFIX + "server.enabled=true", PREFIX + "server.name=x")
                .run(context ->
                        assertThat(context.getStartupFailure()).hasStackTraceContaining("description is required"));
        serverConfigured()
                .withPropertyValues(PREFIX + "server.path=a2a/")
                .run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining("server.path"));
    }

    @Test
    void connectionsAreBoundIntoThePlugin() {
        runner.withPropertyValues(
                        PREFIX + "connections.research.url=https://agents.example.com",
                        PREFIX + "connections.research.bearer-token=tok",
                        PREFIX + "connections.research.read-timeout=45s",
                        PREFIX + "default-wait-timeout=PT5M",
                        PREFIX + "allowed-urls=https://a.example.com,https://b.example.com/agents")
                .run(context -> {
                    A2aPlugin plugin = context.getBean(A2aPlugin.class);
                    A2aConnection research = plugin.getConnections().get("research");
                    assertThat(research.getUrl()).isEqualTo("https://agents.example.com");
                    assertThat(research.getReadTimeout()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(plugin.getDefaultWaitTimeout()).isEqualTo(Duration.ofMinutes(5));
                    assertThat(plugin.getAllowedUrls())
                            .containsExactly("https://a.example.com", "https://b.example.com/agents");
                });
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(A2aPlugin.class));
    }
}
