/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.connector;

import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.DeleteAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.QueueMessage;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.ReceiveAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.action.SendAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The connector ids of this extension and what each does. Unknown request parameters fail the call. The response
 * parameters are documented in the README.
 */
enum Operation {
    SEND(SendAction.ID) {
        @Override
        Map<String, Object> run(QueueConnectionRegistry registry, Map<String, Object> parameters) {
            SendOutcome outcome = SendAction.execute(registry, parameters, true, message -> {});
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("deliveryMode", outcome.mode().name());
            response.put("queue", outcome.queue());
            response.put("confirmed", outcome.confirmed());
            if (outcome.result() != null && outcome.result().messageId() != null) {
                response.put("messageId", outcome.result().messageId());
            }
            return response;
        }
    },
    RECEIVE(ReceiveAction.RECEIVE_ID) {
        @Override
        Map<String, Object> run(QueueConnectionRegistry registry, Map<String, Object> parameters) {
            return messages(ReceiveAction.execute(registry, parameters, false, true));
        }
    },
    PEEK(ReceiveAction.PEEK_ID) {
        @Override
        Map<String, Object> run(QueueConnectionRegistry registry, Map<String, Object> parameters) {
            return messages(ReceiveAction.execute(registry, parameters, true, true));
        }
    },
    DELETE(DeleteAction.ID) {
        @Override
        Map<String, Object> run(QueueConnectionRegistry registry, Map<String, Object> parameters) {
            String queue = DeleteAction.execute(registry, parameters, true);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("queue", queue);
            response.put("deleted", true);
            return response;
        }
    };

    private final String id;

    Operation(String id) {
        this.id = id;
    }

    String id() {
        return id;
    }

    abstract Map<String, Object> run(QueueConnectionRegistry registry, Map<String, Object> parameters);

    private static Map<String, Object> messages(ReceiveAction.Result result) {
        List<Map<String, Object>> maps = new ArrayList<>();
        for (QueueMessage message : result.messages()) {
            maps.add(message.toMap());
        }
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("queue", result.queue());
        response.put("count", (long) maps.size());
        response.put("messages", maps);
        // the first message's fields are always present, null for an empty queue (and for the pop receipt of a peek),
        // so
        // an output mapping never reads an unknown name
        QueueMessage first =
                result.messages().isEmpty() ? null : result.messages().get(0);
        response.put("messageId", first == null ? null : first.messageId());
        response.put("popReceipt", first == null ? null : first.popReceipt());
        response.put("body", first == null ? null : first.body());
        response.put("dequeueCount", first == null ? null : first.dequeueCount());
        return response;
    }
}
