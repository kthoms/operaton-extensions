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
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * An input parameter and an output parameter of a user task, each a script of every template language (inline,
 * {@code deployment://} and {@code classpath://}), render the order confirmation: the input when the task starts, the
 * output when it completes.
 */
class InputOutputMappingTemplatesTest {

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
    void rendersInputAndOutputParameters(TemplateCase template, Source source) {
        deployment = Processes.deploy(engine.getRepositoryService(), Processes.inputOutputProcess(template, source));
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables());

        Task review = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskDefinitionKey("review")
                .singleResult();
        assertThat(engine.getRuntimeService().getVariableLocal(review.getExecutionId(), "mailIn"))
                .as("input parameter, rendered when the task started")
                .isEqualTo(template.expected);

        engine.getTaskService().complete(review.getId());

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "mailOut"))
                .as("output parameter, rendered when the task completed")
                .isEqualTo(template.expected);
    }
}
