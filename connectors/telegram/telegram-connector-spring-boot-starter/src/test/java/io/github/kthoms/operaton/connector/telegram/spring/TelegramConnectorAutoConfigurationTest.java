/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.kthoms.operaton.connector.telegram.TelegramBotRegistry;
import io.github.kthoms.operaton.connector.telegram.TelegramConnectorPlugin;
import io.github.kthoms.operaton.connector.telegram.delegate.TelegramDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class TelegramConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.telegram.";

    @Configuration
    @EnableWebMvc
    static class WebMvc {}

    @Configuration
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine(ObjectProvider<TelegramConnectorPlugin> plugin) {
            StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
            c.setJdbcUrl("jdbc:h2:mem:tg-starter-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
            c.setJobExecutorActivate(false);
            plugin.ifAvailable(
                    c.getProcessEnginePlugins()::add); // the Operaton Spring Boot starter does this for plugin beans
            ProcessEngine engine = c.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("start.bpmn")
                    .deploy();
            return engine;
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EngineConfig.class)
            .withConfiguration(AutoConfigurations.of(TelegramConnectorAutoConfiguration.class));

    @Test
    void bindsBotsAndRegistersRegistryPluginAndDelegate() {
        runner.withPropertyValues(
                        P + "default-bot=ops",
                        P + "bots.ops.token=123:abc",
                        P + "bots.ops.default-chat-id=-100",
                        P + "bots.ops.request-timeout=PT7S",
                        P + "bots.ops.max-retries=5",
                        P + "string-variable-limit=3000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(TelegramConnectorPlugin.class)
                            .hasSingleBean(TelegramDelegate.class);
                    TelegramBotRegistry registry = context.getBean(TelegramBotRegistry.class);
                    assertThat(registry.stringVariableLimit()).isEqualTo(3000);
                    assertThat(registry.config(null).getDefaultChatId()).isEqualTo("-100");
                    assertThat(registry.config("ops").getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(registry.config("ops").getMaxRetries()).isEqualTo(5);
                });
    }

    @Test
    void refusesToStartWithoutBotsOrWithAnInvalidBot() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Telegram bot configured"));
        runner.withPropertyValues(P + "bots.a.base-url=http://x")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("Telegram bot 'a': token is required"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void refusesToStartWithAStringVariableLimitOutsideOneTo4000(int limit) {
        runner.withPropertyValues(P + "bots.a.token=1:x", P + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(TelegramConnectorPlugin.class));
    }

    @Test
    void theWebhookEndpointChecksTheSecretAndStartsTheProcess() {
        new WebApplicationContextRunner()
                .withUserConfiguration(EngineConfig.class, WebMvc.class)
                .withConfiguration(AutoConfigurations.of(TelegramConnectorAutoConfiguration.class))
                .withPropertyValues(
                        P + "bots.hook.token=123:abc",
                        P + "bots.hook.inbound-mode=webhook",
                        P + "bots.hook.webhook-secret-token=sEcret_1",
                        P + "routes[0].id=ticket",
                        P + "routes[0].update-type=message",
                        P + "routes[0].text-pattern=/ticket (?<subject>.+)",
                        P + "routes[0].allowed-chat-ids[0]=42",
                        P + "routes[0].start-process=support-ticket",
                        P + "routes[0].variables.subject=group:subject")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    String update = "{\"update_id\":5,\"message\":{\"message_id\":1,\"chat\":{\"id\":42},"
                            + "\"from\":{\"id\":7},\"text\":\"/ticket broken\"}}";

                    mvc.perform(post("/telegram/webhook/hook")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(update))
                            .andExpect(status().isUnauthorized());
                    mvc.perform(post("/telegram/webhook/hook")
                                    .header("X-Telegram-Bot-Api-Secret-Token", "sEcret_1")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(update))
                            .andExpect(status().isOk())
                            .andExpect(content().string("STARTED"));
                    mvc.perform(post("/telegram/webhook/unknown")
                                    .header("X-Telegram-Bot-Api-Secret-Token", "sEcret_1")
                                    .content(update))
                            .andExpect(status().isNotFound());

                    ProcessEngine engine = context.getBean(ProcessEngine.class);
                    assertThat(engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .variableValueEquals("subject", "broken")
                                    .count())
                            .isEqualTo(1);
                });
    }

    @Test
    void aMisconfiguredWebhookBasePathStopsTheStartup() {
        new WebApplicationContextRunner()
                .withUserConfiguration(EngineConfig.class, WebMvc.class)
                .withConfiguration(AutoConfigurations.of(TelegramConnectorAutoConfiguration.class))
                .withPropertyValues(P + "bots.a.token=1:x", P + "webhook.base-path=hooks/")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("webhook.base-path must start with '/'"));
    }
}
