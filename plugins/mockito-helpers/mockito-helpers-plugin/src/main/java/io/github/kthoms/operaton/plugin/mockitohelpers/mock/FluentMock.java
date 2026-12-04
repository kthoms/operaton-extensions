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
package io.github.kthoms.operaton.plugin.mockitohelpers.mock;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.mockito.Mockito;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.VariableScope;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Common super class of the fluent mocks of JavaDelegate, ExecutionListener and TaskListener. It wraps a
 * Mockito mock of the delegate type and describes its behavior with {@code onExecution...} methods; the
 * wrapped mock is available for verification with {@link #getMock()}.
 *
 * @param <T> the mocked type (JavaDelegate, ExecutionListener, TaskListener)
 * @param <P> the type of the method argument (DelegateExecution, DelegateTask)
 */
public abstract class FluentMock<T, P extends VariableScope> {

    /** What the mock does when it is invoked. */
    @FunctionalInterface
    protected interface Behavior<P> {
        void apply(P parameter) throws Exception;
    }

    protected final T mock;
    protected final Class<P> parameterType;

    /**
     * @param mock the Mockito mock of the delegate
     * @param parameterType the parameter type of the delegate's method
     */
    protected FluentMock(T mock, Class<P> parameterType) {
        this.mock = mock;
        this.parameterType = parameterType;
    }

    /**
     * Stubs the delegate method of the wrapped mock with the behavior.
     *
     * @param behavior what the mock does on every invocation
     */
    protected abstract void answer(Behavior<P> behavior);

    /**
     * @param variables the process variables the mock sets when executed
     */
    public void onExecutionSetVariables(VariableMap variables) {
        Objects.requireNonNull(variables, "variables must not be null");
        answer(parameter -> setVariables(parameter, variables));
    }

    /**
     * Consecutive invocations set consecutive variable maps; the last map applies to every further
     * invocation. The invocation count belongs to the mock (as with Mockito's {@code thenReturn(a, b, c)}),
     * not to a process instance, and it is thread-safe.
     *
     * @param variables the variables of the first invocation
     * @param values the variables of the following invocations
     */
    public void onExecutionSetVariables(VariableMap variables, VariableMap... values) {
        Objects.requireNonNull(variables, "variables[0] must not be null");
        Objects.requireNonNull(values, "values must not be null");
        VariableMap[] sequence = new VariableMap[values.length + 1];
        sequence[0] = variables;
        for (int i = 0; i < values.length; i++) {
            sequence[i + 1] = Objects.requireNonNull(values[i], "variables[" + (i + 1) + "] must not be null");
        }
        AtomicInteger invocations = new AtomicInteger();
        answer(parameter -> {
            int index = Math.min(invocations.getAndIncrement(), sequence.length - 1);
            setVariables(parameter, sequence[index]);
        });
    }

    /**
     * @param key the name of the process variable the mock sets when executed
     * @param value the value
     */
    public void onExecutionSetVariable(String key, Object value) {
        onExecutionSetVariables(Variables.putValue(key, value));
    }

    /**
     * @param variables the process variables the mock sets when executed
     */
    public void onExecutionSetVariables(Map<String, Object> variables) {
        Objects.requireNonNull(variables, "variables must not be null");
        onExecutionSetVariables(Variables.fromMap(variables));
    }

    /**
     * Like {@link #onExecutionSetVariables(VariableMap, VariableMap...)} with plain maps.
     *
     * @param variables the variables of the first invocation
     * @param values the variables of the following invocations
     */
    @SafeVarargs
    public final void onExecutionSetVariables(Map<String, Object> variables, Map<String, Object>... values) {
        Objects.requireNonNull(variables, "variables[0] must not be null");
        Objects.requireNonNull(values, "values must not be null");
        VariableMap[] rest = new VariableMap[values.length];
        for (int i = 0; i < values.length; i++) {
            rest[i] =
                    Variables.fromMap(Objects.requireNonNull(values[i], "variables[" + (i + 1) + "] must not be null"));
        }
        onExecutionSetVariables(Variables.fromMap(variables), rest);
    }

    /**
     * The mock throws a BpmnError with the error code when executed.
     *
     * @param errorCode the error code
     */
    public void onExecutionThrowBpmnError(String errorCode) {
        onExecutionThrowBpmnError(new BpmnError(errorCode));
    }

    /**
     * The mock throws a BpmnError with the error code and message when executed.
     *
     * @param errorCode the error code
     * @param message the error message
     */
    public void onExecutionThrowBpmnError(String errorCode, String message) {
        onExecutionThrowBpmnError(new BpmnError(errorCode, message));
    }

    /**
     * The mock throws the BpmnError when executed.
     *
     * @param bpmnError the error
     */
    public void onExecutionThrowBpmnError(BpmnError bpmnError) {
        answer(parameter -> {
            throw bpmnError;
        });
    }

    /**
     * The mock throws the exception when executed. A TaskListener cannot throw checked exceptions: there
     * the exception is wrapped in a RuntimeException.
     *
     * @param exception the exception
     */
    public void onExecutionThrowException(Exception exception) {
        answer(parameter -> {
            throw exception;
        });
    }

    /**
     * @return the wrapped Mockito mock, for {@code Mockito.verify}
     */
    public T getMock() {
        return mock;
    }

    /**
     * @return {@code any(P)} for stubbing the wrapped mock
     */
    protected P any() {
        return Mockito.any(parameterType);
    }

    private static void setVariables(VariableScope scope, Map<String, Object> variables) {
        variables.forEach(scope::setVariable);
    }
}
