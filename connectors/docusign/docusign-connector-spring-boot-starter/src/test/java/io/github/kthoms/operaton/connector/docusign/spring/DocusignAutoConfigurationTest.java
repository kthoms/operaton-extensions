/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.docusign.DocusignConfig;
import io.github.kthoms.operaton.connector.docusign.DocusignPlugin;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** Property binding (one assertion per property), the switches, the conditional beans, the endpoint and the plugin. */
class DocusignAutoConfigurationTest {

    private static final String PREFIX = DocusignProperties.PREFIX + ".";
    private static final String KEY = privateKeyPem();
    private static final String ACCOUNT = "11111111-2222-3333-4444-555555555555";

    private static String privateKeyPem() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return "-----BEGIN PRIVATE KEY-----\n"
                    + Base64.getMimeEncoder()
                            .encodeToString(
                                    generator.generateKeyPair().getPrivate().getEncoded())
                    + "\n-----END PRIVATE KEY-----";
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String[] required() {
        return new String[] {
            PREFIX + "account-id=" + ACCOUNT,
            PREFIX + "integration-key=ik",
            PREFIX + "user-id=uid",
            PREFIX + "private-key=" + KEY.replace("\n", "\\n")
        };
    }

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocusignAutoConfiguration.class));

    private final WebApplicationContextRunner webRunner =
            new WebApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocusignAutoConfiguration.class));

    @Test
    void registersThePluginAndBindsTheDefaults() {
        runner.withPropertyValues(required()).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DocusignPlugin.class).hasBean("docusignPlugin");
            DocusignProperties p = context.getBean(DocusignProperties.class);
            assertThat(p.isEnabled()).isTrue();
            assertThat(p.getEnvironment()).isEqualTo(DocusignConfig.Environment.DEMO);
            assertThat(p.getAllowedHosts()).containsExactly("*.docusign.net", "*.docusign.com");
            assertThat(p.isAllowInsecureHttp()).isFalse();
            assertThat(p.getConnect().isEnabled()).isFalse();
            assertThat(context.getBean(DocusignPlugin.class).getConfig().getConnectTimeout())
                    .isEqualTo(Duration.ofSeconds(5));
        });
    }

    @Test
    void bindsEveryProperty() {
        List<String> values = new java.util.ArrayList<>(List.of(required()));
        values.addAll(List.of(
                PREFIX + "environment=production",
                PREFIX + "auth-host=auth.docusign.com",
                PREFIX + "base-uri=https://eu.docusign.net",
                PREFIX + "allowed-hosts=*.docusign.net,eu.example.test",
                PREFIX + "allow-insecure-http=true",
                PREFIX + "connect-timeout=PT1S",
                PREFIX + "request-timeout=PT2S",
                PREFIX + "max-call-duration=PT3S",
                PREFIX + "max-retries=4",
                PREFIX + "max-retry-wait=PT5S",
                PREFIX + "retry-delay=PT0.2S",
                PREFIX + "max-document-bytes=1234",
                PREFIX + "string-variable-limit=1500",
                PREFIX + "connect.enabled=true",
                PREFIX + "connect.path=/hooks/docusign",
                PREFIX + "connect.hmac-keys=k1,k2",
                PREFIX + "connect.tolerance=PT6H",
                PREFIX + "connect.max-body-bytes=4096",
                PREFIX + "connect.message-prefix=sign-",
                PREFIX + "connect.envelope-id-variable=envId",
                PREFIX + "connect.status-variable=envStatus"));
        runner.withPropertyValues(values.toArray(String[]::new)).run(context -> {
            assertThat(context).hasNotFailed();
            DocusignConfig c = context.getBean(DocusignPlugin.class).getConfig();
            assertThat(c.getAccountId()).isEqualTo(ACCOUNT);
            assertThat(c.getIntegrationKey()).isEqualTo("ik");
            assertThat(c.getUserId()).isEqualTo("uid");
            assertThat(c.toString()).contains("privateKey=***");
            assertThat(c.getEnvironment()).isEqualTo(DocusignConfig.Environment.PRODUCTION);
            assertThat(c.getAuthHost()).isEqualTo("auth.docusign.com");
            assertThat(c.getBaseUri()).isEqualTo("https://eu.docusign.net");
            assertThat(c.getAllowedHosts()).containsExactly("*.docusign.net", "eu.example.test");
            assertThat(c.isAllowInsecureHttp()).isTrue();
            assertThat(c.getConnectTimeout()).isEqualTo(Duration.ofSeconds(1));
            assertThat(c.getRequestTimeout()).isEqualTo(Duration.ofSeconds(2));
            assertThat(c.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(3));
            assertThat(c.getMaxRetries()).isEqualTo(4);
            assertThat(c.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(5));
            assertThat(c.getRetryDelay()).isEqualTo(Duration.ofMillis(200));
            assertThat(c.getMaxDocumentBytes()).isEqualTo(1234);
            assertThat(c.getStringVariableLimit()).isEqualTo(1500);
            assertThat(c.getConnectHmacKeyCount()).isEqualTo(2);
            assertThat(c.getConnectTolerance()).isEqualTo(Duration.ofHours(6));
            assertThat(c.isConnectAllowReplay()).isFalse();
            assertThat(c.getConnectMaxBodyBytes()).isEqualTo(4096);
            assertThat(c.getMessagePrefix()).isEqualTo("sign-");
            assertThat(c.getEnvelopeIdVariable()).isEqualTo("envId");
            assertThat(c.getStatusVariable()).isEqualTo("envStatus");
            assertThat(context.getBean(DocusignProperties.class).getConnect().getPath())
                    .isEqualTo("/hooks/docusign");
        });
    }

    @Test
    void theReplayCheckIsTurnedOffOnlyWithTheOptIn() {
        String[] optIn = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(required()),
                        java.util.stream.Stream.of(
                                PREFIX + "connect.tolerance=PT0S", PREFIX + "connect.allow-replay=true"))
                .toArray(String[]::new);
        runner.withPropertyValues(optIn).run(context -> {
            assertThat(context).hasNotFailed();
            DocusignConfig c = context.getBean(DocusignPlugin.class).getConfig();
            assertThat(c.isConnectAllowReplay()).isTrue();
            assertThat(c.getConnectTolerance()).isZero();
            assertThat(c.validate()).isSameAs(c);
        });
        String[] noOptIn = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(required()),
                        java.util.stream.Stream.of(PREFIX + "connect.tolerance=PT0S"))
                .toArray(String[]::new);
        runner.withPropertyValues(noOptIn).run(context -> {
            DocusignPlugin plugin = context.getBean(DocusignPlugin.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(engineConfiguration(plugin)::buildProcessEngine)
                    .hasStackTraceContaining("set connect.allow-replay=true");
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(DocusignPlugin.class);
        });
    }

    @Test
    void aValueOfTheWrongTypeFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled"));
        runner.withPropertyValues(PREFIX + "environment=staging")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "environment"));
    }

    @Test
    void theLimitsAreCheckedAtStartupAndTheMessageNamesTheProperty() {
        String[] tooBig = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(required()),
                        java.util.stream.Stream.of(PREFIX + "connect.max-body-bytes=" + (16 * 1024 * 1024 + 1)))
                .toArray(String[]::new);
        runner.withPropertyValues(tooBig).run(context -> {
            DocusignPlugin plugin = context.getBean(DocusignPlugin.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(engineConfiguration(plugin)::buildProcessEngine)
                    .hasStackTraceContaining("connect.max-body-bytes must be 1 to 16777216");
        });
        String[] shortCall = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(required()),
                        java.util.stream.Stream.of(
                                PREFIX + "request-timeout=PT30S", PREFIX + "max-call-duration=PT10S"))
                .toArray(String[]::new);
        runner.withPropertyValues(shortCall).run(context -> {
            DocusignPlugin plugin = context.getBean(DocusignPlugin.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(engineConfiguration(plugin)::buildProcessEngine)
                    .hasStackTraceContaining("max-call-duration must be at least request-timeout");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DocusignPlugin.class);
            assertThat(context.getBean(DocusignPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void missingSettingsStopTheEngineAtStartupNotTheContext() {
        runner.run(context -> {
            DocusignPlugin plugin = context.getBean(DocusignPlugin.class);
            ProcessEngineConfigurationImpl configuration = engineConfiguration(plugin);
            org.assertj.core.api.Assertions.assertThatThrownBy(configuration::buildProcessEngine)
                    .hasStackTraceContaining("account-id is required")
                    .hasStackTraceContaining("private-key is required");
        });
    }

    @Test
    void theConnectEndpointExistsOnlyWhenEnabledInAWebApplication() {
        webRunner
                .withPropertyValues(required())
                .run(context -> assertThat(context).doesNotHaveBean(DocusignConnectController.class));
        runner.withPropertyValues(required())
                .withPropertyValues(PREFIX + "connect.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(DocusignConnectController.class));
        webRunner
                .withPropertyValues(required())
                .withPropertyValues(PREFIX + "connect.enabled=true", PREFIX + "connect.hmac-keys=k")
                .run(context -> assertThat(context).hasSingleBean(DocusignConnectController.class));
    }

    @Test
    void theEndpointWithoutHmacKeysStopsTheStartupAndNamesTheProperties() {
        webRunner
                .withPropertyValues(required())
                .withPropertyValues(PREFIX + "connect.enabled=true")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "connect.hmac-keys is empty")
                        .hasStackTraceContaining(PREFIX + "connect.enabled=true"));
    }

    @Test
    void aStatusVariableTheDelegatesWriteStopsTheEngineAtStartup() {
        runner.withPropertyValues(required())
                .withPropertyValues(PREFIX + "connect.status-variable=docusignStatus")
                .run(context -> {
                    DocusignPlugin plugin = context.getBean(DocusignPlugin.class);
                    org.assertj.core.api.Assertions.assertThatThrownBy(engineConfiguration(plugin)::buildProcessEngine)
                            .hasStackTraceContaining("connect.status-variable must not be 'docusignStatus'");
                });
    }

    @Test
    void theEndpointVerifiesBeforeItCorrelatesAndCapsTheBody() {
        String[] properties = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(required()),
                        java.util.stream.Stream.of(
                                PREFIX + "connect.enabled=true",
                                PREFIX + "connect.hmac-keys=starter-key",
                                PREFIX + "connect.max-body-bytes=512"))
                .toArray(String[]::new);
        webRunner.withPropertyValues(properties).run(context -> {
            DocusignPlugin plugin = context.getBean(DocusignPlugin.class);
            DocusignConnectController controller = context.getBean(DocusignConnectController.class);

            // before the engine is built there is no handler: 503, not a stack trace
            ch.qos.logback.classic.Logger log =
                    (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(DocusignConnectController.class);
            ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                    new ch.qos.logback.core.read.ListAppender<>();
            appender.start();
            log.addAppender(appender);
            try {
                assertThat(controller.receive(post("{}", null)).getStatusCode().value())
                        .isEqualTo(503);
            } finally {
                log.detachAppender(appender);
            }
            assertThat(appender.list).singleElement().satisfies(e -> {
                assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                assertThat(e.getFormattedMessage()).contains("503");
            });

            ProcessEngine engine = engineConfiguration(plugin).buildProcessEngine();
            try {
                String body = "{\"event\":\"envelope-completed\",\"generatedDateTime\":\"" + Instant.now()
                        + "\",\"data\":{\"envelopeId\":\"99999999-8888-7777-6666-555555555555\"}}";
                ResponseEntity<String> noSignature = controller.receive(post(body, null));
                assertThat(noSignature.getStatusCode().value()).isEqualTo(401);
                ResponseEntity<String> wrong = controller.receive(post(body, sign("other-key", body)));
                assertThat(wrong.getStatusCode().value()).isEqualTo(403);
                ResponseEntity<String> unknown = controller.receive(post(body, sign("starter-key", body)));
                assertThat(unknown.getStatusCode().value()).isEqualTo(404);
                assertThat(unknown.getBody()).contains("unknown_envelope");
                String big = body + " ".repeat(513 - body.length());
                assertThat(controller
                                .receive(post(big, sign("starter-key", big)))
                                .getStatusCode()
                                .value())
                        .isEqualTo(413);
            } finally {
                engine.close();
            }
        });
    }

    private static MockHttpServletRequest post(String body, String signature) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/operaton-docusign/connect");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) {
            request.addHeader("X-DocuSign-Signature-1", signature);
        }
        return request;
    }

    private static String sign(String key, String body) throws java.security.GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private static ProcessEngineConfigurationImpl engineConfiguration(DocusignPlugin plugin) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("docusign-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration;
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final DocusignPlugin PLUGIN = new DocusignPlugin();

        @Bean
        DocusignPlugin docusignPlugin() {
            return PLUGIN;
        }
    }
}
