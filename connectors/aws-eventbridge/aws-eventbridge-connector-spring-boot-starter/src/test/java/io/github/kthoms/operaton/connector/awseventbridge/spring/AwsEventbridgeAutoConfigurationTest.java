/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeConfig;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgePlugin;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property binding of every property, the switch, the conditional beans and the plugin in a real engine (TEST-11).
 */
class AwsEventbridgeAutoConfigurationTest {

    private static final String PREFIX = AwsEventbridgeProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AwsEventbridgeAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AwsEventbridgePlugin.class).hasBean("awsEventbridgePlugin");
            assertThat(context.getBean(AwsEventbridgeProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(AwsEventbridgePlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AwsEventbridgePlugin.class);
            assertThat(context.getBean(AwsEventbridgeProperties.class).isEnabled())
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
    void everyPropertyBindsToTheSettingOfThePluginAndTheDefaultsAreThoseOfThePlugin() {
        runner.run(context -> {
            AwsEventbridgeConfig defaults = new AwsEventbridgeConfig();
            AwsEventbridgeConfig bound =
                    context.getBean(AwsEventbridgePlugin.class).getConfig();
            assertThat(bound).usingRecursiveComparison().isEqualTo(defaults);
        });
        runner.withPropertyValues(
                        PREFIX + "endpoint=https://events.example.org",
                        PREFIX + "region=eu-central-1",
                        PREFIX + "access-key=test-access",
                        PREFIX + "secret-key=test-secret",
                        PREFIX + "session-token=test-session",
                        PREFIX + "allow-insecure-http=false",
                        PREFIX + "connect-timeout=3s",
                        PREFIX + "request-timeout=7s",
                        PREFIX + "api-call-timeout=20s",
                        PREFIX + "max-call-duration=45s",
                        PREFIX + "max-connections=12",
                        PREFIX + "default-event-bus=orders",
                        PREFIX + "max-entries=4",
                        PREFIX + "max-request-bytes=100000",
                        PREFIX + "max-resources=5",
                        PREFIX + "max-detail-depth=20",
                        PREFIX + "max-schedule-input-bytes=2048",
                        PREFIX + "max-response-bytes=2000000",
                        PREFIX + "max-entry-attempts=5",
                        PREFIX + "entry-retry-backoff=500ms",
                        PREFIX + "string-variable-limit=3000",
                        PREFIX + "delivery.failure-mode=THROW",
                        PREFIX + "delivery.after-commit.threads=3",
                        PREFIX + "delivery.after-commit.queue-capacity=99",
                        PREFIX + "delivery.after-commit.shutdown-timeout=9s",
                        PREFIX
                                + "allowed-target-arn-patterns=arn:aws:sqs:eu-central-1:123456789012:delivery-*,arn:aws:sns:*:123456789012:*",
                        PREFIX + "allowed-role-arns=arn:aws:iam::123456789012:role/scheduler-invoke",
                        PREFIX
                                + "allowed-event-buses=orders,arn:aws:events:eu-central-1:123456789012:event-bus/partner")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AwsEventbridgeConfig config =
                            context.getBean(AwsEventbridgePlugin.class).getConfig();
                    assertThat(config.getEndpoint()).isEqualTo("https://events.example.org");
                    assertThat(config.getRegion()).isEqualTo("eu-central-1");
                    assertThat(config.getAccessKey()).isEqualTo("test-access");
                    assertThat(config.getSecretKey()).isEqualTo("test-secret");
                    assertThat(config.getSessionToken()).isEqualTo("test-session");
                    assertThat(config.isAllowInsecureHttp()).isFalse();
                    assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(config.getApiCallTimeout()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(config.getMaxConnections()).isEqualTo(12);
                    assertThat(config.getDefaultEventBus()).isEqualTo("orders");
                    assertThat(config.getMaxEntries()).isEqualTo(4);
                    assertThat(config.getMaxRequestBytes()).isEqualTo(100000);
                    assertThat(config.getMaxResources()).isEqualTo(5);
                    assertThat(config.getMaxDetailDepth()).isEqualTo(20);
                    assertThat(config.getMaxScheduleInputBytes()).isEqualTo(2048);
                    assertThat(config.getMaxResponseBytes()).isEqualTo(2000000);
                    assertThat(config.getMaxEntryAttempts()).isEqualTo(5);
                    assertThat(config.getEntryRetryBackoff()).isEqualTo(Duration.ofMillis(500));
                    assertThat(config.getStringVariableLimit()).isEqualTo(3000);
                    assertThat(config.getDeliveryFailureMode()).isEqualTo("THROW");
                    assertThat(config.getAfterCommitThreads()).isEqualTo(3);
                    assertThat(config.getAfterCommitQueueCapacity()).isEqualTo(99);
                    assertThat(config.getAfterCommitShutdownTimeout()).isEqualTo(Duration.ofSeconds(9));
                    assertThat(config.getAllowedTargetArnPatterns())
                            .containsExactly(
                                    "arn:aws:sqs:eu-central-1:123456789012:delivery-*", "arn:aws:sns:*:123456789012:*");
                    assertThat(config.getAllowedRoleArns())
                            .containsExactly("arn:aws:iam::123456789012:role/scheduler-invoke");
                    assertThat(config.getAllowedEventBuses())
                            .containsExactly("orders", "arn:aws:events:eu-central-1:123456789012:event-bus/partner");
                });
    }

    @Test
    void profileBinds() {
        runner.withPropertyValues(PREFIX + "profile=partner")
                .run(context -> assertThat(context.getBean(AwsEventbridgePlugin.class)
                                .getConfig()
                                .getProfile())
                        .isEqualTo("partner"));
    }

    @Test
    void theDelegateBeansAreRegisteredAndTheEnginePluginDoesNotRegisterThemTwice() {
        runner.run(context -> {
            assertThat(context).hasBean("eventbridgePutEvents").hasBean("eventbridgeSchedule");
            assertThat(context.getBean("eventbridgePutEvents"))
                    .isInstanceOf(io.github.kthoms.operaton.connector.awseventbridge.delegate.PutEventsDelegate.class);
        });
    }

    @Test
    void thePropertiesAndThePluginCarryNoSecretInTheirToString() {
        runner.withPropertyValues(
                        PREFIX + "access-key=AKIA-secret-a",
                        PREFIX + "secret-key=secret-b",
                        PREFIX + "session-token=secret-c")
                .run(context -> {
                    assertThat(context.getBean(AwsEventbridgeProperties.class).toString())
                            .doesNotContain("secret")
                            .doesNotContain("AKIA");
                    assertThat(context.getBean(AwsEventbridgePlugin.class)
                                    .getConfig()
                                    .toString())
                            .doesNotContain("secret")
                            .doesNotContain("AKIA");
                });
    }

    @Test
    void aValueThatIsNoDurationFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "request-timeout=soon")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "request-timeout"));
    }

    @Test
    void aValueOutOfRangeStopsTheEngineAtStartupAndNamesTheSetting() {
        runner.withPropertyValues(PREFIX + "max-entries=11").run(context -> {
            AwsEventbridgePlugin plugin = context.getBean(AwsEventbridgePlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("aws-eventbridge-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            assertThatThrownBy(configuration::buildProcessEngine)
                    .hasMessageContaining("max-entries must be between 1 and 10");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AwsEventbridgePlugin.class);
            assertThat(context.getBean(AwsEventbridgePlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            AwsEventbridgePlugin plugin = context.getBean(AwsEventbridgePlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("aws-eventbridge-" + UUID.randomUUID());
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

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final AwsEventbridgePlugin PLUGIN = new AwsEventbridgePlugin();

        @Bean
        AwsEventbridgePlugin awsEventbridgePlugin() {
            return PLUGIN;
        }
    }
}
