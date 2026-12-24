/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.connector;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.internal.LongText;
import io.github.kthoms.operaton.connector.ical.operation.IcalAction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.model.bpmn.instance.ExtensionElements;
import org.operaton.bpm.model.bpmn.instance.FlowElement;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputOutput;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputParameter;

/**
 * Service task delegate that runs an iCalendar operation; the alternative to the {@code ical} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="createInvitation" operaton:delegateExpression="${ical}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">CREATE_EVENT</operaton:inputParameter>
 *     <operaton:inputParameter name="summary">Kick-off</operaton:inputParameter>
 *     <operaton:inputParameter name="start">${kickoffStart}</operaton:inputParameter>
 *     <operaton:inputParameter name="duration">PT1H</operaton:inputParameter>
 *     <operaton:inputParameter name="organizer">alice@example.com</operaton:inputParameter>
 *     <operaton:outputParameter name="invitation">${icalDocument}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code ical} plus the capitalized
 * output name: {@code icalDocument}, {@code icalUid}, {@code icalMethod}, {@code icalSize}, {@code icalText},
 * {@code icalEvents}, {@code icalEventCount}, {@code icalOccurrences}, {@code icalOccurrenceCount},
 * {@code icalBusy}, {@code icalFree}, {@code icalBusyMinutes}, {@code icalFreeMinutes}. Output parameters can map them
 * out. A text longer than the plugin's {@code stringVariableLimit} (default 2000; a string variable is stored in at
 * most 2000 characters on Oracle and 4000 on the other databases) is stored as a JSON object value that reads back
 * as the same {@code String} (needs Spin JSON in the engine; without it the call fails with an explanation instead of
 * a database error at flush time). See {@link IcalAction} for the parameters.
 *
 * <p>Only the parameter names of {@link IcalAction#PARAMETERS} are read, and, when the service task has an
 * {@code inputOutput} element, only the ones it declares as input parameters: every other local variable is ignored,
 * whatever its name (a variable left over in the scope, or a process variable named {@code status}, changes nothing).
 * An input parameter named like a credential ({@code password}, {@code token}, {@code secret}, {@code apiKey},
 * {@code authorization}, {@code username}, compared case-insensitively) fails the task with the message the connector
 * gives for an unknown parameter: credentials come from the configured calendar sources, never from process data. A
 * service task without an {@code inputOutput} element reads the parameter-named local variables of its scope (the
 * scope can be the process instance, so the credential-name check then looks at all of them, as the n8n delegate
 * does). Thread-safe: immutable apart from the thread-safe service.
 */
public class IcalDelegate implements JavaDelegate {

    /** Names that look like credentials, lower case: configuration, never call input. */
    private static final Set<String> CREDENTIAL_NAMES = Set.of(
            "password",
            "passwd",
            "secret",
            "token",
            "accesstoken",
            "bearertoken",
            "apikey",
            "api_key",
            "authorization",
            "username",
            "credentials");

    private final IcalService service;

    /** A delegate that uses the {@code stringVariableLimit} of the service's settings. */
    public IcalDelegate(IcalService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Set<String> declared = declaredInputs(execution);
        // the names the task passes as call input: its declared input parameters, or, when it declares none (no
        // inputOutput element), the local variables of its scope, as the n8n delegate reads them
        Set<String> passed = declared != null ? declared : locals.keySet();
        for (String name : passed) {
            if (CREDENTIAL_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IcalOperationException(
                        "Unknown parameter '%s' for the ical delegate: credentials are configured in the calendar sources (calendarSources), never passed as call input"
                                .formatted(name));
            }
        }
        Map<String, Object> parameters = new HashMap<>();
        for (String name : IcalAction.PARAMETERS) {
            if (locals.containsKey(name) && (declared == null || declared.contains(name))) {
                parameters.put(name, locals.get(name));
            }
        }
        Map<String, Object> outputs = IcalAction.execute(service, parameters, execution);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = service.settings().stringVariableLimit();
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "ical" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                LongText.value(value, limit, configuration)));
    }

    /**
     * The names of the input parameters the activity declares, or {@code null} when the activity has no
     * {@code inputOutput} element or the execution is not at a BPMN element (then every parameter-named local
     * variable counts).
     */
    private static Set<String> declaredInputs(DelegateExecution execution) {
        FlowElement element = execution.getBpmnModelElementInstance();
        if (element == null) {
            return null;
        }
        ExtensionElements extensions = element.getExtensionElements();
        if (extensions == null) {
            return null;
        }
        OperatonInputOutput inputOutput = extensions
                .getElementsQuery()
                .filterByType(OperatonInputOutput.class)
                .singleResult();
        if (inputOutput == null) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (OperatonInputParameter parameter : inputOutput.getOperatonInputParameters()) {
            names.add(parameter.getOperatonName());
        }
        return names;
    }
}
