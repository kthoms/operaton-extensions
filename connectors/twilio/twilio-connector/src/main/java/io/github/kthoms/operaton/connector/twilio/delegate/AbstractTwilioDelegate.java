/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.delegate;

import io.github.kthoms.operaton.connector.twilio.TwilioAccountRegistry;
import io.github.kthoms.operaton.connector.twilio.TwilioException;
import io.github.kthoms.operaton.connector.twilio.internal.TwilioAction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Base of the Twilio delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}), and write the response parameters as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code twilio}, so {@code twilioMessageSid}, {@code twilioStatus}, ...).
 * The delegate-only parameters are {@code resultPrefix} and {@code omitResults}. A delegate ignores unknown names
 * (it sees every local variable of its execution, for example {@code loopCounter} in a multi-instance task), but
 * refuses names that look like credentials. The results include the phone numbers ({@code to}, {@code from}); name them in
 * {@code omitResults} to keep them out of the history.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the accounts through the engine that runs the task. A failure that {@code bpmnErrorOn}
 * selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractTwilioDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /**
     * The delegate-only parameter listing result names (comma separated, for example {@code to,from}) that are not
     * written as variables, so that phone numbers do not end up in the history.
     */
    public static final String OMIT_RESULTS = "omitResults";

    private static final Set<String> EXTRA = Set.of(RESULT_PREFIX, OMIT_RESULTS);

    private final TwilioAction action;
    private final TwilioAccountRegistry registry;

    protected AbstractTwilioDelegate(TwilioAction action, TwilioAccountRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        // validated before the call: a typo must fail before a message is sent, not after
        Set<String> omitted = omittedResults(parameters);
        TwilioAccountRegistry accounts = registry != null ? registry : TwilioAccountRegistry.current();
        // not strict: the local variables of a multi-instance task (loopCounter, the element variable) or of a
        // listener are not parameters; names that look like credentials still fail
        Map<String, Object> result = action.execute(accounts, parameters, EXTRA, false, execution::getVariableTyped);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "twilio"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (omitted.contains(entry.getKey())) {
                continue;
            }
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    entry.getValue());
        }
    }

    private Set<String> omittedResults(Map<String, Object> parameters) {
        Set<String> omitted = new HashSet<>();
        Object omit = parameters.get(OMIT_RESULTS);
        if (omit != null && !omit.toString().isBlank()) {
            for (String name : omit.toString().split("[,;\\s]+")) {
                if (!name.isBlank()) {
                    if (!action.resultNames().contains(name)) {
                        throw new TwilioException(action.id() + ": parameter '" + OMIT_RESULTS + "' names '" + name
                                + "', which is not a result of this operation; results: " + action.resultNames());
                    }
                    omitted.add(name);
                }
            }
        }
        return omitted;
    }
}
