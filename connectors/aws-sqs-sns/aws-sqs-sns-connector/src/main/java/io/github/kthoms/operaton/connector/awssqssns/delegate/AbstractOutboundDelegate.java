/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.delegate;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SendOutcome;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Base of the SQS and SNS delegates, the {@link JavaDelegate} alternative to the connectors. They take the same
 * parameters as the connector of the same name, read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}, which are local variables of the activity); other local variables are ignored. For {@code
 * deliveryMode = IMMEDIATE} the result is written as the process variables {@code <resultPrefix>MessageId} and {@code
 * <resultPrefix>SequenceNumber} (FIFO only); the prefix is the parameter {@code resultPrefix}, default {@code sqs} or
 * {@code sns}. After-commit sends have no result.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructors find the connections through the engine that runs the task.
 */
public abstract class AbstractOutboundDelegate implements JavaDelegate {

    private static final String RESULT_PREFIX = "resultPrefix";

    private final List<String> parameterNames;
    private final String defaultPrefix;
    private final AwsConnectionRegistry registry;

    AbstractOutboundDelegate(List<String> parameterNames, String defaultPrefix, AwsConnectionRegistry registry) {
        this.parameterNames = parameterNames;
        this.defaultPrefix = defaultPrefix;
        this.registry = registry;
    }

    /** Sends the message with the registry and the parameters. */
    abstract SendOutcome send(
            AwsConnectionRegistry registry, Map<String, Object> parameters, DelegateExecution execution);

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : parameterNames) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        SendOutcome outcome =
                send(registry != null ? registry : AwsConnectionRegistry.current(), parameters, execution);
        if (outcome.result() != null) {
            Object custom = execution.getVariableLocal(RESULT_PREFIX);
            String prefix = custom == null || custom.toString().isBlank() ? defaultPrefix : custom.toString();
            execution.setVariable(prefix + "MessageId", outcome.result().messageId());
            if (outcome.result().sequenceNumber() != null) {
                execution.setVariable(
                        prefix + "SequenceNumber", outcome.result().sequenceNumber());
            }
        }
    }
}
