/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Structure copied from connectors/pagerduty (PagerDutyDelegate.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n.delegate;

import io.github.kthoms.operaton.connector.n8n.JobContext;
import io.github.kthoms.operaton.connector.n8n.N8nException;
import io.github.kthoms.operaton.connector.n8n.N8nRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@link JavaDelegate} alternative to the {@code n8n} connector. It takes the same parameters,
 * read from the service task's <em>input parameters</em> ({@code operaton:inputOutput}) and the local
 * variables, plus {@code variables}: a comma-separated list of process variable names whose values are
 * sent in the {@code data} of {@code trigger} (a name that {@code payload} already has is an error). It
 * defaults the idempotency key of {@code trigger} to the key {@link JobContext} derives (inside a job the same on
 * every retry of the job and distinct for every call of one run, outside a job {@code
 * <processInstanceId>:<activityInstanceId>}) and writes the
 * response as process variables named {@code <resultPrefix><Name>} (default prefix {@code n8n}):
 * {@code n8nStatusCode}, {@code n8nExecutionId} and, when present, {@code n8nResponse} (a {@code
 * trigger} with {@code includeResponse}), {@code n8nExecutionStatus}, {@code n8nFinished}, {@code
 * n8nWorkflowId}, {@code n8nMode}, {@code n8nStartedAt}, {@code n8nStoppedAt} and {@code n8nData} (a
 * {@code get-execution} with {@code includeData}).
 *
 * <p>Only the documented parameter names are read from the local variables; any other local variable of
 * the execution is ignored, except one named like a credential or an endpoint ({@code apiKey}, {@code
 * token}, {@code url} ... compared case-insensitively): that fails the task with the message the
 * connector gives, because those are configuration, never call input. Every result value passes through
 * {@link LongText}: a text longer than the {@code string-variable-limit} (default 2000) is stored as a
 * JSON object value, which needs Spin JSON in the engine and reads back as the same {@code String}.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the configuration through the engine that runs the task.
 */
public class N8nDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** The delegate-only parameter listing the process variables to send. */
    public static final String VARIABLES = "variables";

    /** The parameters the delegate reads from the local variables; every other local variable is ignored. */
    static final List<String> PARAMETERS = List.of(
            "operation",
            "webhook",
            "test",
            "payload",
            "idempotencyKey",
            "includeResponse",
            "executionId",
            "includeData",
            VARIABLES,
            RESULT_PREFIX);

    /** The longest short result of a trigger: an execution id has at most 64 characters. */
    static final int MAX_SHORT_RESULT = 64;

    private final N8nRegistry registry;

    /** Finds the configuration through the engine that runs the task. */
    public N8nDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public N8nDelegate(N8nRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Object requested = locals.get("operation");
        String label = requested == null || requested.toString().isBlank()
                ? "n8n"
                : requested.toString().trim();
        // a local variable named like a credential or an endpoint fails the task, as it does for the
        // connector; every other undocumented local variable is ignored
        N8nRegistry.rejectForbiddenParameters(locals.keySet(), label);
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (String name : PARAMETERS) {
            if (locals.containsKey(name)) {
                parameters.put(name, locals.get(name));
            }
        }
        N8nRegistry services = registry != null ? registry : N8nRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = services.stringVariableLimit();
        Object configured = parameters.remove(RESULT_PREFIX);
        Object variableNames = parameters.remove(VARIABLES);
        if (variableNames != null && !variableNames.toString().isBlank()) {
            parameters.put("payload", withVariables(execution, parameters.get("payload"), variableNames.toString()));
        }
        if ("trigger".equals(label)) {
            // find out now, not after n8n started the workflow, that the engine cannot store a result: the job
            // retry would trigger the workflow again
            if (isTrue(parameters.get("includeResponse"))) {
                LongText.requireStorable(
                        configuration,
                        label,
                        "the response may be longer than the string-variable-limit of " + limit + " characters");
            } else if (limit < MAX_SHORT_RESULT) {
                LongText.requireStorable(
                        configuration,
                        label,
                        "the string-variable-limit is only " + limit + " characters and an execution id can have "
                                + MAX_SHORT_RESULT);
            }
        }
        JobContext job = JobContext.of(execution, JobContext.needsDefaultKey(parameters), services.callPasses());
        Map<String, Object> result = services.execute(parameters, job);
        String prefix = configured == null || configured.toString().isBlank()
                ? "n8n"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() == null) {
                // a result the answer did not carry (no execution id, an unusable response) leaves the variable unset
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    LongText.value(entry.getValue(), limit, configuration));
        }
    }

    private static boolean isTrue(Object value) {
        return value != null && "true".equalsIgnoreCase(value.toString().trim());
    }

    /** The {@code payload} map extended by the named process variables. */
    private static Map<String, Object> withVariables(DelegateExecution execution, Object payload, String names) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (payload instanceof Map<?, ?> map) {
            map.forEach((key, value) -> merged.put(String.valueOf(key), value));
        } else if (payload != null && !payload.toString().isBlank()) {
            throw new N8nException(
                    "n8n: with 'variables', the parameter 'payload' must be a map (a JSON object text cannot be extended)");
        }
        for (String raw : names.split(",")) {
            String name = raw.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (!execution.hasVariable(name)) {
                throw new N8nException("n8n: the process variable '" + name + "' named in 'variables' does not exist");
            }
            if (merged.containsKey(name)) {
                throw new N8nException("n8n: '" + name + "' is both in 'payload' and in 'variables'");
            }
            merged.put(name, execution.getVariable(name));
        }
        return merged;
    }
}
