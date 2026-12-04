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
package io.github.kthoms.operaton.plugin.mockitohelpers.process;

import static io.github.kthoms.operaton.plugin.mockitohelpers.Expressions.registerInstance;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.ProcessEngineServices;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.builder.AbstractFlowNodeBuilder;
import org.operaton.bpm.model.bpmn.builder.EndEventBuilder;
import org.operaton.bpm.model.bpmn.builder.ProcessBuilder;

/**
 * Mocks the process a call activity calls: builds a stub process with the given key, whose behavior is
 * described step by step, and deploys it. Service-task steps run as delegates registered in the mock
 * registry of the calling thread, so the process must be driven on the thread that built the mock.
 *
 * <p>The steps run in the order of the calls. The model is built on first use (deploy or
 * {@link #getModelInstance()}); describing more steps afterwards fails. Instances are not thread-safe.
 */
public class CallActivityMock {

    private static final DateTimeFormatter ISO_DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneId.systemDefault());

    /** Sets attributes of the stub process (name, version tag, ...) before its steps are added. */
    @FunctionalInterface
    public interface MockedModelConfigurer {
        void setProcessModelAttributes(ProcessBuilder processBuilder);
    }

    private final String processId;
    private AbstractFlowNodeBuilder<?, ?> flowNodeBuilder;
    private BpmnModelInstance modelInstance;
    private String escalation;
    private String error;

    /**
     * @param processId the process definition key of the called process
     * @param modelConfigurer adjusts the stub process, may be null
     */
    public CallActivityMock(String processId, MockedModelConfigurer modelConfigurer) {
        if (processId == null || processId.isBlank()) {
            throw new IllegalArgumentException("processId must not be blank");
        }
        this.processId = processId;
        ProcessBuilder processBuilder = Bpmn.createExecutableProcess(processId).operatonHistoryTimeToLive(1);
        if (modelConfigurer != null) {
            modelConfigurer.setProcessModelAttributes(processBuilder);
        }
        this.flowNodeBuilder = processBuilder.startEvent("start");
    }

    /**
     * @param processId the process definition key of the called process
     */
    public CallActivityMock(String processId) {
        this(processId, null);
    }

    /**
     * Registers a delegate under a name. The default registers it in the mock registry of the calling
     * thread; subclasses may register elsewhere.
     *
     * @param delegateReferenceName the name, referenced as {@code ${name}} in the stub process
     * @param delegate the delegate
     */
    protected void registerJavaDelegateMock(String delegateReferenceName, JavaDelegate delegate) {
        registerInstance(delegateReferenceName, delegate);
    }

    /**
     * The stub sets the variables on its execution. Like {@code VariableScope.setVariables}, this updates or
     * creates the variables and keeps the others (same effect as {@link #onExecutionAddVariables}).
     *
     * @param variables the variables to set
     * @return this
     */
    public CallActivityMock onExecutionSetVariables(VariableMap variables) {
        Objects.requireNonNull(variables, "variables must not be null");
        return onExecutionDo("setVariablesServiceMock_" + randomId(), execution -> execution.setVariables(variables));
    }

    /**
     * The stub adds the variables to its execution.
     *
     * @param variables the variables to add
     * @return this
     */
    public CallActivityMock onExecutionAddVariables(VariableMap variables) {
        Objects.requireNonNull(variables, "variables must not be null");
        return onExecutionDo(
                "addVariablesServiceMock_" + randomId(), execution -> variables.forEach(execution::setVariable));
    }

    /**
     * The stub adds one variable.
     *
     * @param key the variable name
     * @param value the value
     * @return this
     */
    public CallActivityMock onExecutionAddVariable(String key, Object value) {
        return onExecutionAddVariables(Variables.createVariables().putValue(key, value));
    }

    /**
     * The stub runs the code with its execution.
     *
     * @param consumer the code of a service task
     * @return this
     */
    public CallActivityMock onExecutionDo(Consumer<DelegateExecution> consumer) {
        return onExecutionDo("serviceMock_" + randomId(), consumer);
    }

    /**
     * The stub runs the code with its execution, in a service task referencing the delegate by name.
     *
     * @param serviceId the registered name of the delegate
     * @param consumer the code of a service task
     * @return this
     */
    public CallActivityMock onExecutionDo(String serviceId, Consumer<DelegateExecution> consumer) {
        assertNotBuilt();
        flowNodeBuilder = flowNodeBuilder.serviceTask(serviceId).operatonDelegateExpression("${" + serviceId + "}");
        registerJavaDelegateMock(serviceId, consumer::accept);
        return this;
    }

    /**
     * The stub waits on a timer with the date.
     *
     * @param date the due date
     * @return this
     */
    public CallActivityMock onExecutionWaitForTimerWithDate(Date date) {
        return onExecutionWaitForTimerWithDate(ISO_DATE_TIME.format(date.toInstant()));
    }

    /**
     * The stub waits on a timer with an ISO 8601 date, for example {@code 2030-10-14T14:10:00Z}.
     *
     * @param iso8601date the due date
     * @return this
     */
    public CallActivityMock onExecutionWaitForTimerWithDate(String iso8601date) {
        assertNotBuilt();
        flowNodeBuilder = flowNodeBuilder.intermediateCatchEvent().timerWithDate(iso8601date);
        return this;
    }

    /**
     * The stub waits on a timer with an ISO 8601 duration, for example {@code PT60S}.
     *
     * @param iso8601duration the duration
     * @return this
     */
    public CallActivityMock onExecutionWaitForTimerWithDuration(String iso8601duration) {
        assertNotBuilt();
        flowNodeBuilder = flowNodeBuilder.intermediateCatchEvent().timerWithDuration(iso8601duration);
        return this;
    }

    /**
     * The stub correlates the message.
     *
     * @param message the message name
     * @return this
     */
    public CallActivityMock onExecutionSendMessage(String message) {
        return onExecutionDo(execution ->
                execution.getProcessEngineServices().getRuntimeService().correlateMessage(message));
    }

    /**
     * The stub correlates the message to the process instance with the business key.
     *
     * @param message the message name
     * @param businessKey the business key
     * @return this
     */
    public CallActivityMock onExecutionSendMessage(String message, String businessKey) {
        return onExecutionDo(execution ->
                execution.getProcessEngineServices().getRuntimeService().correlateMessage(message, businessKey));
    }

    /**
     * The stub waits for the message.
     *
     * @param message the message name
     * @return this
     */
    public CallActivityMock onExecutionWaitForMessage(String message) {
        assertNotBuilt();
        flowNodeBuilder = flowNodeBuilder.intermediateCatchEvent().message(message);
        return this;
    }

    /**
     * The stub waits for the signal.
     *
     * @param signalName the signal name
     * @return this
     */
    public CallActivityMock onExecutionWaitForSignal(String signalName) {
        assertNotBuilt();
        flowNodeBuilder = flowNodeBuilder.intermediateCatchEvent().signal(signalName);
        return this;
    }

    /**
     * The stub fails with a RuntimeException wrapping the throwable.
     *
     * @param exception the cause
     * @return this
     */
    public CallActivityMock onExecutionRunIntoError(Throwable exception) {
        return onExecutionDo("throwErrorServiceMock_" + randomId(), execution -> {
            throw new RuntimeException(exception);
        });
    }

    /**
     * The stub ends with an escalation end event. The end of the stub is set once: a second call to this
     * method or to {@link #onExecutionThrowError(String)} fails.
     *
     * @param escalationCode the escalation code
     * @return this
     * @throws IllegalStateException if the end of the stub is already set
     */
    public CallActivityMock onExecutionThrowEscalation(String escalationCode) {
        assertNotBuilt();
        assertEndNotSet();
        this.escalation = escalationCode;
        return this;
    }

    /**
     * The stub ends with an error end event. The end of the stub is set once: a second call to this method
     * or to {@link #onExecutionThrowEscalation(String)} fails.
     *
     * @param errorCode the error code
     * @return this
     * @throws IllegalStateException if the end of the stub is already set
     */
    public CallActivityMock onExecutionThrowError(String errorCode) {
        assertNotBuilt();
        assertEndNotSet();
        this.error = errorCode;
        return this;
    }

    /**
     * Deploys the stub process.
     *
     * @param repositoryService the service of the engine to deploy to
     * @return the deployment
     */
    public Deployment deploy(RepositoryService repositoryService) {
        return repositoryService
                .createDeployment()
                .addModelInstance(getResourceName(), getModelInstance())
                .deploy();
    }

    /**
     * Deploys the stub process.
     *
     * @param processEngineServices the engine to deploy to
     * @return the deployment
     */
    public Deployment deploy(ProcessEngineServices processEngineServices) {
        return deploy(processEngineServices.getRepositoryService());
    }

    /**
     * @return the resource name of the stub model
     */
    public String getResourceName() {
        return processId + ".bpmn";
    }

    /**
     * Builds the model (once). Further steps cannot be added afterwards.
     *
     * @return the BPMN model of the stub process
     */
    public BpmnModelInstance getModelInstance() {
        if (modelInstance == null) {
            EndEventBuilder endEvent = flowNodeBuilder.endEvent("end");
            if (escalation != null) {
                endEvent = endEvent.escalation(escalation);
            } else if (error != null) {
                endEvent = endEvent.error(error);
            }
            modelInstance = endEvent.done();
        }
        return modelInstance;
    }

    private void assertEndNotSet() {
        String current = error != null ? "error " + error : escalation != null ? "escalation " + escalation : null;
        if (current != null) {
            throw new IllegalStateException(
                    "the end of call activity mock '" + processId + "' is already set to " + current);
        }
    }

    private void assertNotBuilt() {
        if (modelInstance != null) {
            throw new IllegalStateException("the model of call activity mock '" + processId
                    + "' is already built; describe the steps before deploying");
        }
    }

    private static String randomId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
