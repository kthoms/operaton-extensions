/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.StripeException;
import io.github.kthoms.operaton.connector.stripe.internal.CallContext;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.core.variable.mapping.InputParameter;
import org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;

/**
 * Base of the Stripe delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}; other variables are never read, and an input parameter that is no parameter of the action
 * fails the task), and write the result parameters as process variables named {@code <resultPrefix><Name>}
 * (default prefix {@code stripe}, so {@code stripeId}, {@code stripeStatus}, {@code stripeRequestId}, ...).
 *
 * <p>Three parameters exist only for delegates: {@code resultPrefix}; {@code includeResponseJson} (default
 * {@code false}), which also stores the complete answer as {@code <prefix>ResponseJson}; and {@code
 * includeClientSecret} (default {@code false}), which stores the {@code client_secret} of a payment intent, a
 * credential for the customer's browser, as {@code <prefix>ClientSecret} instead of leaving it out. Only text,
 * number and boolean results become variables. A text longer than the registry's string-variable-limit (default
 * 2000 characters) fails the task with an explanation, because the engine could not store it as a string variable.
 * That failure comes after Stripe carried the call out; the job's retry sends the same idempotency key, so Stripe
 * answers the repeat from the first result and nothing is done twice.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the accounts through the engine that runs the task. A failure that {@code bpmnErrorOn}
 * selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractStripeDelegate implements JavaDelegate {

    private static final Set<String> DELEGATE_ONLY =
            Set.of("resultPrefix", "includeResponseJson", "includeClientSecret");

    private final StripeAction action;
    private final StripeAccountRegistry registry;

    protected AbstractStripeDelegate(StripeAction action, StripeAccountRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = inputParameters(execution);
        StripeAccountRegistry accounts = registry != null ? registry : StripeAccountRegistry.current();
        Map<String, Object> result =
                action.execute(accounts, parameters, true, DELEGATE_ONLY, CallContext.of(execution));
        writeResults(execution, parameters, result, accounts.stringVariableLimit());
    }

    /**
     * The task's input parameters and nothing else: the other local variables of the execution (a multi-instance
     * {@code loopCounter}, or every process variable when the task has no input mapping) are no Stripe parameters,
     * and a misspelled input parameter fails the task instead of being left out.
     */
    private Map<String, Object> inputParameters(DelegateExecution execution) {
        if (!(execution instanceof ExecutionEntity entity) || entity.getActivity() == null) {
            throw new StripeException(action.id() + ": a Stripe delegate runs only as the delegate of a service task");
        }
        IoMapping mapping = entity.getActivity().getIoMapping();
        Map<String, Object> parameters = new HashMap<>();
        if (mapping != null) {
            for (InputParameter input : mapping.getInputParameters()) {
                parameters.put(input.getName(), execution.getVariableLocal(input.getName()));
            }
        }
        return parameters;
    }

    /**
     * Converts every result to a storable variable value first and only then writes them, so a text that cannot be
     * stored leaves no partial result.
     */
    private void writeResults(
            DelegateExecution execution, Map<String, Object> parameters, Map<String, Object> result, int limit) {
        String prefix = text(parameters.get("resultPrefix")) != null ? text(parameters.get("resultPrefix")) : "stripe";
        boolean includeJson = flag(parameters, "includeResponseJson");
        boolean includeSecret = flag(parameters, "includeClientSecret");
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            String key = entry.getKey();
            if (key.equals("responseJson") && !includeJson) {
                continue;
            }
            if (key.equals("clientSecret") && !includeSecret) {
                continue;
            }
            Object value = entry.getValue();
            String name = prefix + key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1);
            if (value instanceof String string && string.length() > limit) {
                throw new StripeException(action.id() + ": the result '" + key + "' has " + string.length()
                        + " characters, more than the string-variable-limit of " + limit
                        + ", so the engine cannot store"
                        + " it as the variable '" + name + "'. Raise string-variable-limit (at most 4000), do not set"
                        + " includeResponseJson, or use the connector and map only the results you need. The job's"
                        + " retry repeats the call with the same idempotency key and does not change anything at"
                        + " Stripe.");
            }
            variables.put(name, value);
        }
        variables.forEach(execution::setVariable);
    }

    private boolean flag(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null || value.toString().isBlank()) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value.toString().trim().equalsIgnoreCase("true")) {
            return true;
        }
        if (value.toString().trim().equalsIgnoreCase("false")) {
            return false;
        }
        throw new StripeException(action.id() + ": parameter '" + name + "' must be a boolean");
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
