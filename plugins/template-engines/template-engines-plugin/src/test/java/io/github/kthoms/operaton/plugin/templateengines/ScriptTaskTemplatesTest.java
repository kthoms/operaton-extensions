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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A script task of each template language renders the order confirmation, from the inline script, from a
 * {@code deployment://} resource and from a {@code classpath://} resource, in a real engine.
 */
class ScriptTaskTemplatesTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private Deployment deployment;

    @AfterEach
    void removeDeployment() {
        if (deployment != null) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    @ParameterizedTest(name = "{0}, {1}")
    @MethodSource("io.github.kthoms.operaton.plugin.templateengines.Processes#matrix")
    void rendersTheTemplateIntoTheResultVariable(TemplateCase template, Source source) {
        deployment = Processes.deploy(engine.getRepositoryService(), Processes.scriptTaskProcess(template, source));

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables());

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "body"))
                .isEqualTo(template.expected);
    }

    /** The context holds {@code execution} and, through it, the services of the engine: a template is trusted code. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "mustache|{{execution.processDefinitionId}}",
                "velocity|$execution.processDefinitionId",
                "thymeleaf|[[${execution.processDefinitionId}]]",
                "velocity|#set($defs = $execution.processEngineServices.repositoryService.createProcessDefinitionQuery())$defs.processDefinitionKey('render').count()",
                "thymeleaf|[[${execution.processEngineServices.repositoryService.createProcessDefinitionQuery().processDefinitionKey('render').count()}]]"
            })
    void aTemplateSeesTheExecutionAndTheServicesOfTheEngine(String language, String template) {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("process.bpmn", Processes.scriptTaskProcess(language, template))
                .deploy();

        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables());

        Object body = engine.getRuntimeService().getVariable(instance.getId(), "body");
        if (template.contains("createProcessDefinitionQuery")) {
            assertThat(body).isEqualTo("1");
        } else {
            assertThat(body).isEqualTo(instance.getProcessDefinitionId());
        }
    }
}
