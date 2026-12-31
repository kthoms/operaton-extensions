/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit (CFG-9) inside a real engine: a delegate's text result up to the limit is a string
 * variable, one character more a JSON object value that reads back as the same text; without Spin, an operation
 * whose repeat differs is refused before the call when a user id might not fit.
 */
class StringVariableLimitEngineTest {

    private final StubKeycloak stub = new StubKeycloak();
    private final List<ProcessEngine> engines = new ArrayList<>();

    @AfterEach
    void stop() {
        engines.forEach(ProcessEngine::close);
        stub.close();
    }

    private ProcessEngine engine(int limit, boolean spin) {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl(stub.url());
        config.setRealm("acme");
        config.setClientId("operaton");
        config.setClientSecret("stub-secret");
        KeycloakAdminPlugin plugin = new KeycloakAdminPlugin();
        plugin.setConnections(Map.of("stub", config));
        plugin.setStringVariableLimit(limit);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = "keycloak-limit-" + UUID.randomUUID();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        ProcessEngine engine = configuration.buildProcessEngine();
        engines.add(engine);
        deploy(engine, "find", "UserFindDelegate", "username", "ada");
        deploy(engine, "create", "UserCreateDelegate", "username", "ada");
        return engine;
    }

    private static void deploy(ProcessEngine engine, String key, String delegate, String parameter, String value) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        key + ".bpmn",
                        Bpmn.createExecutableProcess(key)
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .serviceTask()
                                .operatonClass("io.github.kthoms.operaton.connector.keycloakadmin.delegate." + delegate)
                                .operatonInputParameter(parameter, value)
                                .endEvent()
                                .done())
                .deploy();
    }

    /** A find answer whose user JSON, as the connector writes it back, is exactly {@code length} characters. */
    private static String userOfLength(int length) {
        String prefix = "{\"id\":\"u-1\",\"username\":\"ada\",\"enabled\":true,\"emailVerified\":false,\"note\":\"";
        String suffix = "\"}";
        return "[" + prefix + "n".repeat(length - prefix.length() - suffix.length()) + suffix + "]";
    }

    @ParameterizedTest(name = "limit {0}: {1} characters stored as a string: {2}")
    @CsvSource({"2000, 2000, true", "2000, 2001, false", "4000, 4000, true", "4000, 4001, false"})
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(int limit, int length, boolean string) {
        ProcessEngine engine = engine(limit, true);
        String answer = userOfLength(length);
        stub.then(200, answer);

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("find");

        String expected = answer.substring(1, answer.length() - 1);
        TypedValue stored = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("keycloakUserJson")
                .singleResult()
                .getTypedValue();
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    @Test
    void withoutSpinACreateIsRefusedBeforeTheCallWhenAUserIdMightNotFit() {
        ProcessEngine engine = engine(100, false);

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("create"))
                .hasMessageContaining(
                        "Refused the Keycloak Admin operation 'keycloak-admin-user-create' before the call")
                .hasMessageContaining("raise the string-variable-limit to at least 255");
        assertThat(stub.requests).isEmpty();
    }

    @Test
    void withoutSpinACreateRunsWhenTheLimitFitsAUserId() {
        ProcessEngine engine = engine(255, false);
        stub.then(201, null, "Location", stub.url() + "/admin/realms/acme/users/u-9");

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("create");

        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("keycloakUserId")
                        .singleResult()
                        .getValue())
                .isEqualTo("u-9");
    }
}
