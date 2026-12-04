/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.mockitohelpers.internal.DelegateExpressionParser;
import io.github.kthoms.operaton.plugin.mockitohelpers.internal.DelegateExpressionParser.Kind;
import io.github.kthoms.operaton.plugin.mockitohelpers.internal.DelegateExpressionParser.Reference;
import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentExecutionListenerMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentJavaDelegateMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentTaskListenerMock;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.impl.mock.Mocks;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** {@code autoMock} registers a mock for every delegate expression of a model. */
@ExtendWith(MockitoHelpersExtension.class)
class AutoMockTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    RuntimeService runtimeService;
    TaskService taskService;

    @TempDir
    Path tempDir;

    @Test
    @Deployment(resources = "bpmn/auto-mock.bpmn")
    void everyDelegateExpressionOfTheModelGetsAMockSoTheProcessRuns() {
        DelegateExpressions.autoMock("bpmn/auto-mock.bpmn");

        assertThat(Mocks.getMocks())
                .containsOnlyKeys(
                        "workDelegate", "workListener", "informDelegate", "announceDelegate", "approveListener");
        assertThat(Mocks.get("workDelegate")).isInstanceOf(FluentJavaDelegateMock.class);
        assertThat(Mocks.get("informDelegate")).isInstanceOf(FluentJavaDelegateMock.class);
        assertThat(Mocks.get("announceDelegate")).isInstanceOf(FluentJavaDelegateMock.class);
        assertThat(Mocks.get("workListener")).isInstanceOf(FluentExecutionListenerMock.class);
        assertThat(Mocks.get("approveListener")).isInstanceOf(FluentTaskListenerMock.class);

        DelegateExpressions.getJavaDelegateMock("workDelegate").onExecutionSetVariable("worked", true);
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("auto-mock");

        assertThat(runtimeService.getVariable(instance.getId(), "worked")).isEqualTo(true);
        assertThat(taskService
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("approve");
        DelegateExpressions.verifyJavaDelegateMock("informDelegate").executed();
        DelegateExpressions.verifyJavaDelegateMock("announceDelegate").executed();
        DelegateExpressions.verifyExecutionListenerMock("workListener").executed();
        DelegateExpressions.verifyTaskListenerMock("approveListener").executed();
    }

    @Test
    void aLeadingSlashIsOptional() {
        DelegateExpressions.autoMock("/bpmn/auto-mock.bpmn");

        assertThat(Mocks.getMocks()).hasSize(5);
    }

    @Test
    void aMissingResourceFailsLoudly() {
        assertThatThrownBy(() -> DelegateExpressions.autoMock("bpmn/missing.bpmn"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("BPMN resource not found on the classpath: /bpmn/missing.bpmn");
    }

    @Test
    void theParserReportsEveryReferenceInDocumentOrderWithItsKind() {
        URL bpmn = getClass().getResource("/bpmn/auto-mock.bpmn");

        assertThat(DelegateExpressionParser.parse(bpmn))
                .containsExactly(
                        new Reference(Kind.JAVA_DELEGATE, "workDelegate"),
                        new Reference(Kind.EXECUTION_LISTENER, "workListener"),
                        new Reference(Kind.JAVA_DELEGATE, "informDelegate"),
                        new Reference(Kind.JAVA_DELEGATE, "announceDelegate"),
                        new Reference(Kind.TASK_LISTENER, "approveListener"));
    }

    @Test
    void modelsOfTheLegacyCamundaNamespaceAreReadToo() {
        URL bpmn = getClass().getResource("/bpmn/legacy-namespace.bpmn");

        assertThat(DelegateExpressionParser.parse(bpmn))
                .containsExactly(
                        new Reference(Kind.JAVA_DELEGATE, "legacyDelegate"),
                        new Reference(Kind.EXECUTION_LISTENER, "legacyListener"));
    }

    @Test
    void aNameUsedAsDelegateAndAsListenerIsRefused() throws IOException {
        URL bpmn = model("""
                <serviceTask id="a" operaton:delegateExpression="${shared}">
                  <extensionElements>
                    <operaton:executionListener event="end" delegateExpression="${shared}" />
                  </extensionElements>
                </serviceTask>""");

        assertThatThrownBy(() -> DelegateExpressions.autoMock(bpmn))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'shared' is used as JAVA_DELEGATE and as EXECUTION_LISTENER")
                .hasMessageContaining("register the mock by hand");
    }

    @Test
    void aNameUsedTwiceForTheSameKindIsRegisteredOnce() throws IOException {
        URL bpmn = model("""
                <serviceTask id="a" operaton:delegateExpression="${shared}" />
                <serviceTask id="b" operaton:delegateExpression="${shared}" />""");

        DelegateExpressions.autoMock(bpmn);
        Object first = Mocks.get("shared");
        DelegateExpressions.autoMock(bpmn);

        assertThat(Mocks.getMocks()).containsOnlyKeys("shared");
        assertThat(first).isInstanceOf(FluentJavaDelegateMock.class);
    }

    @Test
    void aDelegateExpressionThatIsNotABeanNameIsRefused() throws IOException {
        URL bpmn = model("""
                <serviceTask id="callBean" operaton:delegateExpression="${registry.delegate}" />""");

        assertThatThrownBy(() -> DelegateExpressions.autoMock(bpmn))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("delegateExpression '${registry.delegate}' of <serviceTask id=\"callBean\">")
                .hasMessageContaining("is not of the form ${beanName}");
        assertThat(Mocks.getMocks()).isEmpty();
    }

    @Test
    void aDocumentTypeDeclarationIsRefused() throws IOException {
        Path file = tempDir.resolve("xxe.bpmn");
        Files.writeString(file, """
                <?xml version="1.0"?>
                <!DOCTYPE definitions [<!ENTITY secret SYSTEM "file:///etc/hosts">]>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL">&secret;</definitions>""");

        assertThatThrownBy(() -> DelegateExpressionParser.parse(file.toUri().toURL()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot read BPMN resource");
    }

    @Test
    void aModelWithoutDelegateExpressionsRegistersNothing() throws IOException {
        DelegateExpressions.autoMock(model("<serviceTask id=\"a\" operaton:expression=\"${x.y()}\" />"));

        assertThat(Mocks.getMocks()).isEmpty();
        assertThat(DelegateExpressionParser.parse(model("<task id=\"t\" />"))).isEqualTo(List.of());
    }

    private URL model(String elements) throws IOException {
        Path file = Files.createTempFile(tempDir, "model", ".bpmn");
        Files.writeString(file, """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="test">
                  <process id="p" isExecutable="true">
                """ + elements + """
                  </process>
                </definitions>""");
        return file.toUri().toURL();
    }
}
