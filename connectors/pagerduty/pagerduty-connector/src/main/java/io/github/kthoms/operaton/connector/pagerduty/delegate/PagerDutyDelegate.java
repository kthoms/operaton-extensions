/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.delegate;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyRegistry;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * The {@link JavaDelegate} alternative to the {@code pagerduty} connector. It takes the same
 * parameters, read from the service task's <em>input parameters</em> ({@code operaton:inputOutput})
 * and the local variables, defaults the dedup key of {@code trigger} to the process instance id,
 * and writes the response as process variables named {@code <resultPrefix><Name>} (default prefix
 * {@code pagerDuty}): {@code pagerDutyStatus}, {@code pagerDutyMessage} and {@code
 * pagerDutyDedupKey}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the configuration through the engine that runs the task.
 */
public class PagerDutyDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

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
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        PagerDutyRegistry services = registry != null ? registry : PagerDutyRegistry.current();
        Object configured = parameters.remove(RESULT_PREFIX);
        Map<String, Object> result = services.execute(parameters, execution.getProcessInstanceId());
        String prefix = configured == null || configured.toString().isBlank()
                ? "pagerDuty"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    entry.getValue());
        }
    }
}
