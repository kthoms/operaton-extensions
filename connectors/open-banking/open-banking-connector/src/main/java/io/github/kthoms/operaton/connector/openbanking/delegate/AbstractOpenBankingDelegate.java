/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.CallContext;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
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
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base of the Open Banking delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}; other variables are never read, and an input parameter that is no parameter of the
 * action fails the task), and write the result parameters as process variables named {@code <resultPrefix><Name>}
 * (default prefix {@code openBanking}, so {@code openBankingLink}, {@code openBankingStatus}, ...).
 *
 * <p>One parameter exists only for delegates: {@code resultPrefix}. Only text, number and boolean results become
 * variables. The consent {@code link} of a consent creation or renewal is a <em>transient</em> variable ({@code
 * <prefix>Link}): it is a credential for a short time (Tink's carries an authorization code), so it is readable in
 * the same transaction (the next, non-asynchronous step sends it to the applicant) and never written to the
 * runtime or history tables. A text longer than the registry's string-variable-limit (default 2000 characters, for
 * example the list of transactions) is stored as an object value in the JSON data format that reads back as the
 * same string; that needs Spin JSON in the engine. A consent creation whose stored results (at most {@value
 * #CONSENT_TEXT} characters, the longest reference) could need it is refused before the call when the engine has no
 * JSON serializer, because a failure to store the result after the provider created the consent would make the job
 * retry look for it again; after the call a result that still cannot be stored (a provider id longer than
 * expected) is left unset and logged (ERR-9).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructor finds the connections through the engine that runs the task.
 */
public abstract class AbstractOpenBankingDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractOpenBankingDelegate.class);
    private static final Set<String> DELEGATE_ONLY = Set.of("resultPrefix");

    /** The result key of the consent link, which is never stored. */
    private static final String LINK = "link";

    /**
     * The longest text a consent creation stores: the reference (at most 256 characters, the GoCardless check); the
     * ids and statuses are shorter, and the link is transient.
     */
    static final int CONSENT_TEXT = 256;

    private final OpenBankingAction action;
    private final OpenBankingRegistry registry;

    protected AbstractOpenBankingDelegate(OpenBankingAction action, OpenBankingRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = inputParameters(execution);
        OpenBankingRegistry connections = registry != null ? registry : OpenBankingRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        boolean createsConsent =
                action == OpenBankingAction.CONSENT_CREATE || action == OpenBankingAction.CONSENT_RENEW;
        if (createsConsent && CONSENT_TEXT > limit) {
            // find out that the engine cannot store the result now, not after the provider created the consent
            LongText.requireStorable(
                    configuration,
                    action.id(),
                    "the reference may hold " + CONSENT_TEXT + " characters and the string-variable-limit is only "
                            + limit,
                    CONSENT_TEXT);
        }
        Map<String, Object> result =
                action.execute(connections, parameters, DELEGATE_ONLY, CallContext.of(execution, connections.passes()));
        writeResults(execution, parameters, result, limit, configuration, createsConsent);
    }

    /**
     * The task's input parameters and nothing else: the other local variables of the execution (a multi-instance
     * {@code loopCounter}, or every process variable when the task has no input mapping) are no parameters, and a
     * misspelled input parameter fails the task instead of being left out.
     */
    private Map<String, Object> inputParameters(DelegateExecution execution) {
        if (!(execution instanceof ExecutionEntity entity) || entity.getActivity() == null) {
            throw new OpenBankingException(
                    action.id() + ": an Open Banking delegate runs only as the delegate of a service task");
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
     * Converts every result to a storable value first and only then writes them. After a consent was created (ERR-9)
     * a text that cannot be stored because the engine has no JSON serializer must not fail the job (a retry would
     * look for the consent again): that one variable is left unset and a WARN names the operation. A read keeps
     * failing loudly (harmless to repeat).
     */
    private void writeResults(
            DelegateExecution execution,
            Map<String, Object> parameters,
            Map<String, Object> result,
            int limit,
            ProcessEngineConfigurationImpl configuration,
            boolean createsConsent) {
        Object configured = parameters.get("resultPrefix");
        String prefix = configured == null || configured.toString().isBlank() ? "openBanking" : configured.toString();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            String key = entry.getKey();
            String name = prefix + key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1);
            if (LINK.equals(key) && entry.getValue() instanceof String link) {
                // a credential for a short time: usable in this transaction, never persisted (no length limit)
                variables.put(name, Variables.stringValue(link, true));
                continue;
            }
            try {
                variables.put(name, LongText.value(entry.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                if (!createsConsent) {
                    throw e;
                }
                LOG.warn(
                        "Open Banking operation '{}' was confirmed, but the result variable '{}' is left unset: {}",
                        action.id(),
                        name,
                        e.getMessage());
            }
        }
        variables.forEach(execution::setVariable);
    }
}
