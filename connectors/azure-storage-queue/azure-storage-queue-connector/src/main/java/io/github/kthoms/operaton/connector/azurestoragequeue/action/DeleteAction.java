/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.action;

import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueException;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnection;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.Params;
import io.github.kthoms.operaton.connector.azurestoragequeue.internal.QueueNames;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Deletes a message that {@code azure-storage-queue-receive} returned ({@code azure-storage-queue-delete}). Stateless and
 * thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code connection}</td><td>name of the connection; default: the default connection</td></tr>
 *   <tr><td>{@code queue}</td><td>required: the queue the message was received from</td></tr>
 *   <tr><td>{@code messageId}</td><td>required: the id of the message</td></tr>
 *   <tr><td>{@code popReceipt}</td><td>required: the receipt of the receive</td></tr>
 * </table>
 *
 * A message the service no longer knows, or a pop receipt that is no longer valid (the visibility timeout ended and the
 * message was received again), fails the call: the step must not claim a deletion that did not happen.
 */
public final class DeleteAction {

    public static final String ID = "azure-storage-queue-delete";

    public static final String CONNECTION = "connection";
    public static final String QUEUE = "queue";
    public static final String MESSAGE_ID = "messageId";
    public static final String POP_RECEIPT = "popReceipt";

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(CONNECTION, QUEUE, MESSAGE_ID, POP_RECEIPT);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);

    private DeleteAction() {}

    /**
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate)
     * @return the name of the queue the message was deleted from
     * @throws IllegalArgumentException for a missing or malformed parameter
     * @throws AzureStorageQueueException when the message or its pop receipt is no longer valid, or the call fails
     */
    public static String execute(QueueConnectionRegistry registry, Map<String, Object> parameters, boolean strict) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        QueueConnection connection = registry.connection(params.text(CONNECTION));
        String queue = QueueNames.check(params.requiredText(QUEUE).trim());
        String messageId = params.requiredText(MESSAGE_ID);
        String popReceipt = params.requiredText(POP_RECEIPT);
        if (!connection.delete(queue, messageId, popReceipt)) {
            throw new AzureStorageQueueException("Azure Queue Storage connection '" + connection.name()
                    + "': the message was not deleted: the service does not know the message or the pop receipt any more"
                    + " (its visibility timeout ended and it may have been received again)");
        }
        return queue;
    }
}
