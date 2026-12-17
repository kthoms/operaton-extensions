/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.templateengines.Processes.Source;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The input parameter of a connector is a script of each template language (inline, {@code deployment://} and
 * {@code classpath://}): the connector {@code echo} receives the rendered text, and answers with what it received.
 */
class ConnectorInputTemplatesTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurationResource("operaton-connect.cfg.xml")
            .build();

    private Deployment deployment;

    @AfterEach
    void removeDeployment() {
        if (deployment != null) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("io.github.kthoms.operaton.plugin.templateengines.Processes#matrix")
    void theConnectorReceivesTheRenderedTemplate(TemplateCase template, Source source) {
        deployment = Processes.deploy(engine.getRepositoryService(), Processes.connectorProcess(template, source));

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables());

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "received"))
                .isEqualTo(template.expected);
    }
}
