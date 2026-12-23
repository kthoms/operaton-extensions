/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.n8n.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.kthoms.operaton.connector.n8n.CallbackConfig;
import io.github.kthoms.operaton.connector.n8n.N8nCallbackHandler;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The callback endpoint: off by default, on with the switch, and the controller in front of a real engine. */
class N8nCallbackEndpointTest {

    private static final String PREFIX = N8nProperties.PREFIX + ".";
    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(N8nAutoConfiguration.class))
            .withUserConfiguration(EngineConfiguration.class)
            .withPropertyValues(PREFIX + "base-url=http://localhost:5678");

    private static ProcessEngine engine;

    @BeforeEach
    void startEngine() {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("n8n-endpoint-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "wait.bpmn",
                        Bpmn.createExecutableProcess("wait-for-n8n")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .intermediateCatchEvent()
                                .message("n8n-result")
                                .endEvent()
                                .done())
                .deploy();
    }

    @AfterEach
    void stopEngine() {
        engine.close();
    }

    @Test
    void thereIsNoCallbackEndpointByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(N8nCallbackHandler.class).doesNotHaveBean(N8nCallbackController.class);
        });
    }

    @Test
    void theSwitchRegistersHandlerAndController() {
        runner.withPropertyValues(callbackProperties()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(N8nCallbackHandler.class).hasSingleBean(N8nCallbackController.class);
        });
    }

    @Test
    void aSwitchedOnEndpointWithoutASecretStopsTheStartup() {
        runner.withPropertyValues(PREFIX + "callback.enabled=true", PREFIX + "callback.allowed-messages=n8n-result")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("callback.secret is required"));
    }

    @Test
    void aSwitchedOnEndpointWithoutAProcessEngineStopsTheStartup() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(N8nAutoConfiguration.class))
                .withPropertyValues(PREFIX + "base-url=http://localhost:5678")
                .withPropertyValues(callbackProperties())
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("needs a ProcessEngine bean"));
    }

    @Test
    void aPathWithATrailingSlashStopsTheStartup() {
        runner.withPropertyValues(callbackProperties())
                .withPropertyValues(PREFIX + "callback.path=/x/")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("callback.path must start with"));
    }

    @Test
    void theControllerAnswersSignedAndRefusesUnsignedCallbacksAndOtherMethods() {
        runner.withPropertyValues(callbackProperties()).run(context -> {
            MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(N8nCallbackController.class))
                    .build();
            engine.getRuntimeService().startProcessInstanceByKey("wait-for-n8n", "emp-1");
            String body = "{\"messageName\":\"n8n-result\",\"businessKey\":\"emp-1\"}";
            String timestamp = Long.toString(Instant.now().getEpochSecond());
            String signature = N8nCallbackHandler.signature(SECRET, timestamp, body.getBytes(StandardCharsets.UTF_8));

            mvc.perform(post("/operaton-n8n/callback")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().string("{\"result\":\"missing_timestamp\"}"));
            mvc.perform(post("/operaton-n8n/callback")
                            .header("X-Operaton-Timestamp", timestamp)
                            .header("X-Operaton-Signature", signature)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("\"result\":\"correlated\"")));
            mvc.perform(get("/operaton-n8n/callback")).andExpect(status().isMethodNotAllowed());
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        });
    }

    @Test
    void aBodyOverTheCapIsAnswered413() {
        runner.withPropertyValues(callbackProperties()).run(context -> {
            MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(N8nCallbackController.class))
                    .build();
            byte[] body = new byte[CallbackConfig.MAX_BODY_BYTES + 1];
            java.util.Arrays.fill(body, (byte) 'x');
            String timestamp = Long.toString(Instant.now().getEpochSecond());

            mvc.perform(post("/operaton-n8n/callback")
                            .header("X-Operaton-Timestamp", timestamp)
                            .header("X-Operaton-Signature", N8nCallbackHandler.signature(SECRET, timestamp, body))
                            .content(body))
                    .andExpect(status().isPayloadTooLarge());
        });
    }

    private static String[] callbackProperties() {
        return new String[] {
            PREFIX + "callback.enabled=true",
            PREFIX + "callback.secret=" + SECRET,
            PREFIX + "callback.allowed-messages=n8n-result"
        };
    }

    @Configuration(proxyBeanMethods = false)
    static class EngineConfiguration {

        @Bean
        ProcessEngine processEngine() {
            return engine;
        }
    }
}
