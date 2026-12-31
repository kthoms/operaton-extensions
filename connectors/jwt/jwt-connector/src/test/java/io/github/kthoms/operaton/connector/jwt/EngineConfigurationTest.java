/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * Engines built in code, as an application or a bpm-platform / shared-engine installation does: a
 * bad key configuration refuses the start, a missing plugin fails the call with an explanation, the
 * plugin is found inside a composite plugin, and a plugin subclass that sets its own configuration
 * works registered without any property (README, "Shared engine").
 */
class EngineConfigurationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private static ProcessEngine build(ProcessEnginePlugin... plugins) {
        String name = "jwt-config-" + COUNTER.incrementAndGet();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> list = new ArrayList<>();
        list.add(new ConnectProcessEnginePlugin());
        list.addAll(List.of(plugins));
        configuration.setProcessEnginePlugins(list);
        return configuration.buildProcessEngine();
    }

    private static String signWithSharedKey(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/jwt-delegate.bpmn")
                .deploy();
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey("jwt-delegate-sign", Map.of("claimsText", "{\"sub\":\"s\"}"));
        return (String) engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("outboundToken")
                .singleResult()
                .getValue();
    }

    private static JwtPlugin plugin(Map<String, JwtKeyConfig> keys) {
        JwtPlugin plugin = new JwtPlugin();
        plugin.setKeys(keys);
        return plugin;
    }

    /** What a shared engine (bpm-platform) registers by class name in bpm-platform.xml: no properties. */
    public static final class SharedEngineJwtPlugin extends JwtPlugin {
        public SharedEngineJwtPlugin() {
            JwtKeyConfig shared = new JwtKeyConfig();
            shared.setSecret(TestKeys.SECRET); // in production: System.getenv("JWT_SHARED_SECRET")
            shared.setAlgorithms(List.of("HS256"));
            setKeys(Map.of("shared", shared));
            setStringVariableLimit(1500);
        }
    }

    @Test
    void aPluginSubclassThatSetsItsConfigurationWorksRegisteredWithoutProperties() throws Exception {
        SharedEngineJwtPlugin plugin = new SharedEngineJwtPlugin();
        ProcessEngine engine = build(plugin);
        try {
            String token = signWithSharedKey(engine);
            assertThat(SignedJWT.parse(token).verify(new MACVerifier(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8))))
                    .isTrue();
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(1500);
            assertThat(plugin.getRegistry().names()).containsExactly("shared");
        } finally {
            engine.close();
        }
    }

    @Test
    void thePluginIsFoundInsideACompositePlugin() {
        ProcessEngine engine = build(new CompositeProcessEnginePlugin(new SharedEngineJwtPlugin()));
        try {
            assertThat(signWithSharedKey(engine)).contains(".");
        } finally {
            engine.close();
        }
    }

    @Test
    void anEngineWithoutThePluginFailsTheCallWithAnExplanation() {
        ProcessEngine engine = build();
        try {
            assertThatThrownBy(() -> signWithSharedKey(engine))
                    .isInstanceOf(JwtConnectorException.class)
                    .hasMessageContaining("JwtPlugin is not registered with process engine 'jwt-config-")
                    .hasMessageContaining("add it to the engine's processEnginePlugins");
        } finally {
            engine.close();
        }
    }

    @Test
    void aBadKeyConfigurationRefusesTheEngineStart() {
        JwtKeyConfig confused = new JwtKeyConfig();
        confused.setPem(TestKeys.pem(TestKeys.RSA.getPublic()));
        confused.setAlgorithms(List.of("HS256"));
        assertThatThrownBy(() -> build(plugin(Map.of("partner", confused))))
                .hasStackTraceContaining("JwtConnectorException")
                .hasStackTraceContaining("operaton.extensions.connector.jwt.keys.partner.algorithms: HS256 needs a"
                        + " shared secret, not an RSA key");
        JwtKeyConfig none = new JwtKeyConfig();
        none.setSecret(TestKeys.SECRET);
        none.setAlgorithms(List.of("none"));
        assertThatThrownBy(() -> build(plugin(Map.of("k", none)))).hasStackTraceContaining("none is refused");
    }

    @Test
    void closingThePluginClosesTheRegistryItCreated() {
        SharedEngineJwtPlugin plugin = new SharedEngineJwtPlugin();
        ProcessEngine engine = build(plugin);
        JwtKeyRegistry registry = plugin.getRegistry();
        engine.close();
        plugin.close();
        assertThatThrownBy(() -> registry.execute("decode", Map.of("jwt", "a.b.c"), true))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("closed");
    }
}
