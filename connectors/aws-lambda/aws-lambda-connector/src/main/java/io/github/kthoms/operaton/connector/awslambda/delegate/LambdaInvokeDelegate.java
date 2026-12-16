/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.delegate;

import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import io.github.kthoms.operaton.connector.awslambda.internal.Json;
import io.github.kthoms.operaton.connector.awslambda.internal.LambdaInvokeAction;
import io.github.kthoms.operaton.connector.awslambda.internal.Params;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Invokes a Lambda function from a service task, the {@link JavaDelegate} alternative to the
 * {@code lambda-invoke} connector. It takes the same parameters, read from the service task's
 * <em>input parameters</em> ({@code operaton:inputOutput}), and writes the response parameters as
 * process variables named {@code <resultPrefix><Name>} (default prefix {@code lambda}, so
 * {@code lambdaPayload}, {@code lambdaStatusCode}, ...). A function error is thrown as a {@code
 * BpmnError}, as in the connector.
 *
 * <p>Three parameters exist only for delegates: {@code sendExecutionContext} (boolean; sends the
 * ids of the process instance, the execution and the activity as the invocation's client context,
 * {@code context.client_context.custom} in the function, so that a function can use the execution
 * id as an idempotency key: a retried job invokes the function again with the same execution id;
 * {@code RequestResponse} only, and exclusive with {@code clientContext}), {@code payloadVariable} (the variable whose value is
 * the payload; a file variable is sent as its content) and, because a delegate can use file
 * variables, a response that does not fit a string variable is stored as the file variable
 * {@code <resultPrefix>PayloadFile} ({@code payloadOverflow} is then {@code true}).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the connections through the engine that runs the task.
 */
public class LambdaInvokeDelegate implements JavaDelegate {

    /** Local variable names that are never read as input, in lower case: credentials and endpoints are configuration. */
    private static final Set<String> REFUSED_NAMES = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "accesskey",
            "secretkey",
            "sessiontoken",
            "profile",
            "endpoint",
            "region");

    private final LambdaRegistry registry;

    /** Finds the connections through the engine that runs the task. */
    public LambdaInvokeDelegate() {
        this.registry = null;
    }

    public LambdaInvokeDelegate(LambdaRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        for (String local : execution.getVariablesLocal().keySet()) {
            if (REFUSED_NAMES.contains(local.toLowerCase(Locale.ROOT))) {
                throw new LambdaConnectorException(
                        LambdaInvokeAction.ID + ": the local variable '" + local
                                + "' is refused as input: credentials and endpoints are set in the configuration, never per call");
            }
        }
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        Object payloadVariable = parameters.get("payloadVariable");
        if (payloadVariable != null && !payloadVariable.toString().isBlank()) {
            TypedValue typed = execution.getVariableTyped(payloadVariable.toString());
            if (typed == null) {
                throw new LambdaConnectorException(LambdaInvokeAction.ID + ": the payload variable '" + payloadVariable
                        + "' does not exist in " + execution.getId());
            }
            parameters.put("payload", typed instanceof FileValue ? typed : typed.getValue());
        }
        if (new Params(LambdaInvokeAction.ID, parameters).bool("sendExecutionContext", false)) {
            if (parameters.get("clientContext") != null
                    && !parameters.get("clientContext").toString().isBlank()) {
                throw new LambdaConnectorException(
                        LambdaInvokeAction.ID + ": 'sendExecutionContext' and 'clientContext' are mutually exclusive");
            }
            Map<String, Object> custom = new LinkedHashMap<>();
            custom.put("operatonProcessInstanceId", execution.getProcessInstanceId());
            custom.put("operatonExecutionId", execution.getId());
            custom.put("operatonActivityId", execution.getCurrentActivityId());
            parameters.put("clientContext", Json.write(Map.of("custom", custom)));
        }
        // only the parameters of the operation reach the action; other local variables belong to the modeller
        Map<String, Object> call = new HashMap<>(parameters);
        call.keySet().retainAll(LambdaInvokeAction.PARAMETER_NAMES);
        Map<String, Object> result =
                registry != null ? LambdaInvokeAction.execute(registry, call) : LambdaInvokeAction.execute(call);

        Object configuredPrefix = parameters.get("resultPrefix");
        String prefix = configuredPrefix == null || configuredPrefix.toString().isBlank()
                ? "lambda"
                : configuredPrefix.toString();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(prefix + capitalize(entry.getKey()), value);
            }
        }
        if (Boolean.TRUE.equals(result.get("payloadOverflow"))) {
            execution.setVariable(
                    prefix + "PayloadFile",
                    Variables.fileValue("payload.json")
                            .file((byte[]) result.get("payloadBytes"))
                            .mimeType("application/json")
                            .create());
        }
    }

    private static String capitalize(String name) {
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
