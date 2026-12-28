/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the result of an operation storable as process variables. A delegate sets its variables itself, so a text
 * longer than the string-variable-limit becomes a JSON object value that reads back as the same string ({@link
 * LongText}, {@link #values}). A connector's response goes through the output mapping, which evaluates {@code
 * ${name}} to the plain string and stores that, so a JSON value would not survive it: a text over the limit is
 * refused for a read and left unset after an effect ({@link #within}). Not API.
 */
public final class StoredResults {

    private static final Logger LOG = LoggerFactory.getLogger(StoredResults.class);

    /**
     * The longest identifier or status text a provider returns (documented ids are far shorter). The checkout URL can
     * be longer; when it does not fit and the engine has no serializer, it is left unset after the confirmation, see
     * ERR-9 in the README.
     */
    public static final int RESULT_TEXT = 512;

    private StoredResults() {}

    /**
     * Refuses an operation that changes something at the provider, before the call, when a result could need the JSON
     * serializer and the engine has none (a failure to store it after the provider confirmed would repeat the effect).
     */
    public static void requireStorable(PaymentsAction action, int limit, ProcessEngineConfigurationImpl configuration) {
        if (action.effect() && RESULT_TEXT > limit) {
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "a result may hold " + RESULT_TEXT + " characters and the string-variable-limit is only " + limit,
                    RESULT_TEXT);
        }
    }

    /**
     * The result with every text value passed through {@link LongText}. A value that cannot be stored because the
     * engine has no serializer is left out and logged at WARN after an operation with an effect (the provider
     * confirmed it: failing the job would repeat it, ERR-9); for a read it fails.
     *
     * @param naming the name a result is stored under
     */
    public static Map<String, Object> values(
            PaymentsAction action,
            Map<String, Object> result,
            int limit,
            ProcessEngineConfigurationImpl configuration,
            UnaryOperator<String> naming) {
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            String name = naming.apply(entry.getKey());
            try {
                variables.put(name, LongText.value(entry.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                if (!action.effect()) {
                    throw e;
                }
                LOG.warn(
                        "Payments operation '{}' was confirmed, but the result '{}' is left unset: {}",
                        action.id(),
                        name,
                        e.getMessage());
            }
        }
        return variables;
    }

    /**
     * The result of a connector with every text within {@code limit}. A longer text could not be stored as a string
     * variable by the output mapping; after an operation with an effect (confirmed by the provider: failing the job
     * would repeat it, ERR-9) it is left out and logged at WARN with the name of the result, never its value; for a
     * read the operation fails.
     *
     * @throws PaymentsException for a read with a text over the limit
     */
    public static Map<String, Object> within(PaymentsAction action, Map<String, Object> result, int limit) {
        Map<String, Object> kept = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (entry.getValue() instanceof String text && text.length() > limit) {
                String message = "the result '" + entry.getKey() + "' has " + text.length()
                        + " characters, more than the string-variable-limit of " + limit
                        + ", and a connector's output mapping stores a string variable; use the delegate of this"
                        + " operation, which stores a longer text as a JSON value, or raise the string-variable-limit"
                        + " (at most " + LongText.MAX_STRING_VARIABLE_LIMIT + ")";
                if (!action.effect()) {
                    throw new PaymentsException(action.id() + ": " + message);
                }
                LOG.warn(
                        "Payments operation '{}' was confirmed, but {}; the result is left unset",
                        action.id(),
                        message);
                continue;
            }
            kept.put(entry.getKey(), entry.getValue());
        }
        return kept;
    }
}
