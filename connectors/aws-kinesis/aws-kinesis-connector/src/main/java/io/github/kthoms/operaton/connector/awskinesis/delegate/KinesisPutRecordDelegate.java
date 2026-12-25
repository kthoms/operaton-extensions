/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.delegate;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.internal.LongText;
import io.github.kthoms.operaton.connector.awskinesis.outbound.PutRecordAction;
import io.github.kthoms.operaton.connector.awskinesis.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Puts one record to a Kinesis stream ({@code kinesis-put-record}); use as {@code
 * operaton:delegateExpression="${kinesisPutRecord}"} or {@code operaton:class}. Parameters: see {@link
 * PutRecordAction}. For {@code deliveryMode = IMMEDIATE} the variables {@code <resultPrefix>ShardId} and {@code
 * <resultPrefix>SequenceNumber} are written (a text longer than the {@code string-variable-limit} as a JSON object
 * value, see {@link LongText}); they stay unset when Kinesis confirmed the record but the answer could not be read.
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${kinesisPutRecord}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="stream">order-events</operaton:inputParameter>
 *     <operaton:inputParameter name="partitionKey">${orderId}</operaton:inputParameter>
 *     <operaton:inputParameter name="data">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 */
public class KinesisPutRecordDelegate extends AbstractOutboundDelegate {

    private static final List<String> PARAMETERS = parameters();

    /** Finds the connections through the engine that runs the task. */
    public KinesisPutRecordDelegate() {
        super(PutRecordAction.ID, PARAMETERS, null);
    }

    public KinesisPutRecordDelegate(AwsConnectionRegistry registry) {
        super(PutRecordAction.ID, PARAMETERS, Objects.requireNonNull(registry, "registry"));
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(PutRecordAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    SendOutcome send(AwsConnectionRegistry registry, Map<String, Object> parameters) {
        return PutRecordAction.execute(registry, parameters, false);
    }

    @Override
    boolean resultHasText() {
        return true;
    }

    @Override
    void writeResult(
            DelegateExecution execution,
            String prefix,
            SendOutcome outcome,
            int limit,
            ProcessEngineConfigurationImpl configuration) {
        if (outcome.result().shardId() != null) {
            execution.setVariable(
                    prefix + "ShardId", LongText.value(outcome.result().shardId(), limit, configuration));
        }
        if (outcome.result().sequenceNumber() != null) {
            execution.setVariable(
                    prefix + "SequenceNumber", LongText.value(outcome.result().sequenceNumber(), limit, configuration));
        }
    }
}
