/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.jwt.JwtKeyConfig;
import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;
import io.github.kthoms.operaton.connector.jwt.JwtPlugin;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtDecodeDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtDecryptDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtEncryptDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtSignDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtVerifyDelegate;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class JwtAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.jwt.";
    /** A throwaway HMAC secret of 32 bytes: not a credential. */
    private static final String SECRET = "throwaway-test-secret-0123456789";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(JwtAutoConfiguration.class));

    @Test
    void bindsEveryKeyPropertyAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(
                        PREFIX + "default-key=outbound",
                        PREFIX + "string-variable-limit=4000",
                        PREFIX + "keys.outbound.secret=" + SECRET,
                        PREFIX + "keys.outbound.algorithms=HS256",
                        PREFIX + "keys.outbound.key-id=out-1",
                        PREFIX + "keys.outbound.issuer=https://operaton.example",
                        PREFIX + "keys.outbound.audience=partner,backup",
                        PREFIX + "keys.outbound.allowed-types=JWT,at+jwt",
                        PREFIX + "keys.outbound.require-expiration=false",
                        PREFIX + "keys.outbound.clock-skew=30s",
                        PREFIX + "keys.outbound.token-lifetime=2m",
                        PREFIX + "keys.outbound.max-token-lifetime=1h",
                        PREFIX + "keys.partner.jwks-url=https://partner.example/.well-known/jwks.json",
                        PREFIX + "keys.partner.algorithms=ES256,RS256",
                        PREFIX + "keys.partner.issuer=https://partner.example",
                        PREFIX + "keys.partner.audience=operaton",
                        PREFIX + "keys.partner.request-timeout=5s",
                        PREFIX + "keys.partner.jwks-cache-ttl=10m",
                        PREFIX + "keys.partner.jwks-refresh-min-interval=1m",
                        PREFIX + "keys.test.jwks-url=http://localhost:8089/jwks",
                        PREFIX + "keys.test.algorithms=ES256",
                        PREFIX + "keys.test.allow-insecure-http=true",
                        PREFIX + "keys.test.allow-any-issuer=true",
                        PREFIX + "keys.test.allow-any-audience=true",
                        PREFIX
                                + "keys.sealed.jwk={\"kty\":\"oct\",\"k\":\"dGhyb3dhd2F5LWFlczI1Ni1rZXktMDEyMzQ1Njc4OXg\"}",
                        PREFIX + "keys.sealed.algorithms=dir",
                        PREFIX + "keys.sealed.encryption-methods=A256GCM")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(JwtPlugin.class)
                            .hasSingleBean(JwtSignDelegate.class)
                            .hasSingleBean(JwtVerifyDelegate.class)
                            .hasSingleBean(JwtEncryptDelegate.class)
                            .hasSingleBean(JwtDecryptDelegate.class)
                            .hasSingleBean(JwtDecodeDelegate.class)
                            .hasBean("jwtSignDelegate")
                            .hasBean("jwtVerifyDelegate")
                            .hasBean("jwtEncryptDelegate")
                            .hasBean("jwtDecryptDelegate")
                            .hasBean("jwtDecodeDelegate");
                    JwtKeyRegistry registry = context.getBean(JwtKeyRegistry.class);
                    assertThat(registry.names()).containsExactly("outbound", "partner", "test", "sealed");
                    assertThat(registry.stringVariableLimit()).isEqualTo(4000);
                    JwtProperties properties = context.getBean(JwtProperties.class);
                    assertThat(properties.getDefaultKey()).isEqualTo("outbound");
                    JwtKeyConfig outbound = properties.getKeys().get("outbound");
                    assertThat(outbound.getSecret()).isEqualTo(SECRET);
                    assertThat(outbound.getAlgorithms()).containsExactly("HS256");
                    assertThat(outbound.getKeyId()).isEqualTo("out-1");
                    assertThat(outbound.getIssuer()).isEqualTo("https://operaton.example");
                    assertThat(outbound.getAudience()).containsExactly("partner", "backup");
                    assertThat(outbound.getAllowedTypes()).containsExactly("JWT", "at+jwt");
                    assertThat(outbound.isRequireExpiration()).isFalse();
                    assertThat(outbound.getClockSkew()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(outbound.getTokenLifetime()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(outbound.getMaxTokenLifetime()).isEqualTo(Duration.ofHours(1));
                    assertThat(outbound.toString()).doesNotContain(SECRET);
                    JwtKeyConfig partner = properties.getKeys().get("partner");
                    assertThat(partner.getJwksUrl()).isEqualTo("https://partner.example/.well-known/jwks.json");
                    assertThat(partner.getRequestTimeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(partner.getJwksCacheTtl()).isEqualTo(Duration.ofMinutes(10));
                    assertThat(partner.getJwksRefreshMinInterval()).isEqualTo(Duration.ofMinutes(1));
                    assertThat(partner.isAllowInsecureHttp()).isFalse();
                    assertThat(partner.isRequireExpiration()).isTrue();
                    assertThat(partner.getClockSkew()).isEqualTo(Duration.ofSeconds(60));
                    assertThat(properties.getKeys().get("test").isAllowInsecureHttp())
                            .isTrue();
                    assertThat(properties.getKeys().get("test").isAllowAnyIssuer())
                            .isTrue();
                    assertThat(properties.getKeys().get("test").isAllowAnyAudience())
                            .isTrue();
                    assertThat(partner.isAllowAnyIssuer()).isFalse();
                    assertThat(partner.isAllowAnyAudience()).isFalse();
                    JwtKeyConfig sealed = properties.getKeys().get("sealed");
                    assertThat(sealed.getJwk()).startsWith("{\"kty\":\"oct\"");
                    assertThat(sealed.getEncryptionMethods()).containsExactly("A256GCM");
                });
    }

    @Test
    void theAutoConfiguredPluginServesTheDelegatesOfAnEngine() {
        runner.withPropertyValues(PREFIX + "keys.shared.secret=" + SECRET, PREFIX + "keys.shared.algorithms=HS256")
                .run(context -> {
                    StandaloneInMemProcessEngineConfiguration configuration =
                            new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("jwt-starter");
                    configuration.setJdbcUrl("jdbc:h2:mem:jwt-starter;DB_CLOSE_DELAY=1000");
                    configuration.setDatabaseSchemaUpdate("true");
                    configuration.setJobExecutorActivate(false);
                    configuration.setHistory("full");
                    configuration.setProcessEnginePlugins(
                            List.of(new ConnectProcessEnginePlugin(), context.getBean(JwtPlugin.class)));
                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        BpmnModelInstance model = Bpmn.createExecutableProcess("starter-sign")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .serviceTask("sign")
                                .operatonClass(JwtSignDelegate.class)
                                .operatonInputParameter("claims", "{\"sub\":\"starter\"}")
                                .serviceTask("verify")
                                .operatonClass(JwtVerifyDelegate.class)
                                .operatonInputParameter("jwt", "${jwtToken}")
                                .operatonInputParameter("resultPrefix", "checked")
                                .endEvent()
                                .done();
                        engine.getRepositoryService()
                                .createDeployment()
                                .addModelInstance("starter-sign.bpmn", model)
                                .deploy();
                        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("starter-sign");
                        Map<String, Object> values = Map.of(
                                "subject", variable(engine, instance, "checkedSubject"),
                                "verified", variable(engine, instance, "checkedVerified"));
                        assertThat(values).containsEntry("subject", "starter").containsEntry("verified", true);
                    } finally {
                        engine.close();
                    }
                });
    }

    private static Object variable(ProcessEngine engine, ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    void refusesToStartWithAnInsecureAlgorithm() {
        runner.withPropertyValues(PREFIX + "keys.a.secret=" + SECRET, PREFIX + "keys.a.algorithms=none")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "operaton.extensions.connector.jwt.keys.a.algorithms: none is refused"));
    }

    @Test
    void refusesToStartWithAPlainHttpJwksUrl() {
        runner.withPropertyValues(
                        PREFIX + "keys.a.jwks-url=http://partner.example/jwks", PREFIX + "keys.a.algorithms=ES256")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("keys.a.jwks-url must be https"));
    }

    @Test
    void refusesToStartWithAJwksUrlWithoutIssuerAndAudience() {
        runner.withPropertyValues(
                        PREFIX + "keys.a.jwks-url=https://partner.example/jwks", PREFIX + "keys.a.algorithms=ES256")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("keys.a.issuer is required with jwks-url"));
        runner.withPropertyValues(
                        PREFIX + "keys.a.jwks-url=https://partner.example/jwks",
                        PREFIX + "keys.a.algorithms=ES256",
                        PREFIX + "keys.a.issuer=https://partner.example")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("keys.a.audience is required with jwks-url"));
    }

    @Test
    void refusesToStartWithAStringVariableLimitAbove4000() {
        runner.withPropertyValues(PREFIX + "string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void startsWithoutKeysForDecodeOnly() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(JwtKeyRegistry.class).names()).isEmpty();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(JwtKeyRegistry.class)
                        .doesNotHaveBean(JwtPlugin.class));
    }
}
