/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.StripeException;
import io.github.kthoms.operaton.connector.stripebilling.internal.CallContext;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.core.variable.mapping.InputParameter;
import org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * 2000 characters) is stored as an object value in the JSON data format that reads back as the same string; that
 * needs Spin JSON in the engine. A write whose result may need it (the whole answer with {@code
 * includeResponseJson}, a long echoed text, a Checkout Session URL) is refused before the call when the engine has
 * no JSON serializer, because a failure to store the result after Stripe carried the call out would make the job
 * retry repeat the call (with the same idempotency key, which makes Stripe answer from the first result).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the accounts through the engine that runs the task. A failure that {@code bpmnErrorOn}
 * selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractStripeDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractStripeDelegate.class);
    private static final int ID_LOG_LENGTH = 200;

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
        int limit = accounts.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.changesStripe()) {
            // find out that the engine cannot store the result now, not after Stripe carried out the call
            boolean wholeAnswer = flag(parameters, "includeResponseJson");
            int resultLength = wholeAnswer
                    ? Integer.MAX_VALUE
                    : action.longestResultText(parameters, flag(parameters, "includeClientSecret"));
            if (resultLength > limit) {
                LongText.requireStorable(
                        configuration,
                        action.id(),
                        wholeAnswer
                                ? "the whole answer (includeResponseJson) has no known length and the"
                                        + " string-variable-limit is only " + limit
                                : "the result may hold a text of " + resultLength
                                        + " characters and the string-variable-limit is only " + limit,
                        resultLength);
            }
        }
        Map<String, Object> result =
                action.execute(accounts, parameters, true, DELEGATE_ONLY, CallContext.of(execution));
        writeResults(execution, parameters, result, limit, configuration);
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
     * Converts every result to a storable variable value first and only then writes them. After a write Stripe has
     * confirmed (ERR-9), a text that cannot be stored because the engine has no JSON serializer must not fail the
     * job (a retry would repeat the call): that one variable is left unset, a WARN names the operation, the Stripe
     * object type and id, and the other variables are still set. A read keeps failing loudly (harmless to repeat),
     * and so does every other failure.
     */
    private void writeResults(
            DelegateExecution execution,
            Map<String, Object> parameters,
            Map<String, Object> result,
            int limit,
            ProcessEngineConfigurationImpl configuration) {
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
            String name = prefix + key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1);
            try {
                variables.put(name, LongText.value(entry.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                if (!action.changesStripe()) {
                    throw e;
                }
                LOG.warn(
                        "Stripe operation '{}' (Stripe object {}, id {}) was confirmed, but the result variable '{}'"
                                + " is left unset: {}",
                        action.id(),
                        text(result.get("object")) != null ? sanitise(text(result.get("object"))) : "unknown",
                        sanitise(text(result.get("id"))),
                        name,
                        e.getMessage());
            }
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

    /** Control characters out and cut to 200 characters, so an answer of Stripe cannot forge or flood a log line. */
    private static String sanitise(String value) {
        if (value == null) {
            return "unknown";
        }
        String clean = value.replaceAll("\\p{Cntrl}", "_");
        return clean.length() > ID_LOG_LENGTH ? clean.substring(0, ID_LOG_LENGTH) : clean;
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
