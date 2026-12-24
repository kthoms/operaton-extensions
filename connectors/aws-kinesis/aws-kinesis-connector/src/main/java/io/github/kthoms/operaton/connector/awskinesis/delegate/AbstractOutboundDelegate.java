/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.delegate;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.internal.LongText;
import io.github.kthoms.operaton.connector.awskinesis.internal.Params;
import io.github.kthoms.operaton.connector.awskinesis.outbound.DeliveryMode;
import io.github.kthoms.operaton.connector.awskinesis.outbound.SendOutcome;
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
 * Base of the Kinesis delegates, the {@link JavaDelegate} alternative to the connectors. They take the same parameters
 * as the connector of the same name, read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}, which are local variables of the activity); other local variables are ignored, except that a
 * local variable named like a credential or endpoint ({@link Params#CREDENTIAL_NAMES}) fails the task. For {@code
 * deliveryMode = IMMEDIATE} the result is written as process variables with the prefix of the parameter {@code
 * resultPrefix} (default {@code kinesis}); after-commit sends have no result.
 *
 * <p>Once Kinesis has confirmed the records, writing the result variables never fails the task (a retry would put the
 * records again): a result that cannot be written is logged at WARN and its variables stay unset.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument
 * constructors find the connections through the engine that runs the task.
 */
public abstract class AbstractOutboundDelegate implements JavaDelegate {

    static final String RESULT_PREFIX = "resultPrefix";
    static final String DEFAULT_PREFIX = "kinesis";

    private static final Logger LOG = LoggerFactory.getLogger(AbstractOutboundDelegate.class);

    /**
     * The longest result text of a put: a shard id has at most 128 characters and a sequence number matches {@code
     * 0|([1-9]\d{0,128})}, so at most 129 digits (the response elements of
     * https://docs.aws.amazon.com/kinesis/latest/APIReference/API_PutRecord.html).
     */
    static final int LONGEST_RESULT = 129;

    private final String id;
    private final List<String> parameterNames;
    private final AwsConnectionRegistry registry;

    AbstractOutboundDelegate(String id, List<String> parameterNames, AwsConnectionRegistry registry) {
        this.id = id;
        this.parameterNames = parameterNames;
        this.registry = registry;
    }

    /** Puts the records with the registry and the parameters. */
    abstract SendOutcome send(AwsConnectionRegistry registry, Map<String, Object> parameters);

    /** Writes the result of a confirmed {@code IMMEDIATE} call. */
    abstract void writeResult(
            DelegateExecution execution,
            String prefix,
            SendOutcome outcome,
            int limit,
            ProcessEngineConfigurationImpl configuration);

    /** Whether the result of {@code IMMEDIATE} holds texts that may exceed the string-variable-limit. */
    abstract boolean resultHasText();

    @Override
    public void execute(DelegateExecution execution) {
        // a local variable named like a credential is refused, not ignored: the connection's credentials come from
        // configuration only, and the model must not carry them
        Params.refuseCredentialNames(id, execution.getVariableNamesLocal());
        Map<String, Object> parameters = new HashMap<>();
        for (String name : parameterNames) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        AwsConnectionRegistry connections = registry != null ? registry : AwsConnectionRegistry.current();
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (resultHasText()
                && limit < LONGEST_RESULT
                && new Params(id, parameters).enumValue("deliveryMode", DeliveryMode.class, DeliveryMode.AFTER_COMMIT)
                        == DeliveryMode.IMMEDIATE) {
            // records that were put cannot be recalled: a failure to store their sequence number would make every
            // retry put them again
            LongText.requireStorable(
                    configuration,
                    id,
                    "the result holds a shard id and a sequence number of up to " + LONGEST_RESULT
                            + " characters and the string-variable-limit is only " + limit,
                    LONGEST_RESULT);
        }
        SendOutcome outcome = send(connections, parameters);
        if (outcome.result() == null) {
            return;
        }
        Object custom = execution.getVariableLocal(RESULT_PREFIX);
        String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
        try {
            writeResult(execution, prefix, outcome, limit, configuration);
        } catch (RuntimeException e) {
            // ERR-9: Kinesis confirmed the records; failing the job now would put them again
            LOG.warn(
                    "{}: Kinesis accepted the records but the result variables with the prefix '{}' could not be"
                            + " written ({}); they stay unset",
                    id,
                    prefix,
                    e.getClass().getSimpleName());
        }
    }
}
