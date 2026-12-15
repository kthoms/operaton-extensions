/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.delegate;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.internal.LongText;
import io.github.kthoms.operaton.connector.awssqssns.internal.Params;
import io.github.kthoms.operaton.connector.awssqssns.outbound.DeliveryMode;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SendOutcome;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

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

    /**
     * The longest result text of a send: a message id is a UUID of 36 characters (the examples of
     * https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_SendMessage.html and
     * https://docs.aws.amazon.com/sns/latest/api/API_Publish.html; the documentation states no maximum) and a FIFO
     * sequence number is 128 bits, at most 39 digits. Only {@code IMMEDIATE} sends return them.
     */
    private static final int LONGEST_RESULT = 64;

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
        AwsConnectionRegistry connections = registry != null ? registry : AwsConnectionRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (limit < LONGEST_RESULT
                && new Params(defaultPrefix, parameters)
                                .enumValue("deliveryMode", DeliveryMode.class, DeliveryMode.AFTER_COMMIT)
                        == DeliveryMode.IMMEDIATE) {
            // a message that was sent cannot be recalled: a failure to store its id would make every retry send it
            // again
            LongText.requireStorable(
                    configuration,
                    defaultPrefix,
                    "the result holds a message id of up to " + LONGEST_RESULT
                            + " characters and the string-variable-limit is only " + limit,
                    LONGEST_RESULT);
        }
        SendOutcome outcome = send(connections, parameters, execution);
        if (outcome.result() != null) {
            Object custom = execution.getVariableLocal(RESULT_PREFIX);
            String prefix = custom == null || custom.toString().isBlank() ? defaultPrefix : custom.toString();
            execution.setVariable(
                    prefix + "MessageId", LongText.value(outcome.result().messageId(), limit, configuration));
            if (outcome.result().sequenceNumber() != null) {
                execution.setVariable(
                        prefix + "SequenceNumber",
                        LongText.value(outcome.result().sequenceNumber(), limit, configuration));
            }
        }
    }
}
