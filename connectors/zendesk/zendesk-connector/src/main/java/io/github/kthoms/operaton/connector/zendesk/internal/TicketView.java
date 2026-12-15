/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.internal;

import io.github.kthoms.operaton.connector.zendesk.ZendeskException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the parts of a ticket (as Zendesk returns it) that the operations hand to the process. A
 * member that the ticket does not have is {@code null}. Not API.
 */
final class TicketView {

    private TicketView() {}

    /** The short form of a ticket, as the entries of a search result. */
    static Map<String, Object> brief(Map<String, Object> ticket) {
        Map<String, Object> view = new HashMap<>();
        view.put("id", id(ticket));
        view.put("subject", ticket.get("subject"));
        view.put("status", ticket.get("status"));
        view.put("priority", ticket.get("priority"));
        view.put("assigneeId", ticket.get("assignee_id"));
        view.put("requesterId", ticket.get("requester_id"));
        view.put("updatedAt", ticket.get("updated_at"));
        return view;
    }

    /** The full form of a ticket, the result of {@code zendesk-get-ticket}. */
    static Map<String, Object> detail(Map<String, Object> ticket) {
        Map<String, Object> view = brief(ticket);
        view.put("description", ticket.get("description"));
        view.put("type", ticket.get("type"));
        view.put("groupId", ticket.get("group_id"));
        view.put("organizationId", ticket.get("organization_id"));
        view.put("externalId", ticket.get("external_id"));
        view.put("createdAt", ticket.get("created_at"));
        List<String> tags = tags(ticket);
        view.put("tags", tags);
        view.put("tagsJson", Json.write(tags));
        Object custom = ticket.get("custom_fields");
        view.put("customFieldsJson", custom == null ? null : Json.write(custom));
        return view;
    }

    /** The numeric id of a ticket object; a ticket without one is not a ticket answer. */
    static Object id(Map<String, Object> ticket) {
        if (!(ticket.get("id") instanceof Number id)) {
            throw new ZendeskException("Zendesk answered a ticket without a numeric 'id'");
        }
        return id;
    }

    private static List<String> tags(Map<String, Object> ticket) {
        List<String> tags = new ArrayList<>();
        if (ticket.get("tags") instanceof List<?> list) {
            for (Object tag : list) {
                tags.add(String.valueOf(tag));
            }
        }
        return tags;
    }
}
