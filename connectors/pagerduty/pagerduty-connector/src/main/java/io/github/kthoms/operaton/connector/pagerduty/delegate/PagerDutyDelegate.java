/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.delegate;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code pagerduty} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, defaults the dedup key of {@code trigger} to the process instance id,
 * and writes the response as process variables named {@code <resultPrefix><Name>} (default prefix
 * {@code pagerDuty}): {@code pagerDutyStatus}, {@code pagerDutyMessage} and {@code
 * pagerDutyDedupKey}.
 *
 * <p>Only the documented parameter names are read from the local variables; any other local variable
 * of the execution is ignored, except one named like a credential or an endpoint ({@code routingKey},
 * {@code token}, {@code url} ... compared case-insensitively): that fails the task with the message the
 * connector gives, because those are configuration, never call input. Every result value passes through {@link LongText}: a text longer than
 * the {@code string-variable-limit} (default 2000) is stored as a JSON object value, which needs Spin
 * JSON in the engine and reads back as the same {@code String}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the configuration through the engine that runs the task.
 */
public class PagerDutyDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** The parameters the delegate reads from the local variables; every other local variable is ignored. */
    static final List<String> PARAMETERS = List.of(
            "operation",
            "summary",
            "source",
            "severity",
            "dedupKey",
            "customDetails",
            "component",
            "group",
            "class",
            RESULT_PREFIX);

    /**
     * The longest text a result may hold: PagerDuty documents a dedup key of at most 255 characters and
     * no maximum for {@code message}, which is assumed to fit 512 characters.
     */
    static final int RESULT_TEXT_LENGTH = 512;

    private final PagerDutyRegistry registry;

    /** Finds the configuration through the engine that runs the task. */
    public PagerDutyDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public PagerDutyDelegate(PagerDutyRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Object requested = locals.get("operation");
        String label = requested == null || requested.toString().isBlank()
                ? "pagerduty"
                : requested.toString().trim();
        // a local variable named like a credential or an endpoint fails the task, as it does for the
        // connector; every other undocumented local variable is ignored
        PagerDutyRegistry.rejectForbiddenParameters(locals.keySet(), label);
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (String name : PARAMETERS) {
            if (locals.containsKey(name)) {
                parameters.put(name, locals.get(name));
            }
        }
        PagerDutyRegistry services = registry != null ? registry : PagerDutyRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = services.stringVariableLimit();
        Object configured = parameters.remove(RESULT_PREFIX);
        if (RESULT_TEXT_LENGTH > limit) {
            // find out now, not after PagerDuty accepted the event, that the engine cannot store the
            // result: the job retry would send the event again
            Object operation = parameters.get("operation");
            LongText.requireStorable(
                    configuration,
                    operation == null ? "" : operation.toString().trim(),
                    "the result may hold a text of " + RESULT_TEXT_LENGTH
                            + " characters and the string-variable-limit is only " + limit);
        }
        Map<String, Object> result = services.execute(parameters, execution.getProcessInstanceId());
        String prefix = configured == null || configured.toString().isBlank()
                ? "pagerDuty"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), limit, configuration));
        }
    }
}
