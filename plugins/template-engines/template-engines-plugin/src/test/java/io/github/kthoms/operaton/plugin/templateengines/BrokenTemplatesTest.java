/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.ScriptEvaluationException;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A template that is broken fails the process engine call that evaluates it, with the template language and the
 * library's own message in it, and the engine rolls back: no process instance is left behind.
 */
class BrokenTemplatesTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private Deployment deployment;

    @AfterEach
    void removeDeployment() {
        if (deployment != null) {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    /** Language, broken template, a part of the library's own message, what is broken. */
    static Stream<Arguments> brokenTemplates() {
        return Stream.of(
                Arguments.of(
                        "mustache",
                        "Dear {{customer}}, {{#items}}never closed",
                        "Failed to close 'items' tag",
                        "unclosed section"),
                Arguments.of("velocity", "#if($customer) never closed", "Encountered \"<EOF>\"", "unclosed directive"),
                Arguments.of("velocity", "Dear $nobody", "$nobody", "variable that is not bound"),
                Arguments.of(
                        "thymeleaf",
                        "[# th:each=\"i : ${items}\"]never closed",
                        "An error happened during template parsing",
                        "unclosed element"),
                Arguments.of(
                        "thymeleaf",
                        "Total [[${order.total}]]",
                        "Exception evaluating OGNL",
                        "variable that is not bound"),
                Arguments.of(
                        "thymeleaf-html",
                        "<p th:text=\"${order.total}\">x</p>",
                        "Exception evaluating OGNL",
                        "variable that is not bound"));
    }

    @ParameterizedTest(name = "{0}: {3}")
    @MethodSource("brokenTemplates")
    void failsLoudly(String language, String template, String libraryMessage, String description) {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("process.bpmn", Processes.scriptTaskProcess(language, template))
                .deploy();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables()))
                .isInstanceOf(ScriptEvaluationException.class)
                .hasMessageContaining(language + " template failed")
                .hasStackTraceContaining(libraryMessage)
                .satisfies(e -> assertThat(e.getCause())
                        .as("the JSR 223 exception of the template engine")
                        .isInstanceOf(javax.script.ScriptException.class)
                        .hasCauseInstanceOf(RuntimeException.class));
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the failed start is rolled back")
                .isZero();
    }

    /** Language, a valid template, a broken template: the broken one is the input or the output of a user task. */
    static Stream<Arguments> brokenMappings() {
        return Stream.of(
                Arguments.of("mustache", "Dear {{customer}}", "{{#items}}never closed"),
                Arguments.of("velocity", "Dear $customer", "Dear $nobody"),
                Arguments.of("thymeleaf", "Dear [[${customer}]]", "Total [[${order.total}]]"),
                Arguments.of(
                        "thymeleaf-html", "<p th:text=\"${customer}\">x</p>", "<p th:text=\"${order.total}\">x</p>"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenMappings")
    void aBrokenInputMappingFailsTheStartOfTheTaskAndRollsTheProcessStartBack(
            String language, String valid, String broken) {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("process.bpmn", Processes.inputOutputProcess(language, broken, valid))
                .deploy();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables()))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining(language + " template");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the failed start is rolled back")
                .isZero();
        assertThat(engine.getTaskService().createTaskQuery().count())
                .as("no task is left behind")
                .isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenMappings")
    void aBrokenOutputMappingFailsTheCompletionOfTheTaskAndRollsItBack(String language, String valid, String broken) {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("process.bpmn", Processes.inputOutputProcess(language, valid, broken))
                .deploy();
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, Processes.orderVariables());
        Task review = engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getTaskService().complete(review.getId()))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining(language + " template");

        assertThat(engine.getTaskService()
                        .createTaskQuery()
                        .taskId(review.getId())
                        .count())
                .as("the task is still there: the completion is rolled back")
                .isOne();
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "mailOut"))
                .as("the output parameter is not set")
                .isNull();
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .active()
                        .count())
                .isOne();

        // the engine runs the output mapping when it cancels the task as well, so the broken one is skipped for the
        // clean-up: that is the engine's rule, not the extension's
        engine.getRuntimeService().deleteProcessInstance(instance.getId(), "test clean-up", true, true, true, true);
    }

    @Test
    void theMessageOfAFailureCarriesNoVariableValue() {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString("process.bpmn", Processes.scriptTaskProcess("thymeleaf", "[[${secret * 2}]]"))
                .deploy();

        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(Processes.PROCESS_KEY, Map.of("secret", "TOP-SECRET-VALUE")))
                .isInstanceOf(ScriptEvaluationException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("TOP-SECRET-VALUE"))
                .hasStackTraceContaining("NumberFormatException");
    }

    @Test
    void anUnknownTemplateResourceFails() {
        deployment = engine.getRepositoryService()
                .createDeployment()
                .addString(
                        "process.bpmn",
                        Processes.scriptTaskProcess(TemplateCase.MUSTACHE, Processes.Source.DEPLOYMENT)
                                .replace("order-confirmation.mustache", "missing.mustache"))
                .deploy();

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey(Processes.PROCESS_KEY, Map.of()))
                .isInstanceOf(ProcessEngineException.class)
                .hasStackTraceContaining("missing.mustache");
    }
}
