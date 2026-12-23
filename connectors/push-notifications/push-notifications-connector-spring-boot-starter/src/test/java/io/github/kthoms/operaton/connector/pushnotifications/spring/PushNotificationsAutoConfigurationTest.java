/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsPlugin;
import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import io.github.kthoms.operaton.connector.pushnotifications.PushRegistry;
import io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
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
 * Property binding, the switch, the conditional bean and the plugin in a real engine (TEST-11). Add
 * a binding assertion for every property you add to {@link PushNotificationsProperties}.
 */
class PushNotificationsAutoConfigurationTest {

    private static final String PREFIX = PushNotificationsProperties.PREFIX + ".";

    /** No properties at all: the tests that name their own providers start from it. */
    private final ApplicationContextRunner bareRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PushNotificationsAutoConfiguration.class));

    /** One valid provider, which the registry now requires. */
    private final ApplicationContextRunner runner = bareRunner.withPropertyValues(
            PREFIX + "providers.base.provider=fcm", PREFIX + "providers.base.service-account-json=" + serviceAccount());

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PushNotificationsPlugin.class).hasBean("pushNotificationsPlugin");
            assertThat(context.getBean(PushNotificationsProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void noProviderAtAllStopsTheStartup() {
        bareRunner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No push provider is configured"));
    }

    @Test
    void noProviderIsNeededWhenTheStarterIsSwitchedOff() {
        bareRunner
                .withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(PushNotificationsPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PushNotificationsPlugin.class);
            assertThat(context.getBean(PushNotificationsProperties.class).isEnabled())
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
            assertThat(context).hasSingleBean(PushNotificationsPlugin.class);
            assertThat(context.getBean(PushNotificationsPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            PushNotificationsPlugin plugin = context.getBean(PushNotificationsPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("push-notifications-" + UUID.randomUUID());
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
    void registersTheRegistryAndTheDelegateBean() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(PushRegistry.class).hasBean("pushRegistry");
            assertThat(context).hasSingleBean(PushSendDelegate.class).hasBean("pushSendDelegate");
        });
    }

    @Test
    void bindsEveryProviderProperty() {
        String apns = PREFIX + "providers.ios.";
        String fcm = PREFIX + "providers.android.";
        bareRunner
                .withPropertyValues(
                        PREFIX + "default-config=ios",
                        apns + "provider=apns",
                        apns + "private-key=" + pem(ecKey()),
                        apns + "key-id=ABC123DEFG",
                        apns + "team-id=TEAM123456",
                        apns + "topic=com.example.shop",
                        apns + "environment=sandbox",
                        apns + "connect-timeout=3s",
                        apns + "request-timeout=7s",
                        apns + "max-call-duration=45s",
                        apns + "max-retry-wait=12s",
                        apns + "max-attempts=5",
                        apns + "test-base-url=http://localhost:9999",
                        fcm + "provider=fcm",
                        fcm + "service-account-json=" + serviceAccount())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PushNotificationsProperties properties = context.getBean(PushNotificationsProperties.class);
                    assertThat(properties.getDefaultConfig()).isEqualTo("ios");
                    PushProviderConfig ios = properties.getProviders().get("ios");
                    assertThat(ios.getProvider()).isEqualTo("apns");
                    assertThat(ios.getPrivateKey()).contains("BEGIN PRIVATE KEY");
                    assertThat(ios.getKeyId()).isEqualTo("ABC123DEFG");
                    assertThat(ios.getTeamId()).isEqualTo("TEAM123456");
                    assertThat(ios.getTopic()).isEqualTo("com.example.shop");
                    assertThat(ios.getEnvironment()).isEqualTo("sandbox");
                    assertThat(ios.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(ios.getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(ios.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(ios.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(12));
                    assertThat(ios.getMaxAttempts()).isEqualTo(5);
                    assertThat(ios.getTestBaseUrl()).isEqualTo("http://localhost:9999");
                    assertThat(properties.getProviders().get("android").getServiceAccountJson())
                            .contains("service_account");
                    PushRegistry registry = context.getBean(PushRegistry.class);
                    assertThat(registry.names()).containsExactly("ios", "android");
                    assertThat(registry.entry(null, null).name()).isEqualTo("ios");
                    assertThat(registry.entry(null, "fcm").provider().id()).isEqualTo("fcm");
                });
    }

    @Test
    void theDefaultsOfAProviderAreTheDocumentedOnes() {
        PushProviderConfig defaults = new PushProviderConfig();

        assertThat(defaults.getEnvironment()).isEqualTo("production");
        assertThat(defaults.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(defaults.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
        assertThat(defaults.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.getMaxAttempts()).isEqualTo(3);
        assertThat(defaults.getTestBaseUrl()).isNull();
    }

    @Test
    void anInvalidProviderStopsTheStartupNamingThePropertyAndNotTheSecret() {
        bareRunner
                .withPropertyValues(
                        PREFIX + "providers.ios.provider=apns",
                        PREFIX + "providers.ios.private-key=super-secret-value",
                        PREFIX + "providers.ios.key-id=bad")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("Invalid push provider configuration 'ios'")
                        .hasStackTraceContaining("key-id is required for apns")
                        .satisfies(failure -> assertThat(failure.toString()).doesNotContain("super-secret-value")));
    }

    @Test
    void aTimeoutThatIsNoDurationFailsTheStartup() {
        bareRunner
                .withPropertyValues(PREFIX + "providers.ios.request-timeout=soon")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void theAutoConfiguredPluginHandsTheConfiguredProviderToAnEngine() {
        bareRunner
                .withPropertyValues(
                        PREFIX + "providers.ios.provider=apns",
                        PREFIX + "providers.ios.private-key=" + pem(ecKey()),
                        PREFIX + "providers.ios.key-id=ABC123DEFG",
                        PREFIX + "providers.ios.team-id=TEAM123456",
                        PREFIX + "providers.ios.topic=com.example.shop")
                .run(context -> {
                    PushNotificationsPlugin plugin = context.getBean(PushNotificationsPlugin.class);
                    ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("push-registry-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
                    configuration.getProcessEnginePlugins().add(plugin);
                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        assertThat(plugin.getRegistry()
                                        .entry("ios", "apns")
                                        .provider()
                                        .id())
                                .isEqualTo("apns");
                    } finally {
                        engine.close();
                    }
                });
    }

    private static KeyPair ecKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    /** A one-line PEM, as an environment variable holds it. */
    private static String pem(KeyPair pair) {
        return "-----BEGIN PRIVATE KEY-----\\n"
                + Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded())
                + "\\n-----END PRIVATE KEY-----";
    }

    private static String serviceAccount() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            String key = pem(generator.generateKeyPair());
            return "{\"type\":\"service_account\",\"project_id\":\"demo-project\",\"client_email\":\"push@demo.iam"
                    + ".gserviceaccount.com\",\"private_key\":\"" + key.replace("\\n", "\\\\n") + "\"}";
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final PushNotificationsPlugin PLUGIN = new PushNotificationsPlugin();

        @Bean
        PushNotificationsPlugin pushNotificationsPlugin() {
            return PLUGIN;
        }
    }
}
