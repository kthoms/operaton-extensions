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
 * Base of the Twilio delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}), and write the response parameters as process variables named {@code
 * <resultPrefix><Name>} (default prefix {@code twilio}, so {@code twilioMessageSid}, {@code twilioStatus}, ...).
 * The delegate-only parameters are {@code resultPrefix} and {@code omitResults}. A delegate ignores unknown names
 * (it sees every local variable of its execution, for example {@code loopCounter} in a multi-instance task), but
 * refuses names that look like credentials. The results include the phone numbers ({@code to}, {@code from}); name them in
 * {@code omitResults} to keep them out of the history. A text longer than the registry's string-variable-limit
 * (default 2000 characters) is stored as an object value in the JSON data format that reads back as the same
 * string; that needs Spin JSON in the engine. An operation that changes something at Twilio (a message or a
 * verification is sent, a code is checked) whose result may need it (Twilio's {@code errorMessage}, assumed to fit
 * 512 characters; the bound is computed per operation over the results the call does not omit) is refused before
 * the call when the engine has no JSON serializer, because a failure to store
 * the result after the call would make the job retry send the message again. After Twilio confirmed such an
 * operation nothing fails the job any more: a result text that cannot be stored because the engine has no JSON
 * serializer is logged at WARN (operation, account, Twilio SID) and its variable is left unset, the others are set.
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

    private static final Logger LOG = LoggerFactory.getLogger(AbstractTwilioDelegate.class);
    private static final int MAX_LOGGED_LENGTH = 200;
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
        int limit = accounts.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int resultLength = action.longestResultText(omitted);
        if (action.changesTwilio() && resultLength > limit) {
            // find out that the engine cannot store the result now, not after Twilio acted: the job retry would
            // send the message again. The bound is that of the results this call stores (omitResults leaves some out)
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "the result '" + action.longestResultName(omitted) + "' may hold a text of " + resultLength
                            + " characters and the string-variable-limit is only " + limit,
                    resultLength);
        }
        // not strict: the local variables of a multi-instance task (loopCounter, the element variable) or of a
        // listener are not parameters; names that look like credentials still fail
        Map<String, Object> result = action.execute(accounts, parameters, EXTRA, false, execution::getVariableTyped);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "twilio"
                : configured.toString().trim();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            if (omitted.contains(entry.getKey())) {
                continue;
            }
            Object raw = entry.getValue();
            if (raw != null && !(raw instanceof CharSequence || raw instanceof Number || raw instanceof Boolean)) {
                if (!action.changesTwilio()) {
                    throw new TwilioException(action.id() + ": Twilio answered an object or a list for the result '"
                            + entry.getKey() + "', which is not a value a process variable can hold (type "
                            + raw.getClass().getSimpleName() + ")");
                }
                // ERR-9: Twilio confirmed the change; only this variable is left unset
                LOG.warn(
                        "Twilio operation '{}' (account '{}') was confirmed (external id: {}) but its result '{}' is"
                                + " not a scalar ({}): leaving the variable '{}{}' unset",
                        action.id(),
                        parameters.get("account") == null ? "default" : printable(parameters.get("account")),
                        printable(externalId(result)),
                        entry.getKey(),
                        raw.getClass().getSimpleName(),
                        prefix,
                        entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                                + entry.getKey().substring(1));
                continue;
            }
            String name = prefix
                    + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                    + entry.getKey().substring(1);
            try {
                variables.put(name, LongText.value(entry.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                if (!action.changesTwilio()) {
                    throw e; // a read confirmed nothing a retry would repeat: fail loudly
                }
                // ERR-9: Twilio confirmed the change, a failure now would make the job retry repeat it; only this
                // variable is left unset, every other failure still fails loudly
                LOG.warn(
                        "Twilio operation '{}' (account '{}') was confirmed (external id: {}) but its result '{}' cannot"
                                + " be stored as variable '{}' ({} characters, more than the string-variable-limit of"
                                + " {}): the engine has no JSON serializer (Spin); leaving the variable unset",
                        action.id(),
                        parameters.get("account") == null ? "default" : printable(parameters.get("account")),
                        printable(externalId(result)),
                        entry.getKey(),
                        name,
                        ((String) entry.getValue()).length(),
                        limit);
            }
        }
        variables.forEach(execution::setVariable);
    }

    /** The Twilio SID of the result (message or verification), for the log. */
    private static String externalId(Map<String, Object> result) {
        Object sid = result.get("messageSid") != null ? result.get("messageSid") : result.get("verificationSid");
        return sid == null ? null : sid.toString();
    }

    /** Text from outside for a log line: control characters replaced, cut to 200 characters. */
    private static String printable(Object value) {
        if (value == null) {
            return "none";
        }
        String text = value.toString();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length() && i < MAX_LOGGED_LENGTH; i++) {
            char c = text.charAt(i);
            int type = Character.getType(c);
            boolean unsafe = Character.isISOControl(c)
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            out.append(unsafe ? '?' : c);
        }
        if (text.length() > MAX_LOGGED_LENGTH) {
            out.append("...");
        }
        return out.toString();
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
