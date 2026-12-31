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
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link
 * EnvKeycloakAdminPlugin} works with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest {

    private final StubKeycloak stub = new StubKeycloak();

    @AfterEach
    void stop() {
        stub.close();
    }

    private static ProcessEngine engine(ProcessEnginePlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("keycloak-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        return configuration.buildProcessEngine();
    }

    @Test
    void theDocumentedSubclassServesConnectorsWithNoPropertySet() {
        UnaryOperator<String> env = name -> Map.of(
                        "KEYCLOAK_URL", stub.url(),
                        "KEYCLOAK_REALM", "acme",
                        "KEYCLOAK_CLIENT_ID", "operaton",
                        "KEYCLOAK_CLIENT_SECRET", "stub-secret")
                .get(name);
        stub.then(200, "[{\"id\":\"u-1\",\"username\":\"ada\",\"enabled\":true,\"emailVerified\":false}]");
        ProcessEngine engine = engine(new EnvKeycloakAdminPlugin(env));
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addModelInstance(
                            "shared.bpmn",
                            Bpmn.createExecutableProcess("shared")
                                    .operatonHistoryTimeToLive(1)
                                    .startEvent()
                                    .serviceTask()
                                    .operatonClass(
                                            "io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserFindDelegate")
                                    .operatonInputParameter("username", "ada")
                                    .endEvent()
                                    .done())
                    .deploy();

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("shared");

            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("keycloakUserId")
                            .singleResult()
                            .getValue())
                    .isEqualTo("u-1");
            assertThat(stub.requests)
                    .singleElement()
                    .asString()
                    .startsWith("GET /admin/realms/acme/users?")
                    .contains("username=ada", "exact=true");
        } finally {
            engine.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvKeycloakAdminPlugin(name -> null)))
                .hasStackTraceContaining("Keycloak connection 'default': server-url is required");
    }
}
