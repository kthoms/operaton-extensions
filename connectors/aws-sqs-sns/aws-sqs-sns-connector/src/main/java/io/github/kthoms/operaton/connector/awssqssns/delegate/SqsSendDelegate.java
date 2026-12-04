/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.delegate;

import io.github.kthoms.operaton.connector.awssqssns.AwsConnectionRegistry;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.awssqssns.outbound.SqsSendAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Sends a message to an SQS queue ({@code sqs-send}); use as {@code operaton:delegateExpression="${sqsSend}"} or
 * {@code operaton:class}. Parameters and results: see {@link AbstractOutboundDelegate} and {@link SqsSendAction}.
 *
 * <pre>{@code
 * <serviceTask id="notify" operaton:delegateExpression="${sqsSend}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="queue">order-events</operaton:inputParameter>
 *     <operaton:inputParameter name="body">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 */
public class SqsSendDelegate extends AbstractOutboundDelegate {

    private static final List<String> PARAMETERS = parameters();

    /** Finds the connections through the engine that runs the task. */
    public SqsSendDelegate() {
        super(PARAMETERS, "sqs", null);
    }

    public SqsSendDelegate(AwsConnectionRegistry registry) {
        super(PARAMETERS, "sqs", java.util.Objects.requireNonNull(registry, "registry"));
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(SqsSendAction.PARAMETERS);
        names.add("resultPrefix");
        return List.copyOf(names);
    }

    @Override
    SendOutcome send(AwsConnectionRegistry registry, Map<String, Object> parameters, DelegateExecution execution) {
        return SqsSendAction.execute(registry, parameters, execution, false);
    }
}
