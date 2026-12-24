/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.delegate;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.SendAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.LongText;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends a message to a queue ({@code azure-storage-queue-send}); use as {@code
 * operaton:delegateExpression="${azureStorageQueueSend}"} or {@code operaton:class}. It takes the parameters of {@link
 * SendAction}. With {@code deliveryMode} {@code IMMEDIATE} the id the service assigned is written as the process variable
 * {@code <resultPrefix>MessageId} (a text longer than the {@code string-variable-limit} as a JSON object value, see
 * {@link LongText}); the message is already in the queue then, so a failure to store the id never fails the step (a retry
 * would send the message again): it is logged at WARN and the variable stays unset. After commit (the default) the id is
 * not known when the step ends and no variable is written.
 *
 * <pre>{@code
 * <serviceTask id="enqueue" operaton:delegateExpression="${azureStorageQueueSend}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="queue">work-items</operaton:inputParameter>
 *     <operaton:inputParameter name="message">${workItem}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 */
public class QueueSendDelegate extends AbstractQueueDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(QueueSendDelegate.class);

    private static final List<String> PARAMETERS = parameters0();

    /** Finds the connections through the engine that runs the task. */
    public QueueSendDelegate() {
        super(null);
    }

    public QueueSendDelegate(QueueConnectionRegistry registry) {
        super(require(registry));
    }

    private static List<String> parameters0() {
        List<String> names = new ArrayList<>(SendAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    String id() {
        return SendAction.ID;
    }

    @Override
    List<String> parameters() {
        return PARAMETERS;
    }

    @Override
    void run(
            DelegateExecution execution,
            QueueConnectionRegistry connections,
            Map<String, Object> parameters,
            String prefix,
            ProcessEngineConfigurationImpl configuration) {
        SendOutcome outcome = SendAction.execute(connections, parameters, false, message -> {});
        if (!outcome.confirmed()) {
            return;
        }
        // ERR-9: the service confirmed the message; nothing below may fail the step
        String id = outcome.result() == null ? null : outcome.result().messageId();
        if (id == null) {
            LOG.warn(
                    "Azure Queue Storage confirmed a message to queue {} without a message id; {}MessageId stays unset"
                            + " (process instance {}, activity {})",
                    outcome.queue(),
                    prefix,
                    execution.getProcessInstanceId(),
                    execution.getCurrentActivityId());
            return;
        }
        try {
            execution.setVariable(
                    prefix + "MessageId", LongText.textValue(id, connections.stringVariableLimit(), configuration));
        } catch (RuntimeException e) {
            // any failure of storing: the id and the message text are not logged (the id may be what failed)
            LOG.warn(
                    "The message to queue {} was sent, but its id cannot be stored ({}); {}MessageId stays unset"
                            + " (process instance {}, activity {})",
                    outcome.queue(),
                    e.getClass().getSimpleName(),
                    prefix,
                    execution.getProcessInstanceId(),
                    execution.getCurrentActivityId());
        }
    }
}
