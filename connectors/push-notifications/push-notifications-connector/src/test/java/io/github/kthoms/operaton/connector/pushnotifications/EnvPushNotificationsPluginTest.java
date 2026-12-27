/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.pushnotifications.delegate.PushSendDelegate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The plugin a shared engine registers by class name, without properties, builds its configuration from variables. */
class EnvPushNotificationsPluginTest {

    private static WireMockServer wireMock;

    /** What the engine's environment holds; the subclass reads it as the process environment. */
    private static final Map<String, String> ENV = new HashMap<>();

    /** What bpm-platform.xml registers by class name: public, no-arg, no properties. */
    public static final class SharedEnginePlugin extends EnvPushNotificationsPlugin {
        public SharedEnginePlugin() {
            super(ENV::get);
        }
    }

    @BeforeAll
    static void start() {
        wireMock = TestSupport.wireMock();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    private static Map<String, String> fcmEnv() {
        Map<String, String> env = new HashMap<>();
        env.put("PUSH_PROVIDER", "fcm");
        env.put("FCM_SERVICE_ACCOUNT_JSON", TestSupport.serviceAccountJson("https://oauth2.googleapis.com/token"));
        return env;
    }

    private static Map<String, String> apnsEnv() {
        Map<String, String> env = new HashMap<>();
        env.put("PUSH_PROVIDER", "apns");
        env.put("APNS_KEY", TestSupport.pem(TestSupport.EC.getPrivate()));
        env.put("APNS_KEY_ID", "ABC123DEFG");
        env.put("APNS_TEAM_ID", "TEAM123456");
        env.put("APNS_TOPIC", TestSupport.APNS_TOPIC);
        return env;
    }

    private static final class Plugin extends EnvPushNotificationsPlugin {
        Plugin(Map<String, String> env) {
            super(env::get);
        }
    }

    private static PushRegistry registryOf(Map<String, String> env) {
        Plugin plugin = new Plugin(env);
        plugin.preInit(null);
        return plugin.getRegistry();
    }

    @Test
    void buildsOneFcmConfigurationNamedDefault() {
        PushRegistry registry = registryOf(fcmEnv());

        assertThat(registry.names()).containsExactly("default");
        assertThat(registry.entry(null, null).config().getProvider()).isEqualTo("fcm");
    }

    @Test
    void buildsOneApnsConfigurationWithTheNameAndEnvironmentOfTheVariables() {
        Map<String, String> env = apnsEnv();
        env.put("PUSH_PROVIDER_NAME", "ios");
        env.put("APNS_ENVIRONMENT", "sandbox");
        PushRegistry registry = registryOf(env);

        assertThat(registry.names()).containsExactly("ios");
        PushProviderConfig config = registry.entry("ios", "apns").config();
        assertThat(config.getEnvironment()).isEqualTo("sandbox");
        assertThat(config.getKeyId()).isEqualTo("ABC123DEFG");
        assertThat(config.getTopic()).isEqualTo(TestSupport.APNS_TOPIC);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUSH_PROVIDER", "FCM_SERVICE_ACCOUNT_JSON"})
    void aMissingOrBlankFcmVariableFailsNamingTheVariableNotItsValue(String variable) {
        Map<String, String> missing = fcmEnv();
        missing.remove(variable);
        Map<String, String> blank = fcmEnv();
        blank.put(variable, "   ");

        for (Map<String, String> env : List.of(missing, blank)) {
            assertThatThrownBy(() -> new Plugin(env))
                    .isInstanceOf(PushNotificationsException.class)
                    .hasMessageContaining(variable)
                    .hasMessageContaining("is not set")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("BEGIN PRIVATE KEY"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"APNS_KEY", "APNS_KEY_ID", "APNS_TEAM_ID", "APNS_TOPIC"})
    void aMissingApnsVariableFailsNamingTheVariableNotItsValue(String variable) {
        Map<String, String> env = apnsEnv();
        env.remove(variable);

        assertThatThrownBy(() -> new Plugin(env))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining(variable)
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain("BEGIN PRIVATE KEY")
                        .doesNotContain("ABC123DEFG")
                        .doesNotContain("TEAM123456"));
    }

    @Test
    void anUnknownProviderFailsNamingTheVariable() {
        Map<String, String> env = fcmEnv();
        env.put("PUSH_PROVIDER", "sms");

        assertThatThrownBy(() -> new Plugin(env))
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("PUSH_PROVIDER must be fcm or apns");
    }

    @Test
    void theNoArgConstructorReadsTheProcessEnvironmentAndFailsWithoutIt() {
        // the build environment sets none of the push variables
        assertThat(System.getenv("PUSH_PROVIDER")).isNull();

        assertThatThrownBy(EnvPushNotificationsPlugin::new)
                .isInstanceOf(PushNotificationsException.class)
                .hasMessageContaining("PUSH_PROVIDER");
    }

    @Test
    void anEngineThatRegistersTheSubclassWithoutPropertiesSendsThroughTheProviderOfTheEnvironment() {
        wireMock.resetAll();
        wireMock.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse().withStatus(200).withBody("{\"access_token\":\"ya29.t\",\"expires_in\":3600}")));
        wireMock.stubFor(post(urlEqualTo("/v1/projects/" + TestSupport.PROJECT + "/messages:send"))
                .willReturn(aResponse().withStatus(200).withBody("{\"name\":\"projects/p/messages/1\"}")));
        ENV.clear();
        ENV.putAll(fcmEnv());
        ENV.put("PUSH_TEST_BASE_URL", TestSupport.base(wireMock));

        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("push-env-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        SharedEnginePlugin plugin = new SharedEnginePlugin();
        configuration.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            BpmnModelInstance model = Bpmn.createExecutableProcess("envPush")
                    .operatonHistoryTimeToLive(1)
                    .startEvent()
                    .serviceTask("send")
                    .operatonClass(PushSendDelegate.class)
                    .operatonInputParameter("body", "hello")
                    .operatonInputParameter("tokens", "device-1")
                    .endEvent()
                    .done();
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance("envPush.bpmn", model)
                    .deploy();

            var instance = engine.getRuntimeService().startProcessInstanceByKey("envPush");

            assertThat(plugin.getRegistry().names()).containsExactly("default");
            assertThat(wireMock.findAll(
                            postRequestedFor(urlEqualTo("/v1/projects/" + TestSupport.PROJECT + "/messages:send"))
                                    .withHeader("Authorization", equalTo("Bearer ya29.t"))))
                    .hasSize(1);
            assertThat(instance).isNotNull();
        } finally {
            engine.close();
            ENV.clear();
        }
    }
}
