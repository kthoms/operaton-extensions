/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.delegate;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueException;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.QueueMessage;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.ReceiveAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.LongText;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Values;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * Receives ({@code azure-storage-queue-receive}) or peeks ({@code azure-storage-queue-peek}) messages; use as {@code
 * operaton:delegateExpression="${azureStorageQueueReceive}"} or {@code ${azureStorageQueuePeek}}, or {@code
 * operaton:class}. It takes the parameters of {@link ReceiveAction}. Results, as process variables named {@code
 * <resultPrefix><Name>}:
 *
 * <ul>
 *   <li>{@code Count}: the number of messages (a {@code Long}); 0 for an empty queue, which is not an error;
 *   <li>{@code Messages}: a JSON array with one object per message ({@code messageId}, {@code popReceipt}, {@code
 *       body}, {@code dequeueCount}, {@code insertionTime}, {@code expirationTime}, {@code timeNextVisible});
 *   <li>{@code MessageId}, {@code PopReceipt}, {@code Body}, {@code DequeueCount}: those of the first message, or {@code
 *       null} when there is none (so a loop never sees the values of the last round).
 * </ul>
 *
 * Texts longer than the {@code string-variable-limit} are stored as JSON object values (see {@link LongText}). When the
 * results cannot be stored (such a text and no Spin JSON in the engine), the messages of a receive are made visible again
 * at once and the step fails; a receive has no effect that a retry repeats, except that each receive counts in the
 * message's dequeue count.
 */
public class QueueReceiveDelegate extends AbstractQueueDelegate {

    private static final List<String> RECEIVE_PARAMETERS = withPrefix(ReceiveAction.RECEIVE_PARAMETERS);
    private static final List<String> PEEK_PARAMETERS = withPrefix(ReceiveAction.PEEK_PARAMETERS);

    private final boolean peek;

    /** A receive; finds the connections through the engine that runs the task. */
    public QueueReceiveDelegate() {
        this(false);
    }

    /** A receive or a peek; finds the connections through the engine that runs the task. */
    public QueueReceiveDelegate(boolean peek) {
        super(null);
        this.peek = peek;
    }

    /** A receive or a peek with the given connections. */
    public QueueReceiveDelegate(QueueConnectionRegistry registry, boolean peek) {
        super(require(registry));
        this.peek = peek;
    }

    private static List<String> withPrefix(List<String> names) {
        List<String> all = new ArrayList<>(names);
        all.add(RESULT_PREFIX);
        return List.copyOf(all);
    }

    @Override
    String id() {
        return peek ? ReceiveAction.PEEK_ID : ReceiveAction.RECEIVE_ID;
    }

    @Override
    List<String> parameters() {
        return peek ? PEEK_PARAMETERS : RECEIVE_PARAMETERS;
    }

    @Override
    void run(
            DelegateExecution execution,
            QueueConnectionRegistry connections,
            Map<String, Object> parameters,
            String prefix,
            ProcessEngineConfigurationImpl configuration) {
        ReceiveAction.Result result = ReceiveAction.execute(connections, parameters, peek, false);
        int limit = connections.stringVariableLimit();
        Object messages;
        Object messageId = null;
        Object popReceipt = null;
        Object body = null;
        Object dequeueCount = null;
        try {
            List<Map<String, Object>> maps = new ArrayList<>();
            for (QueueMessage message : result.messages()) {
                maps.add(message.toMap());
            }
            messages = LongText.textValue(Values.MAPPER.writeValueAsString(maps), limit, configuration);
            if (!result.messages().isEmpty()) {
                QueueMessage first = result.messages().get(0);
                messageId = LongText.textValue(first.messageId(), limit, configuration);
                popReceipt = LongText.textValue(first.popReceipt(), limit, configuration);
                body = LongText.textValue(first.body(), limit, configuration);
                dequeueCount = first.dequeueCount();
            }
            execution.setVariable(prefix + "Count", (long) result.messages().size());
            execution.setVariable(prefix + "Messages", messages);
            execution.setVariable(prefix + "MessageId", messageId);
            execution.setVariable(prefix + "PopReceipt", popReceipt);
            execution.setVariable(prefix + "Body", body);
            execution.setVariable(prefix + "DequeueCount", dequeueCount);
        } catch (AzureStorageQueueException e) {
            release(result);
            throw e;
        } catch (JsonProcessingException e) {
            release(result);
            // not chained: the message of the parser may quote the message text
            throw new AzureStorageQueueException(
                    "Azure Queue Storage connection '" + result.connection().name()
                            + "', queue '" + result.queue() + "': cannot write the received messages as JSON ("
                            + e.getClass().getSimpleName() + ")");
        } catch (RuntimeException e) {
            // storing a variable failed: the messages were taken, give them back
            release(result);
            throw e;
        }
    }

    private void release(ReceiveAction.Result result) {
        if (!peek) {
            ReceiveAction.release(result);
        }
    }
}
