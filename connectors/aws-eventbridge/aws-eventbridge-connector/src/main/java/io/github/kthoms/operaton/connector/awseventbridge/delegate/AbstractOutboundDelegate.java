/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.delegate;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeRegistry;
import io.github.kthoms.operaton.connector.awseventbridge.internal.LongText;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Params;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.DeliveryMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base of the EventBridge delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}, which are local variables of the activity); other local variables are ignored, except that a
 * local variable named like a credential or an endpoint ({@code token}, {@code password}, {@code secret}, {@code url},
 * {@code accessKey}, ...) is refused: those are configuration. For {@code deliveryMode = IMMEDIATE} the result is
 * written as process variables prefixed with the parameter {@code resultPrefix} (default {@code eventbridge}); a
 * result AWS confirmed but the connector cannot store or read leaves its variables unset and is logged at WARN, it never
 * fails the step (the call cannot be undone, a retry would repeat it). After-commit deliveries have no result.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructors find the settings through the engine that runs the task.
 */
public abstract class AbstractOutboundDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractOutboundDelegate.class);
    private static final String RESULT_PREFIX = "resultPrefix";

    private final String action;
    private final List<String> parameterNames;
    private final String defaultPrefix;
    private final AwsEventbridgeRegistry registry;

    AbstractOutboundDelegate(
            String action, List<String> parameterNames, String defaultPrefix, AwsEventbridgeRegistry registry) {
        this.action = action;
        this.parameterNames = parameterNames;
        this.defaultPrefix = defaultPrefix;
        this.registry = registry;
    }

    /** The longest text of a result variable, in characters; with a lower string-variable-limit the engine needs Spin JSON. */
    abstract int longestResult();

    /** Runs the action and writes the results; the call is made at most once. */
    abstract void run(
            AwsEventbridgeRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            String prefix);

    /** Logs that a confirmed call's result could not be written, never the value. */
    final void warnUnset(String variable, RuntimeException e) {
        LOG.warn(
                "{}: the call was confirmed by AWS but the result variable '{}' could not be written and stays unset"
                        + " ({}); a retry of the job would repeat the call",
                action,
                variable,
                e.getClass().getSimpleName());
    }

    @Override
    public void execute(DelegateExecution execution) {
        Params.rejectForbidden(execution.getVariableNamesLocal(), action);
        Map<String, Object> parameters = new HashMap<>();
        for (String name : parameterNames) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        AwsEventbridgeRegistry connections = registry != null ? registry : AwsEventbridgeRegistry.current();
        int limit = connections.stringVariableLimit();
        if (limit < longestResult()
                && new Params(action, parameters)
                                .enumValue("deliveryMode", DeliveryMode.class, DeliveryMode.AFTER_COMMIT)
                        == DeliveryMode.IMMEDIATE) {
            // an accepted call cannot be recalled: a failure to store its result would make every retry repeat it
            ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
            LongText.requireStorable(
                    configuration,
                    action,
                    "the result holds text of up to " + longestResult() + " characters and the string-variable-limit"
                            + " is only " + limit,
                    longestResult());
        }
        Object custom = execution.getVariableLocal(RESULT_PREFIX);
        String prefix = custom == null || custom.toString().isBlank()
                ? defaultPrefix
                : custom.toString().trim();
        run(connections, parameters, execution, prefix);
    }

    /** Sets a result variable; a failure after the confirmed call is logged, never thrown (ERR-9). */
    final void setResult(DelegateExecution execution, String variable, java.util.function.Supplier<Object> value) {
        try {
            execution.setVariable(variable, value.get());
        } catch (RuntimeException e) {
            warnUnset(variable, e);
        }
    }

    final int limitOf(AwsEventbridgeRegistry registry) {
        return registry.stringVariableLimit();
    }
}
