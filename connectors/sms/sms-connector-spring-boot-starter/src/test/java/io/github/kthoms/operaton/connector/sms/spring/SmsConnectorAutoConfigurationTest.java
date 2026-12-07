/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.sms.SmsConnectorPlugin;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.SmsReference;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.delegate.SmsSendDelegate;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

class SmsConnectorAutoConfigurationTest {

    private static final String[] GATEWAY = {
        "operaton.extensions.connector.sms.providers.gw.provider=http",
        "operaton.extensions.connector.sms.providers.gw.url=https://gateway.example.test/sms",
        "operaton.extensions.connector.sms.providers.gw.from=+4930123456",
        "operaton.extensions.connector.sms.providers.gw.callback-secret=starter-secret",
        "operaton.extensions.connector.sms.providers.gw.callback-url=https://bpm.example.test/operaton-sms/callbacks/gw",
        "operaton.extensions.connector.sms.providers.gw.request-timeout=PT7S"
    };

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SmsConnectorAutoConfiguration.class));

    @Test
    void bindsProvidersAndRegistersPluginAndDelegate() {
        runner.withPropertyValues(GATEWAY).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SmsConnectorPlugin.class).hasSingleBean(SmsSendDelegate.class);
            assertThat(context).doesNotHaveBean(SmsCallbackHandler.class);
            SmsProviderRegistry registry = context.getBean(SmsProviderRegistry.class);
            assertThat(registry.entry(null).name()).isEqualTo("gw");
            assertThat(registry.entry("gw").config().getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
        });
    }

    @Test
    void refusesToStartWithoutOrWithInvalidProviders() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No SMS provider is configured"));
        runner.withPropertyValues("operaton.extensions.connector.sms.providers.t.provider=twilio")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("account-sid is required for twilio"));
    }

    @Test
    void passesTheJobRetryCycleToThePlugin() {
        runner.withPropertyValues(GATEWAY)
                .withPropertyValues("operaton.extensions.connector.sms.job-retry-time-cycle=R2/PT30S")
                .withPropertyValues("operaton.extensions.connector.sms.job-priority=12")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(SmsConnectorPlugin.class).getJobRetryTimeCycle())
                            .isEqualTo("R2/PT30S");
                    assertThat(context.getBean(SmsConnectorPlugin.class).getJobPriority())
                            .isEqualTo(12);
                });
    }

    @Test
    void stringVariableLimitDefaultsTo2000AndMayBeRaisedTo4000() {
        runner.withPropertyValues(GATEWAY)
                .run(context -> assertThat(
                                context.getBean(SmsProviderRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(GATEWAY)
                .withPropertyValues("operaton.extensions.connector.sms.string-variable-limit=4000")
                .run(context -> {
                    assertThat(context.getBean(SmsProviderRegistry.class).stringVariableLimit())
                            .isEqualTo(4000);
                    assertThat(context.getBean(SmsConnectorPlugin.class).getStringVariableLimit())
                            .isEqualTo(4000);
                });
        for (String refused : new String[] {"0", "4001"}) {
            runner.withPropertyValues(GATEWAY)
                    .withPropertyValues("operaton.extensions.connector.sms.string-variable-limit=" + refused)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("must be 1 to 4000, not " + refused));
        }
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues("operaton.extensions.connector.sms.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(SmsConnectorPlugin.class));
    }

    @Test
    void servletEndpointCorrelatesASignedCallback() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SmsConnectorAutoConfiguration.class))
                .withUserConfiguration(EngineConfiguration.class)
                .withPropertyValues(GATEWAY)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SmsCallbackController.class);
                    RuntimeService runtime = context.getBean(RuntimeService.class);
                    context.getBean(ProcessEngine.class)
                            .getRepositoryService()
                            .createDeployment()
                            .addClasspathResource("bpmn/await-status.bpmn")
                            .deploy();
                    ProcessInstance instance = runtime.startProcessInstanceByKey("await-status");
                    SmsReference sent = SmsReference.create(instance.getId(), "SmsDeliveryStatus");
                    String reference = sent.toString();
                    // what the sender records with the send: the handler correlates only this reference
                    runtime.setVariable(instance.getId(), sent.awaitedVariable(), reference);
                    String body =
                            "{\"reference\":\"" + reference + "\",\"messageId\":\"gw-1\",\"status\":\"delivered\"}";

                    ResponseEntity<String> forged =
                            context.getBean(SmsCallbackController.class).receive("gw", request(body, "sha256=00"));
                    assertThat(forged.getStatusCode().value()).isEqualTo(403);

                    String oversized = "{\"pad\":\"" + "x".repeat(64 * 1024) + "\"}";
                    ResponseEntity<String> tooLarge = context.getBean(SmsCallbackController.class)
                            .receive("gw", request(oversized, sign(oversized)));
                    assertThat(tooLarge.getStatusCode().value()).isEqualTo(413);

                    ResponseEntity<String> unknown =
                            context.getBean(SmsCallbackController.class).receive("nope", request(body, sign(body)));
                    assertThat(unknown.getStatusCode().value()).isEqualTo(404);

                    ResponseEntity<String> response =
                            context.getBean(SmsCallbackController.class).receive("gw", request(body, sign(body)));
                    assertThat(response.getStatusCode().value()).isEqualTo(200);
                    assertThat(runtime.createProcessInstanceQuery()
                                    .processInstanceId(instance.getId())
                                    .count())
                            .isZero();
                });
    }

    private static MockHttpServletRequest request(String body, String signature) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/operaton-sms/callbacks/gw");
        request.setContentType("application/json");
        request.addHeader("X-Sms-Signature", signature);
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("starter-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    /** A real in-memory engine (H2), as the Operaton starter would provide it. */
    @Configuration(proxyBeanMethods = false)
    static class EngineConfiguration {

        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:sms-starter-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1")
                    .setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE)
                    .setJobExecutorActivate(false)
                    .setProcessEngineName("sms-starter-" + UUID.randomUUID())
                    .buildProcessEngine();
        }

        @Bean
        RuntimeService runtimeService(ProcessEngine processEngine) {
            return processEngine.getRuntimeService();
        }
    }
}
