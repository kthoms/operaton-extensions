/*
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mockito (Apache-2.0)
 * Original authors: Jan Galinski, Holisticon AG, and the camunda-platform-7-mockito contributors
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static io.github.kthoms.operaton.plugin.mockitohelpers.Expressions.getRegistered;
import static io.github.kthoms.operaton.plugin.mockitohelpers.Expressions.registerInstance;
import static io.github.kthoms.operaton.plugin.mockitohelpers.function.NameForType.juelNameFor;

import io.github.kthoms.operaton.plugin.mockitohelpers.internal.DelegateExpressionParser;
import io.github.kthoms.operaton.plugin.mockitohelpers.internal.DelegateExpressionParser.Kind;
import io.github.kthoms.operaton.plugin.mockitohelpers.internal.DelegateExpressionParser.Reference;
import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentExecutionListenerMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentJavaDelegateMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.mock.FluentTaskListenerMock;
import io.github.kthoms.operaton.plugin.mockitohelpers.verify.ExecutionListenerVerification;
import io.github.kthoms.operaton.plugin.mockitohelpers.verify.JavaDelegateVerification;
import io.github.kthoms.operaton.plugin.mockitohelpers.verify.MockitoVerification;
import io.github.kthoms.operaton.plugin.mockitohelpers.verify.TaskListenerVerification;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.DelegateTask;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.delegate.TaskListener;

/** Mocks JavaDelegates, ExecutionListeners and TaskListeners referenced as {@code delegateExpression}. */
public final class DelegateExpressions {

    private DelegateExpressions() {}

    /**
     * Registers a mock for every delegate expression of a BPMN resource on the classpath.
     *
     * @param bpmnFileResource the resource, with or without a leading slash
     * @see #autoMock(URL)
     */
    public static void autoMock(String bpmnFileResource) {
        String resource = bpmnFileResource.startsWith("/") ? bpmnFileResource : "/" + bpmnFileResource;
        URL bpmn = DelegateExpressions.class.getResource(resource);
        if (bpmn == null) {
            throw new IllegalArgumentException("BPMN resource not found on the classpath: " + resource);
        }
        autoMock(bpmn);
    }

    /**
     * Registers a JavaDelegate, ExecutionListener or TaskListener mock for every delegate expression of
     * the model, so that the process can run. Change a mock's behavior with the {@code get...Mock}
     * methods. A name used for two different kinds (a delegate and a listener, say) is refused: register
     * it by hand.
     *
     * @param bpmnFile the BPMN model
     * @throws IllegalArgumentException if a delegate expression is not of the form {@code ${beanName}}
     * @throws IllegalStateException if a name is used for different kinds
     */
    public static void autoMock(URL bpmnFile) {
        Map<String, Kind> kinds = new HashMap<>();
        for (Reference reference : DelegateExpressionParser.parse(bpmnFile)) {
            Kind previous = kinds.putIfAbsent(reference.name(), reference.kind());
            if (previous != null && previous != reference.kind()) {
                throw new IllegalStateException("'" + reference.name() + "' is used as " + previous + " and as "
                        + reference.kind() + " in " + bpmnFile + ": register the mock by hand");
            }
            if (previous == null) {
                register(reference);
            }
        }
    }

    private static void register(Reference reference) {
        switch (reference.kind()) {
            case EXECUTION_LISTENER -> registerExecutionListenerMock(reference.name());
            case TASK_LISTENER -> registerTaskListenerMock(reference.name());
            case JAVA_DELEGATE -> registerJavaDelegateMock(reference.name());
        }
    }

    /**
     * @param name the expression name
     * @return the registered fluent mock
     */
    public static FluentJavaDelegateMock registerJavaDelegateMock(String name) {
        return registerInstance(name, new FluentJavaDelegateMock());
    }

    /**
     * @param type the type whose expression name is used
     * @return the registered fluent mock
     */
    public static FluentJavaDelegateMock registerJavaDelegateMock(Class<? extends JavaDelegate> type) {
        return registerJavaDelegateMock(juelNameFor(type));
    }

    /**
     * @param name the expression name
     * @return the registered fluent mock
     */
    public static FluentExecutionListenerMock registerExecutionListenerMock(String name) {
        return registerInstance(name, new FluentExecutionListenerMock());
    }

    /**
     * @param type the type whose expression name is used
     * @return the registered fluent mock
     */
    public static FluentExecutionListenerMock registerExecutionListenerMock(Class<? extends ExecutionListener> type) {
        return registerExecutionListenerMock(juelNameFor(type));
    }

    /**
     * @param name the expression name
     * @return the registered fluent mock
     */
    public static FluentTaskListenerMock registerTaskListenerMock(String name) {
        return registerInstance(name, new FluentTaskListenerMock());
    }

    /**
     * @param type the type whose expression name is used
     * @return the registered fluent mock
     */
    public static FluentTaskListenerMock registerTaskListenerMock(Class<? extends TaskListener> type) {
        return registerTaskListenerMock(juelNameFor(type));
    }

    public static FluentJavaDelegateMock getJavaDelegateMock(String name) {
        return getRegistered(name);
    }

    public static FluentJavaDelegateMock getJavaDelegateMock(Class<?> type) {
        return getRegistered(type);
    }

    public static FluentExecutionListenerMock getExecutionListenerMock(String name) {
        return getRegistered(name);
    }

    public static FluentExecutionListenerMock getExecutionListenerMock(Class<?> type) {
        return getRegistered(type);
    }

    public static FluentTaskListenerMock getTaskListenerMock(String name) {
        return getRegistered(name);
    }

    public static FluentTaskListenerMock getTaskListenerMock(Class<?> type) {
        return getRegistered(type);
    }

    public static MockitoVerification<DelegateExecution> verifyJavaDelegateMock(String name) {
        return verifyJavaDelegateMock(getJavaDelegateMock(name));
    }

    public static MockitoVerification<DelegateExecution> verifyJavaDelegateMock(Class<?> type) {
        return verifyJavaDelegateMock(getJavaDelegateMock(type));
    }

    public static MockitoVerification<DelegateExecution> verifyJavaDelegateMock(FluentJavaDelegateMock mock) {
        return new JavaDelegateVerification(mock.getMock());
    }

    public static MockitoVerification<DelegateExecution> verifyExecutionListenerMock(String name) {
        return verifyExecutionListenerMock(getExecutionListenerMock(name));
    }

    public static MockitoVerification<DelegateExecution> verifyExecutionListenerMock(Class<?> type) {
        return verifyExecutionListenerMock(getExecutionListenerMock(type));
    }

    public static MockitoVerification<DelegateExecution> verifyExecutionListenerMock(FluentExecutionListenerMock mock) {
        return new ExecutionListenerVerification(mock.getMock());
    }

    public static MockitoVerification<DelegateTask> verifyTaskListenerMock(String name) {
        return verifyTaskListenerMock(getTaskListenerMock(name));
    }

    public static MockitoVerification<DelegateTask> verifyTaskListenerMock(Class<?> type) {
        return verifyTaskListenerMock(getTaskListenerMock(type));
    }

    public static MockitoVerification<DelegateTask> verifyTaskListenerMock(FluentTaskListenerMock mock) {
        return new TaskListenerVerification(mock.getMock());
    }
}
