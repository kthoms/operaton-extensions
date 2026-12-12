/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.kthoms.operaton.connector.webhook.WebhookHandler;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@ExtendWith(OutputCaptureExtension.class)
class WebhookStarterTest {

    private static final String PREFIX = "operaton.extensions.connector.webhook.";

    @Configuration
    @EnableWebMvc
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
            c.setJdbcUrl("jdbc:h2:mem:starter-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
            c.setJobExecutorActivate(false);
            ProcessEngine engine = c.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("starters.bpmn")
                    .deploy();
            return engine;
        }
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(EngineConfig.class)
            .withConfiguration(AutoConfigurations.of(WebhookConnectorAutoConfiguration.class));

    private static String github(String secret, String body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static MockMvc mvc(AssertableWebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context).build();
    }

    private WebApplicationContextRunner configured() {
        return runner.withPropertyValues(
                PREFIX + "enabled=true",
                PREFIX + "routes.push.process-definition-key=starter",
                PREFIX + "routes.push.preset=github",
                PREFIX + "routes.push.signature.secret=topsecret-value",
                PREFIX + "routes.push.business-key=$.after",
                PREFIX + "routes.push.variables.branch=$.ref",
                PREFIX + "routes.hook.process-definition-key=starter",
                PREFIX + "routes.hook.token.value=tok-secret-value",
                PREFIX + "routes.hook.max-body-size=64B");
    }

    @Test
    void bindsTheStringVariableLimitWithDefault2000() {
        configured()
                .run(context -> assertThat(context.getBean(WebhookHandler.class).stringVariableLimit())
                        .isEqualTo(2000));
        configured()
                .withPropertyValues(PREFIX + "string-variable-limit=4000")
                .run(context -> assertThat(context.getBean(WebhookHandler.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "-1", "4001"}) {
            configured()
                    .withPropertyValues(PREFIX + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void disabledByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(WebhookController.class));
    }

    @Test
    void signedPushStartsProcessAndDuplicateIs409(CapturedOutput output) {
        configured().run(context -> {
            String body = "{\"ref\":\"refs/heads/main\",\"after\":\"sha-1\"}";
            MockMvc mvc = mvc(context);
            mvc.perform(post("/operaton-webhooks/push")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-GitHub-Delivery", "delivery-1")
                            .header("X-Hub-Signature-256", github("topsecret-value", body))
                            .content(body))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.status").value("accepted"))
                    .andExpect(jsonPath("$.businessKey").value("sha-1"));
            ProcessEngine engine = context.getBean(ProcessEngine.class);
            assertThat(engine.getRuntimeService()
                            .createProcessInstanceQuery()
                            .processInstanceBusinessKey("sha-1")
                            .count())
                    .isEqualTo(1);
            mvc.perform(post("/operaton-webhooks/push")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-GitHub-Delivery", "delivery-1")
                            .header("X-Hub-Signature-256", github("topsecret-value", body))
                            .content(body))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value("duplicate"));
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isEqualTo(1);
            // bad signature: rejected and logged, never with the secrets
            mvc.perform(post("/operaton-webhooks/push")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-GitHub-Delivery", "delivery-2")
                            .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("invalid_signature"));
            assertThat(output.getAll())
                    .contains("invalid_signature")
                    .doesNotContain("topsecret-value")
                    .doesNotContain("tok-secret-value");
        });
    }

    @Test
    void tokenRouteAndProtocolErrors() {
        configured().run(context -> {
            MockMvc mvc = mvc(context);
            mvc.perform(post("/operaton-webhooks/hook").content("hi"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"));
            mvc.perform(post("/operaton-webhooks/hook")
                            .header("Authorization", "Bearer tok-secret-value")
                            .content("hi"))
                    .andExpect(status().isAccepted());
            mvc.perform(post("/operaton-webhooks/hook")
                            .header("Authorization", "Bearer tok-secret-value")
                            .content("x".repeat(65)))
                    .andExpect(status().is(413));
            mvc.perform(post("/operaton-webhooks/nope").content("x"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("unknown_route"));
            mvc.perform(get("/operaton-webhooks/hook")).andExpect(status().isMethodNotAllowed());
            mvc.perform(post("/operaton-webhooks/hook")
                            .with(request -> {
                                request.setQueryString("a=%zz");
                                return request;
                            })
                            .header("Authorization", "Bearer tok-secret-value")
                            .content("x"))
                    .andExpect(status().isBadRequest());
        });
    }

    @Test
    void customBasePath() {
        configured()
                .withPropertyValues(PREFIX + "base-path=/in/hooks")
                .run(context -> mvc(context)
                        .perform(post("/in/hooks/hook")
                                .header("Authorization", "Bearer tok-secret-value")
                                .content("x"))
                        .andExpect(status().isAccepted())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)));
    }

    @Test
    void invalidConfigurationStopsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=true")
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "operaton.extensions.connector.webhook.enabled is true, but no route is configured under operaton.extensions.connector.webhook.routes"));
        runner.withPropertyValues(PREFIX + "enabled=true", PREFIX + "routes.x.process-definition-key=starter")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("no authentication configured"));
        runner.withPropertyValues(
                        PREFIX + "enabled=true",
                        PREFIX + "routes.x.process-definition-key=starter",
                        PREFIX + "routes.x.preset=github")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("needs signature.secret"));
        runner.withPropertyValues(
                        PREFIX + "enabled=true",
                        PREFIX + "base-path=hooks/",
                        PREFIX + "routes.x.process-definition-key=starter",
                        PREFIX + "routes.x.allow-unauthenticated=true")
                .run(context ->
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("base-path"));
        runner.withPropertyValues(
                        PREFIX + "enabled=true",
                        PREFIX + "routes.x.process-definition-key=starter",
                        PREFIX + "routes.x.allow-unauthenticated=true",
                        PREFIX + "routes.x.variables.v=bogus")
                .run(context ->
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("variable 'v'"));
    }

    @Test
    void jdbcStoreUsesTheEnginesDataSource() {
        configured()
                .withPropertyValues(PREFIX + "idempotency.store=jdbc", PREFIX + "idempotency.initialize-schema=true")
                .run(context -> {
                    String body = "{\"ref\":\"r\",\"after\":\"sha-j\"}";
                    for (int i = 0; i < 2; i++) {
                        mvc(context)
                                .perform(post("/operaton-webhooks/push")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .header("X-GitHub-Delivery", "dj")
                                        .header("X-Hub-Signature-256", github("topsecret-value", body))
                                        .content(body))
                                .andExpect(status().is(i == 0 ? 202 : 409));
                    }
                });
        configured()
                .withPropertyValues(PREFIX + "idempotency.store=jdbc")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("webhook-idempotency.sql"));
    }
}
