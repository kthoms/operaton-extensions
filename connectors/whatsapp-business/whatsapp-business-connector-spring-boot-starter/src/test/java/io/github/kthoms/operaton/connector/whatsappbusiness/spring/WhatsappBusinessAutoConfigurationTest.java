/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessConfig;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessPlugin;
import io.github.kthoms.operaton.connector.whatsappbusiness.delegate.WhatsappDelegate;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Property binding, the switch, the conditional beans and the plugin in a real engine (TEST-11). */
class WhatsappBusinessAutoConfigurationTest {

    private static final String PREFIX = WhatsappBusinessProperties.PREFIX + ".";

    // throwaway test values
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WhatsappBusinessAutoConfiguration.class))
            .withPropertyValues(PREFIX + "access-token=test-token", PREFIX + "phone-number-id=123456");

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WhatsappBusinessPlugin.class).hasBean("whatsappBusinessPlugin");
            assertThat(context.getBean(WhatsappBusinessProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(WhatsappBusinessPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WhatsappBusinessPlugin.class);
            assertThat(context.getBean(WhatsappBusinessProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WhatsappBusinessPlugin.class);
            assertThat(context.getBean(WhatsappBusinessPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            WhatsappBusinessPlugin plugin = context.getBean(WhatsappBusinessPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("whatsapp-business-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                BpmnModelInstance model = Bpmn.createExecutableProcess("pluginSmoke")
                        .startEvent()
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("pluginSmoke.bpmn", model)
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("pluginSmoke")
                        .getId();
                assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .count())
                        .isZero();
                assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count())
                        .isEqualTo(1);
            } finally {
                engine.close();
            }
        });
    }

    @Test
    void everyPropertyBindsOntoThePluginConfiguration() {
        runner.withPropertyValues(
                        PREFIX + "business-account-id=777",
                        PREFIX + "api-version=v22.0",
                        PREFIX + "base-url=http://localhost:9999",
                        PREFIX + "allow-insecure-http=true",
                        PREFIX + "connect-timeout=2s",
                        PREFIX + "request-timeout=7s",
                        PREFIX + "max-call-duration=20s",
                        PREFIX + "max-retries=4",
                        PREFIX + "retry-delay=250ms",
                        PREFIX + "max-retry-wait=9s",
                        PREFIX + "string-variable-limit=3000",
                        PREFIX + "app-secret=test-secret",
                        PREFIX + "webhook-verify-token=test-verify",
                        PREFIX + "reply-message-name=reply",
                        PREFIX + "status-message-name=status",
                        PREFIX + "contact-variable=contact",
                        PREFIX + "message-id-variable=messageId",
                        PREFIX + "max-event-age=15m",
                        PREFIX + "remembered-events=55")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    WhatsappBusinessConfig c =
                            context.getBean(WhatsappBusinessPlugin.class).getConfig();
                    assertThat(c.getAccessToken()).isEqualTo("test-token");
                    assertThat(c.getPhoneNumberId()).isEqualTo("123456");
                    assertThat(c.getBusinessAccountId()).isEqualTo("777");
                    assertThat(c.getApiVersion()).isEqualTo("v22.0");
                    assertThat(c.getBaseUrl()).isEqualTo("http://localhost:9999");
                    assertThat(c.isAllowInsecureHttp()).isTrue();
                    assertThat(c.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(c.getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(c.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(c.getMaxRetries()).isEqualTo(4);
                    assertThat(c.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(c.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(9));
                    assertThat(c.getStringVariableLimit()).isEqualTo(3000);
                    assertThat(c.getAppSecret()).isEqualTo("test-secret");
                    assertThat(c.getWebhookVerifyToken()).isEqualTo("test-verify");
                    assertThat(c.getReplyMessageName()).isEqualTo("reply");
                    assertThat(c.getStatusMessageName()).isEqualTo("status");
                    assertThat(c.getContactVariable()).isEqualTo("contact");
                    assertThat(c.getMessageIdVariable()).isEqualTo("messageId");
                    assertThat(c.getMaxEventAge()).isEqualTo(Duration.ofMinutes(15));
                    assertThat(c.getRememberedEvents()).isEqualTo(55);
                });
    }

    @Test
    void theDefaultsEqualTheConnectorDefaults() {
        runner.run(context -> {
            WhatsappBusinessConfig bound =
                    context.getBean(WhatsappBusinessPlugin.class).getConfig();
            WhatsappBusinessConfig defaults = new WhatsappBusinessConfig();
            assertThat(bound.getApiVersion()).isEqualTo(defaults.getApiVersion());
            assertThat(bound.getBaseUrl()).isEqualTo(defaults.getBaseUrl());
            assertThat(bound.getRequestTimeout()).isEqualTo(defaults.getRequestTimeout());
            assertThat(bound.getMaxCallDuration()).isEqualTo(defaults.getMaxCallDuration());
            assertThat(bound.getMaxRetries()).isEqualTo(defaults.getMaxRetries());
            assertThat(bound.getReplyMessageName()).isEqualTo("whatsappReply");
            assertThat(bound.getStatusMessageName()).isEqualTo("whatsappStatus");
            assertThat(bound.getContactVariable()).isEqualTo("whatsappContact");
            assertThat(bound.getMessageIdVariable()).isEqualTo("whatsappMessageId");
            assertThat(context).hasSingleBean(WhatsappDelegate.class);
        });
    }

    @Test
    void anInvalidSettingStopsTheEngineAtStartupNamingTheSetting() {
        runner.withPropertyValues(PREFIX + "max-retries=11").run(context -> {
            WhatsappBusinessPlugin plugin = context.getBean(WhatsappBusinessPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("whatsapp-business-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            assertThatThrownBy(configuration::buildProcessEngine).hasStackTraceContaining("setting 'max-retries'");
        });
    }

    @Test
    void theWebhookEndpointIsOffByDefaultAndOffWithoutAWebApplication() {
        runner.run(context -> assertThat(context).doesNotHaveBean(WhatsappWebhookController.class));
        runner.withPropertyValues(PREFIX + "webhook.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(WhatsappWebhookController.class));
    }

    @Test
    void theWebhookEndpointIsRegisteredInAServletApplicationWhenEnabled() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WhatsappBusinessAutoConfiguration.class))
                .withPropertyValues(
                        PREFIX + "access-token=test-token",
                        PREFIX + "phone-number-id=123456",
                        PREFIX + "app-secret=test-secret",
                        PREFIX + "webhook-verify-token=test-verify",
                        PREFIX + "webhook.enabled=true",
                        PREFIX + "webhook.path=/hooks/wa")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(WhatsappWebhookController.class);
                    assertThat(context.getBean(WhatsappBusinessProperties.class)
                                    .getWebhook()
                                    .getPath())
                            .isEqualTo("/hooks/wa");
                });
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WhatsappBusinessAutoConfiguration.class))
                .withPropertyValues(PREFIX + "access-token=test-token", PREFIX + "phone-number-id=123456")
                .run(context -> assertThat(context).doesNotHaveBean(WhatsappWebhookController.class));
    }

    @Test
    void theWebhookEndpointWithoutTheSecretsStopsTheStartNamingTheMissingProperty() {
        WebApplicationContextRunner web = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(WhatsappBusinessAutoConfiguration.class))
                .withPropertyValues(
                        PREFIX + "access-token=test-token",
                        PREFIX + "phone-number-id=123456",
                        PREFIX + "webhook.enabled=true");
        web.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining(WhatsappBusinessProperties.PREFIX + ".app-secret and "
                        + WhatsappBusinessProperties.PREFIX + ".webhook-verify-token are not set"));
        // the message names the property, never its value
        web.withPropertyValues(PREFIX + "app-secret=test-secret-value").run(context -> {
            assertThat(context)
                    .hasFailed()
                    .getFailure()
                    .hasStackTraceContaining(WhatsappBusinessProperties.PREFIX + ".webhook-verify-token is not set");
            assertThat(stackTrace(context.getStartupFailure())).doesNotContain("test-secret-value");
        });
        web.withPropertyValues(PREFIX + "webhook-verify-token=test-verify-value")
                .run(context -> {
                    assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(WhatsappBusinessProperties.PREFIX + ".app-secret is not set");
                    assertThat(stackTrace(context.getStartupFailure())).doesNotContain("test-verify-value");
                });
    }

    private static String stackTrace(Throwable failure) {
        java.io.StringWriter out = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final WhatsappBusinessPlugin PLUGIN = new WhatsappBusinessPlugin();

        @Bean
        WhatsappBusinessPlugin whatsappBusinessPlugin() {
            return PLUGIN;
        }
    }
}
