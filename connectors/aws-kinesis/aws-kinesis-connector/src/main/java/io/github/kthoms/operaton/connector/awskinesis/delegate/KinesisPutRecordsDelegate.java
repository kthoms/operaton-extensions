/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.delegate;

import io.github.kthoms.operaton.connector.awskinesis.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awskinesis.outbound.PutRecordsAction;
import io.github.kthoms.operaton.connector.awskinesis.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Puts several records to a Kinesis stream in one call ({@code kinesis-put-records}); use as {@code
 * operaton:delegateExpression="${kinesisPutRecords}"} or {@code operaton:class}. Parameters: see {@link
 * PutRecordsAction}. For {@code deliveryMode = IMMEDIATE} the number of records is written as the process variable
 * {@code <resultPrefix>RecordCount}.
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${kinesisPutRecords}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="stream">order-events</operaton:inputParameter>
 *     <operaton:inputParameter name="partitionKey">${orderId}</operaton:inputParameter>
 *     <operaton:inputParameter name="records">${events}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 */
public class KinesisPutRecordsDelegate extends AbstractOutboundDelegate {

    private static final List<String> PARAMETERS = parameters();

    /** Finds the connections through the engine that runs the task. */
    public KinesisPutRecordsDelegate() {
        super(PutRecordsAction.ID, PARAMETERS, null);
    }

    public KinesisPutRecordsDelegate(AwsConnectionRegistry registry) {
        super(PutRecordsAction.ID, PARAMETERS, Objects.requireNonNull(registry, "registry"));
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(PutRecordsAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    SendOutcome send(AwsConnectionRegistry registry, Map<String, Object> parameters) {
        return PutRecordsAction.execute(registry, parameters, false);
    }

    @Override
    boolean resultHasText() {
        return false;
    }

    @Override
    void writeResult(
            DelegateExecution execution,
            String prefix,
            SendOutcome outcome,
            int limit,
            ProcessEngineConfigurationImpl configuration) {
        execution.setVariable(prefix + "RecordCount", (long) outcome.result().recordCount());
    }
}
