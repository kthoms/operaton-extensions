/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.delegate;

import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import io.github.kthoms.operaton.connector.awslambda.internal.Json;
import io.github.kthoms.operaton.connector.awslambda.internal.LambdaInvokeAction;
import io.github.kthoms.operaton.connector.awslambda.internal.LongText;
import io.github.kthoms.operaton.connector.awslambda.internal.Params;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Invokes a Lambda function from a service task, the {@link JavaDelegate} alternative to the
 * {@code lambda-invoke} connector. It takes the same parameters, read from the service task's
 * <em>input parameters</em> ({@code operaton:inputOutput}), and writes the response parameters as
 * process variables named {@code <resultPrefix><Name>} (default prefix {@code lambda}, so
 * {@code lambdaPayload}, {@code lambdaStatusCode}, ...). A function error is thrown as a {@code
 * BpmnError}, as in the connector.
 *
 * <p>Every text of the response (not the echoes {@code functionName} and {@code invocationType}) passes through {@link LongText}: a text longer than the registry's
 * {@code string-variable-limit} is stored as an object value in the JSON data format, which reads back as the same
 * string and needs Spin JSON in the engine. Without it an invocation is refused before the call, see {@link
 * LambdaInvokeAction#executeForVariables}.
 *
 * <p>Two parameters exist only for delegates: {@code sendExecutionContext} (boolean; sends the
 * ids of the process instance, the execution and the activity as the invocation's client context,
 * {@code context.client_context.custom} in the function, so that a function can use the execution
 * id as an idempotency key: a retried job invokes the function again with the same execution id;
 * {@code RequestResponse} only, and exclusive with {@code clientContext}), {@code payloadVariable} (the variable whose value is
 * the payload; a file variable is sent as its content).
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

    private static final Logger LOG = LoggerFactory.getLogger(LambdaInvokeDelegate.class);

    private static final int MAX_LOGGED_ID_LENGTH = 200;

    /**
     * Result keys stored unconverted (CFG-9): {@code functionName} is the process's own input echoed back and {@code
     * invocationType} is one of two short constants; neither is a text of the external system.
     */
    private static final Set<String> PASS_THROUGH = Set.of("functionName", "invocationType");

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
        LambdaRegistry connections = registry != null ? registry : LambdaRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        Map<String, Object> result = LambdaInvokeAction.executeForVariables(connections, call, configuration);
        int limit = connections.stringVariableLimit();

        Object configuredPrefix = parameters.get("resultPrefix");
        String prefix = configuredPrefix == null || configuredPrefix.toString().isBlank()
                ? "lambda"
                : configuredPrefix.toString();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            String name = prefix + capitalize(entry.getKey());
            if (value instanceof CharSequence text) {
                if (!PASS_THROUGH.contains(entry.getKey())) {
                    try {
                        value = LongText.textValue(text.toString(), limit, configuration);
                    } catch (LongText.MissingSerializerException e) {
                        // ERR-9: the function was invoked (a synchronous call is refused before the call without the
                        // serializer, so this is an Event invocation whose answer carried a longer text than
                        // expected); a failure now would make the job retry invoke it again, so this one variable
                        // stays unset and the others are still set
                        LOG.warn(
                                "lambda-invoke invoked function '{}' ({} invocation, request id '{}') but cannot store"
                                        + " the result variable '{}' ({} characters): {} Leaving it unset.",
                                sanitise(String.valueOf(result.get("functionName"))),
                                result.get("invocationType"),
                                sanitise(String.valueOf(result.get("requestId"))),
                                name,
                                text.length(),
                                e.getMessage());
                        continue;
                    }
                }
            } else if (value != null && !(value instanceof Number) && !(value instanceof Boolean)) {
                continue; // payloadBytes: the raw response is not a process variable
            }
            execution.setVariable(name, value);
        }
    }

    /** A value for a log line: control characters replaced, cut to {@value #MAX_LOGGED_ID_LENGTH} characters. */
    private static String sanitise(String id) {
        String clean = id.replaceAll("\\p{Cntrl}", "_");
        return clean.length() <= MAX_LOGGED_ID_LENGTH ? clean : clean.substring(0, MAX_LOGGED_ID_LENGTH);
    }

    private static String capitalize(String name) {
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
    }
}
