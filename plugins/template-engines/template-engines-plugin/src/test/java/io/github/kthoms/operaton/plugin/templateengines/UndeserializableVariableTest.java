/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A process variable that cannot be deserialized fails only the template that reads it: every engine reads the
 * variables of the scope by name, when the template asks, so a template that does not use the variable renders.
 */
class UndeserializableVariableTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    /** Serializes fine, and fails when it is read back: the stand-in for a class that is not on the class path. */
    static final class Poison implements Serializable {
        private static final long serialVersionUID = 1L;

        private void readObject(ObjectInputStream in) throws IOException {
            throw new IOException("poison variable: cannot be deserialized");
        }
    }

    private Deployment deployment;

    @AfterEach
    void removeDeployment() {
        if (deployment != null) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    private static Map<String, Object> variablesWithAPoisonVariable() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new Poison());
        }
        Map<String, Object> variables = Processes.orderVariables();
        variables.put(
                "poison",
                Variables.serializedObjectValue(Base64.getEncoder().encodeToString(bytes.toByteArray()))
                        .serializationDataFormat(Variables.SerializationDataFormats.JAVA)
                        .objectTypeName(Poison.class.getName())
                        .create());
        return variables;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(TemplateCase.class)
    void aTemplateThatDoesNotUseTheVariableRendersWhileTheScopeHoldsOne(TemplateCase template) throws IOException {
        deployment = Processes.deploy(
                engine.getRepositoryService(), Processes.scriptTaskProcess(template, Processes.Source.INLINE));
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(Processes.PROCESS_KEY, variablesWithAPoisonVariable());

        assertThatThrownBy(() -> engine.getRuntimeService().getVariable(instance.getId(), "poison"))
                .as("the variable cannot be read")
                .isInstanceOf(ProcessEngineException.class);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "body"))
                .isEqualTo(template.expected);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{{poison}}", "$poison", "[[${poison}]]"})
    void aTemplateThatReadsTheVariableFailsLoudly(String template) throws IOException {
        String language = template.startsWith("{{") ? "mustache" : template.startsWith("$") ? "velocity" : "thymeleaf";
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("process.bpmn", Processes.scriptTaskProcess(language, template))
                .deploy();
        Map<String, Object> variables = variablesWithAPoisonVariable();

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, variables))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("poison variable: cannot be deserialized");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the failed start is rolled back")
                .isZero();
    }
}
