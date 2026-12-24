/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.connector;

import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.internal.LongText;
import io.github.kthoms.operaton.connector.ical.operation.IcalAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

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
 * a database error at flush time). See {@link IcalAction} for the parameters. Thread-safe: immutable apart from the
 * thread-safe service.
 */
public class IcalDelegate implements JavaDelegate {

    private final IcalService service;

    /** A delegate that uses the {@code stringVariableLimit} of the service's settings. */
    public IcalDelegate(IcalService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : IcalAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = IcalAction.execute(service, parameters, execution);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = service.settings().stringVariableLimit();
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "ical" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                LongText.value(value, limit, configuration)));
    }
}
