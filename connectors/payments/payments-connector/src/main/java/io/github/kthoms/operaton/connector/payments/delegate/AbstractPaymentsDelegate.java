/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.delegate;

import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.internal.LongText;
import io.github.kthoms.operaton.connector.payments.internal.Params;
import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base of the payments delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the local variables of the service task (its input
 * parameters), and write the result parameters as process variables named {@code <resultPrefix><Name>} (default prefix
 * {@code payment}, so {@code paymentId} (the result {@code paymentId} is {@code <prefix>Id}), {@code paymentStatus}, {@code paymentCheckoutUrl}, ...).
 *
 * <p>Only the documented parameter names are read from the local variables; every other local variable of the
 * execution is left alone (a multi-instance {@code loopCounter}, an unrelated input mapping), except one named like a
 * credential or an endpoint ({@code apiKey}, {@code token}, {@code url} ... compared case-insensitively): that fails
 * the task, because those are configuration, never call input. The parameter {@code resultPrefix} exists only for
 * delegates.
 *
 * <p>Every text result passes through {@code LongText}: a text longer than the registry's string-variable-limit
 * (default 2000 characters) is stored as an object value in the JSON data format that reads back as the same string;
 * that needs Spin JSON in the engine. An operation that changes something at the provider is refused before the call
 * when a result could need the serializer and the engine has none; a result that still cannot be stored after the
 * provider confirmed the operation is left unset and logged at WARN, never failing the job (ERR-9).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the connections through the engine that runs the task.
 */
public abstract class AbstractPaymentsDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractPaymentsDelegate.class);
    private static final String RESULT_PREFIX = "resultPrefix";

    /**
     * The longest identifier or status text a provider returns (documented ids are far shorter). The checkout URL can
     * be longer; when it does not fit and the engine has no serializer, it is left unset after the confirmation, see
     * ERR-9 in the README.
     */
    static final int RESULT_TEXT = 512;

    private final PaymentsAction action;
    private final PaymentsRegistry registry;

    protected AbstractPaymentsDelegate(PaymentsAction action, PaymentsRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Params.rejectForbidden(locals.keySet(), action.id());
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (String name : action.parameters()) {
            if (locals.containsKey(name)) {
                parameters.put(name, locals.get(name));
            }
        }
        PaymentsRegistry connections = registry != null ? registry : PaymentsRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.effect() && RESULT_TEXT > limit) {
            // find out now, not after the provider carried the operation out, that the engine cannot store a result
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "a result may hold " + RESULT_TEXT + " characters and the string-variable-limit is only " + limit,
                    RESULT_TEXT);
        }
        Map<String, Object> result = action.execute(connections, parameters, Set.of());
        Object configured = locals.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "payment"
                : configured.toString().strip();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            String key = entry.getKey();
            // the result "paymentId" is "<prefix>Id", so the default prefix gives paymentId, not paymentPaymentId
            String suffix = key.startsWith("payment") && key.length() > 7 ? key.substring(7) : key;
            String name = prefix + suffix.substring(0, 1).toUpperCase(Locale.ROOT) + suffix.substring(1);
            try {
                variables.put(name, LongText.value(entry.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                if (!action.effect()) {
                    throw e;
                }
                LOG.warn(
                        "Payments operation '{}' was confirmed, but the result variable '{}' is left unset: {}",
                        action.id(),
                        name,
                        e.getMessage());
            }
        }
        variables.forEach(execution::setVariable);
    }
}
