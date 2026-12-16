/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.delegate;

import io.github.kthoms.operaton.connector.msgraph.GraphAccountRegistry;
import io.github.kthoms.operaton.connector.msgraph.GraphDownload;
import io.github.kthoms.operaton.connector.msgraph.GraphException;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import io.github.kthoms.operaton.connector.msgraph.internal.LongText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Base of the Microsoft Graph delegates, the {@link JavaDelegate} alternative to the connectors.
 * They take the same parameters as the connector of the same name, read from the service task's
 * <em>input parameters</em> ({@code operaton:inputOutput}), and write the response parameters as
 * process variables named {@code <resultPrefix><Name>} (default prefix {@code msgraph}, so {@code
 * msgraphItemId}, {@code msgraphWebUrl}, ...). Only text, number and boolean results become
 * variables; lists are available as their {@code ...Json} text. A text over the registry's
 * string-variable-limit (default 2000 characters, the text column on Oracle; typically {@code
 * itemsJson}) is stored as an object value in the JSON
 * data format, which needs Spin JSON in the engine; without it the task fails with an explanation. A write
 * whose result may exceed the limit (see {@link GraphAction#writeResultLength}) is refused before the call
 * without Spin, because a failure after Graph applied the write would make the job retry repeat it.
 *
 * <p>Three parameters exist only for delegates, because a delegate can use typed variables directly:
 * {@code contentVariable} (upload: the variable to upload, a file variable keeps its file name and
 * content type), {@code attachmentVariables} (mail: comma-separated names of file variables to attach)
 * and {@code targetVariable} (download: the file variable that receives the file, default {@code
 * <resultPrefix>Content}).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the accounts through the engine that runs the task. A failure that
 * {@code bpmnErrorOn} selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractGraphDelegate implements JavaDelegate {

    /** Local variable names that are never read as input, in lower case: credentials and endpoints are configuration. */
    private static final Set<String> REFUSED_NAMES = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "tenantid",
            "clientid",
            "clientsecret",
            "certificatekeystore",
            "certificatekeystorepassword",
            "certificatekeystoretype",
            "certificatealias",
            "refreshtoken",
            "truststore",
            "truststorepassword",
            "truststoretype",
            "authority",
            "baseurl",
            "scope");

    private final GraphAction action;
    private final GraphAccountRegistry registry;

    protected AbstractGraphDelegate(GraphAction action, GraphAccountRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        for (String local : execution.getVariablesLocal().keySet()) {
            if (REFUSED_NAMES.contains(local.toLowerCase(Locale.ROOT))) {
                throw new GraphException(
                        action.id() + ": the local variable '" + local
                                + "' is refused as input: credentials and endpoints are set in the configuration, never per call");
            }
        }
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        String contentVariable = text(parameters.get("contentVariable"));
        if (contentVariable != null) {
            parameters.put("content", typedValue(execution, contentVariable));
        }
        String attachmentVariables = text(parameters.get("attachmentVariables"));
        if (attachmentVariables != null) {
            List<Object> attachments = new ArrayList<>();
            for (String name : attachmentVariables.split("[,;]")) {
                if (!name.isBlank()) {
                    attachments.add(typedValue(execution, name.trim()));
                }
            }
            parameters.put("attachments", attachments);
        }
        GraphAccountRegistry accounts = registry != null ? registry : GraphAccountRegistry.current();
        int limit = accounts.stringVariableLimit();
        // only the parameters of the operation reach the action; other local variables belong to the modeller
        Map<String, Object> call = action.accepted(parameters);
        int writeResultLength = action.writeResultLength(
                accounts.account(text(call.get("account"))).config(), call);
        if (writeResultLength > limit) {
            // a write whose result may not fit a string variable: find out that the engine cannot store it now,
            // not after Microsoft Graph applied the write, because the job retry would repeat it
            LongText.requireStorable(
                    (ProcessEngineConfigurationImpl)
                            execution.getProcessEngine().getProcessEngineConfiguration(),
                    action.id(),
                    "the result may hold a text of " + writeResultLength
                            + " characters and the string-variable-limit is only " + limit,
                    writeResultLength);
        }
        Map<String, Object> result = action.execute(accounts, call);
        writeResults(execution, parameters, result, limit);
    }

    /**
     * Converts every result to a storable variable value first and only then writes them, so a text
     * that cannot be stored leaves no partial result. Package-private for the unit test.
     */
    void writeResults(
            DelegateExecution execution,
            Map<String, Object> parameters,
            Map<String, Object> result,
            int stringVariableLimit) {
        String prefix = text(parameters.get("resultPrefix")) != null ? text(parameters.get("resultPrefix")) : "msgraph";
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) execution.getProcessEngine().getProcessEngineConfiguration();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof GraphDownload download) {
                String target = text(parameters.get("targetVariable")) != null
                        ? text(parameters.get("targetVariable"))
                        : prefix + "Content";
                variables.put(target, download.getFileValue());
            } else if (value == null
                    || value instanceof CharSequence
                    || value instanceof Number
                    || value instanceof Boolean) {
                String name = variableName(prefix, entry.getKey());
                Object plain = value instanceof CharSequence chars ? chars.toString() : value;
                variables.put(name, LongText.variableValue(name, plain, stringVariableLimit, configuration));
            }
        }
        // converted before the first write, so a text that cannot be stored leaves no partial result
        variables.forEach(execution::setVariable);
    }

    private Object typedValue(DelegateExecution execution, String variable) {
        TypedValue typed = execution.getVariableTyped(variable);
        if (typed == null) {
            throw new GraphException(
                    action.id() + ": the variable '" + variable + "' does not exist in " + execution.getId());
        }
        return typed instanceof FileValue ? typed : typed.getValue();
    }

    private static String variableName(String prefix, String name) {
        return prefix + name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
