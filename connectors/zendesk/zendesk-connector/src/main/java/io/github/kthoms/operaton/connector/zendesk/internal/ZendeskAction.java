/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.internal;

import io.github.kthoms.operaton.connector.zendesk.ZendeskApiException;
import io.github.kthoms.operaton.connector.zendesk.ZendeskClient;
import io.github.kthoms.operaton.connector.zendesk.ZendeskException;
import io.github.kthoms.operaton.connector.zendesk.ZendeskInstanceRegistry;
import io.github.kthoms.operaton.connector.zendesk.ZendeskResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations of the connector, one per connector id. Each reads its parameters with {@link
 * ZendeskParams}, calls Zendesk through the {@link ZendeskClient} of the selected instance and returns the
 * response parameters. Not API apart from {@link #id()} and the {@code execute} methods.
 */
public enum ZendeskAction {
    CREATE_TICKET(
            "zendesk-create-ticket",
            Set.of(
                    "subject",
                    "comment",
                    "public",
                    "requesterEmail",
                    "requesterName",
                    "priority",
                    "type",
                    "status",
                    "tags",
                    "customFields",
                    "assigneeId",
                    "groupId",
                    "externalId")) {
        @Override
        Map<String, Object> run(ZendeskClient client, ZendeskParams p) {
            Map<String, Object> ticket = new LinkedHashMap<>();
            ticket.put("subject", p.requiredString("subject"));
            ticket.put("comment", comment(p, p.requiredString("comment")));
            if (p.has("requesterName") && !p.has("requesterEmail")) {
                throw new ZendeskException(id + ": parameter 'requesterName' needs 'requesterEmail'");
            }
            if (p.has("requesterEmail")) {
                Map<String, Object> requester = new LinkedHashMap<>();
                requester.put("email", p.requiredString("requesterEmail"));
                if (p.has("requesterName")) {
                    requester.put("name", p.requiredString("requesterName"));
                }
                ticket.put("requester", requester);
            }
            putCommonFields(p, ticket);
            if (p.has("tags")) {
                ticket.put("tags", p.stringList("tags"));
            }
            if (p.has("externalId")) {
                ticket.put("external_id", p.requiredString("externalId"));
            }
            ZendeskResult created = client.post("ticket", "/tickets.json", Map.of("ticket", ticket));
            Map<String, Object> out = new HashMap<>();
            // the ticket exists now: an answer that cannot be read completely does not fail the job, a retry
            // would create a second ticket (ERR-9)
            Object answered = confirmation(client, id, created).get("ticket");
            if (answered instanceof Map<?, ?> map && map.get("id") instanceof Number number) {
                long ticketId = number.longValue();
                out.put("ticketId", ticketId);
                out.put("ticketUrl", client.ticketUrl(String.valueOf(ticketId)));
                putIfPresent(out, "status", map.get("status"));
                putIfPresent(out, "createdAt", map.get("created_at"));
            } else {
                LOG.warn(
                        "Zendesk instance '{}': {} was accepted (HTTP {}) but the answer has no ticket with a numeric"
                                + " id; the result variables are not set",
                        client.name(),
                        id,
                        created.status());
            }
            return out;
        }
    },
    GET_TICKET("zendesk-get-ticket", Set.of("ticketId")) {
        @Override
        Map<String, Object> run(ZendeskClient client, ZendeskParams p) {
            String ticketId = p.ticketId("ticketId");
            Map<String, Object> ticket =
                    ticket(client.get("ticket " + ticketId, "/tickets/" + ticketId + ".json", Map.of()));
            Map<String, Object> out = TicketView.detail(ticket);
            out.put("ticketId", out.remove("id"));
            out.put("ticketUrl", client.ticketUrl(ticketId));
            return out;
        }
    },
    UPDATE_TICKET(
            "zendesk-update-ticket",
            Set.of(
                    "ticketId",
                    "subject",
                    "status",
                    "priority",
                    "type",
                    "assigneeId",
                    "groupId",
                    "tags",
                    "addTags",
                    "removeTags",
                    "customFields")) {
        @Override
        Map<String, Object> run(ZendeskClient client, ZendeskParams p) {
            String ticketId = p.ticketId("ticketId");
            Map<String, Object> ticket = new LinkedHashMap<>();
            if (p.has("subject")) {
                ticket.put("subject", p.requiredString("subject"));
            }
            putCommonFields(p, ticket);
            if (p.has("tags") && (p.has("addTags") || p.has("removeTags"))) {
                throw new ZendeskException(id + ": 'tags' replaces all tags and cannot be combined with 'addTags' or"
                        + " 'removeTags'; use one of the two forms");
            }
            if (p.has("tags")) {
                ticket.put("tags", p.stringList("tags"));
            }
            if (p.has("addTags")) {
                ticket.put("additional_tags", p.stringList("addTags"));
            }
            if (p.has("removeTags")) {
                ticket.put("remove_tags", p.stringList("removeTags"));
            }
            if (ticket.isEmpty()) {
                throw new ZendeskException(id + ": no field to change; give at least one of subject, status, priority,"
                        + " type, assigneeId, groupId, tags, addTags, removeTags or customFields");
            }
            ZendeskResult updated =
                    client.put("ticket " + ticketId, "/tickets/" + ticketId + ".json", Map.of("ticket", ticket));
            Map<String, Object> out = new HashMap<>();
            out.put("ticketId", Long.valueOf(ticketId));
            out.put("updated", true);
            // the change is applied: details of the answer that are missing are left unset (ERR-9)
            if (confirmation(client, id, updated).get("ticket") instanceof Map<?, ?> answered) {
                putIfPresent(out, "status", answered.get("status"));
                putIfPresent(out, "updatedAt", answered.get("updated_at"));
            } else {
                LOG.warn(
                        "Zendesk instance '{}': {} was accepted (HTTP {}) but the answer has no ticket; 'status' and"
                                + " 'updatedAt' are not set",
                        client.name(),
                        id,
                        updated.status());
            }
            return out;
        }
    },
    ADD_COMMENT("zendesk-add-comment", Set.of("ticketId", "comment", "public", "authorId")) {
        @Override
        Map<String, Object> run(ZendeskClient client, ZendeskParams p) {
            String ticketId = p.ticketId("ticketId");
            boolean isPublic = p.bool("public", true);
            Map<String, Object> comment = comment(p, p.requiredString("comment"));
            Long authorId = p.idValue("authorId");
            if (authorId != null) {
                comment.put("author_id", authorId);
            }
            ZendeskResult updated = client.put(
                    "ticket comment " + ticketId,
                    "/tickets/" + ticketId + ".json",
                    Map.of("ticket", Map.of("comment", comment)));
            Map<String, Object> out = new HashMap<>();
            out.put("ticketId", Long.valueOf(ticketId));
            out.put("public", isPublic);
            // the comment is added: details of the answer that are missing are left unset (ERR-9)
            Map<String, Object> audit =
                    confirmation(client, id, updated).get("audit") instanceof Map<?, ?> map ? cast(map) : Map.of();
            putIfPresent(out, "createdAt", audit.get("created_at"));
            Object commentId = null;
            if (audit.get("events") instanceof List<?> events) {
                for (Object event : events) {
                    if (event instanceof Map<?, ?> map && "Comment".equals(map.get("type"))) {
                        commentId = map.get("id");
                        break;
                    }
                }
            }
            if (commentId instanceof Number number) {
                out.put("commentId", number.longValue());
            } else {
                LOG.warn(
                        "Zendesk instance '{}': {} was accepted (HTTP {}) but the answer has no comment event with a"
                                + " numeric id; 'commentId' is not set",
                        client.name(),
                        id,
                        updated.status());
            }
            return out;
        }
    },
    SEARCH_TICKETS("zendesk-search-tickets", Set.of("query", "filter", "maxResults", "sortBy", "sortOrder")) {
        @Override
        Map<String, Object> run(ZendeskClient client, ZendeskParams p) {
            Integer requestedMax = p.intValue("maxResults");
            int max = requestedMax == null ? DEFAULT_MAX_RESULTS : requestedMax;
            if (max < 1 || max > MAX_RESULTS_LIMIT) {
                throw new ZendeskException(
                        id + ": parameter 'maxResults' must be between 1 and " + MAX_RESULTS_LIMIT + ", was " + max);
            }
            String sortBy = p.oneOf("sortBy", SORT_BY);
            String sortOrder = p.oneOf("sortOrder", Set.of("asc", "desc"));
            if (sortOrder != null && sortBy == null) {
                throw new ZendeskException(id + ": parameter 'sortOrder' needs 'sortBy'");
            }
            String searchQuery = searchQuery(p);
            // one per_page for every page: Zendesk computes the offset as (page - 1) * per_page
            int perPage = Math.min(PAGE_SIZE, max);
            List<Map<String, Object>> tickets = new ArrayList<>();
            long total = 0;
            boolean more;
            int page = 1;
            do {
                Map<String, String> parameters = new LinkedHashMap<>();
                parameters.put("query", searchQuery);
                parameters.put("per_page", String.valueOf(perPage));
                parameters.put("page", String.valueOf(page));
                if (sortBy != null) {
                    parameters.put("sort_by", sortBy);
                }
                if (sortOrder != null) {
                    parameters.put("sort_order", sortOrder);
                }
                Map<String, Object> answer =
                        client.get("search", "/search.json", parameters).object();
                if (!(answer.get("results") instanceof List<?> results)) {
                    throw new ZendeskException("Zendesk answered the search without a 'results' list");
                }
                if (!(answer.get("count") instanceof Number count)) {
                    throw new ZendeskException("Zendesk answered the search without a 'count'");
                }
                total = count.longValue();
                int before = tickets.size();
                for (Object result : results) {
                    if (!(result instanceof Map<?, ?> map) || !"ticket".equals(map.get("result_type"))) {
                        throw new ZendeskException(
                                "Zendesk answered the search with an entry that is not a ticket (result_type)");
                    }
                    tickets.add(TicketView.brief(cast(map)));
                }
                more = answer.get("next_page") instanceof String next && !next.isBlank();
                page++;
                if (tickets.size() == before) {
                    break;
                }
            } while (more && tickets.size() < max);
            boolean truncated = tickets.size() > max || tickets.size() < total;
            if (tickets.size() > max) {
                tickets = new ArrayList<>(tickets.subList(0, max));
            }
            List<Object> ids = tickets.stream().map(t -> t.get("id")).toList();
            Map<String, Object> out = new HashMap<>();
            out.put("count", tickets.size());
            out.put("total", total);
            out.put("truncated", truncated);
            out.put("ids", ids);
            out.put("idsJson", Json.write(ids));
            out.put("tickets", tickets);
            out.put("ticketsJson", Json.write(tickets));
            return out;
        }
    };

    private static final int DEFAULT_MAX_RESULTS = 25;
    private static final int MAX_RESULTS_LIMIT = 1000;
    private static final int PAGE_SIZE = 100;
    private static final Set<String> BPMN_ERROR_KINDS =
            Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "UNPROCESSABLE");
    private static final Set<String> PRIORITIES = Set.of("urgent", "high", "normal", "low");
    private static final Set<String> TYPES = Set.of("problem", "incident", "question", "task");
    private static final Set<String> STATUSES = Set.of("new", "open", "pending", "hold", "solved");
    private static final Set<String> SORT_BY = Set.of("created_at", "updated_at", "priority", "status", "ticket_type");
    private static final Pattern FILTER_FIELD = Pattern.compile("[A-Za-z][A-Za-z0-9_.]{0,63}");
    private static final Pattern FILTER_FORBIDDEN = Pattern.compile("[\"\\\\\\p{Cntrl}]");
    private static final Logger LOG = LoggerFactory.getLogger(ZendeskAction.class);

    /** Holder, because enum constants are constructed before the static fields of the enum itself are set. */
    private static final class Common {
        static final Set<String> PARAMETERS = Set.of("instance", "bpmnErrorOn");
    }

    final String id;
    private final Set<String> parameters;

    ZendeskAction(String id, Set<String> parameters) {
        this.id = id;
        Set<String> all = new LinkedHashSet<>(parameters);
        all.addAll(Common.PARAMETERS);
        this.parameters = Set.copyOf(all);
    }

    /** The connector id, for example {@code zendesk-create-ticket}. */
    public String id() {
        return id;
    }

    /** Whether the operation changes something in Zendesk (everything except reading a ticket and searching). */
    public boolean changesZendesk() {
        return this != GET_TICKET && this != SEARCH_TICKETS;
    }

    /** The parameter names this operation accepts (its own and the common ones). */
    public Set<String> parameters() {
        return parameters;
    }

    /** Runs the action against the registry of the current engine, as a connector: unknown parameters fail. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(ZendeskInstanceRegistry.current(), parameters, true);
    }

    /**
     * Runs the action against {@code registry}; the instance comes from the {@code instance} parameter.
     *
     * @param strict whether names outside {@link #parameters()} fail the call: connectors are strict, a
     *     delegate reads from all local variables and is not
     * @throws BpmnError when Zendesk answers with a failure that {@code bpmnErrorOn} selects
     * @throws ZendeskException for every other failure
     */
    public Map<String, Object> execute(
            ZendeskInstanceRegistry registry, Map<String, Object> parameters, boolean strict) {
        ZendeskParams params = new ZendeskParams(id, parameters);
        params.check(this.parameters, strict);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        ZendeskClient client = registry.instance(params.string("instance")).forOperation();
        try {
            return run(client, params);
        } catch (ZendeskApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(ZendeskClient client, ZendeskParams params);

    private Set<String> bpmnErrorOn(ZendeskParams params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new ZendeskException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    /** The fields that create and update share: status, priority, type, assignee, group and custom fields. */
    void putCommonFields(ZendeskParams p, Map<String, Object> ticket) {
        String status = p.oneOf("status", STATUSES);
        if (status != null) {
            ticket.put("status", status);
        }
        String priority = p.oneOf("priority", PRIORITIES);
        if (priority != null) {
            ticket.put("priority", priority);
        }
        String type = p.oneOf("type", TYPES);
        if (type != null) {
            ticket.put("type", type);
        }
        Long assigneeId = p.idValue("assigneeId");
        if (assigneeId != null) {
            ticket.put("assignee_id", assigneeId);
        }
        Long groupId = p.idValue("groupId");
        if (groupId != null) {
            ticket.put("group_id", groupId);
        }
        Map<String, Object> custom = p.object("customFields");
        if (custom != null) {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (Map.Entry<String, Object> entry : custom.entrySet()) {
                if (!entry.getKey().matches("[0-9]{1,18}")) {
                    throw new ZendeskException(id + ": the keys of 'customFields' must be numeric ticket field ids");
                }
                Map<String, Object> field = new LinkedHashMap<>();
                field.put("id", Long.valueOf(entry.getKey()));
                field.put("value", entry.getValue());
                fields.add(field);
            }
            ticket.put("custom_fields", fields);
        }
    }

    /** The {@code comment} object of a request: the text and whether it is public (default) or internal. */
    Map<String, Object> comment(ZendeskParams p, String body) {
        Map<String, Object> comment = new LinkedHashMap<>();
        comment.put("body", body);
        comment.put("public", p.bool("public", true));
        return comment;
    }

    /**
     * The fixed {@code query} text and the bound {@code filter} values as one Zendesk search expression,
     * restricted to tickets. Each filter value becomes a quoted phrase {@code field:"value"}; a value that
     * contains a quote, a backslash or a control character is refused, because Zendesk's search syntax has no
     * escape that is documented to be safe, so a process value can never add terms or operators.
     */
    String searchQuery(ZendeskParams p) {
        StringBuilder query = new StringBuilder("type:ticket");
        if (p.has("query")) {
            query.append(' ').append(p.requiredString("query"));
        }
        Map<String, Object> filter = p.object("filter");
        if (filter != null) {
            for (Map.Entry<String, Object> entry : filter.entrySet()) {
                String field = entry.getKey();
                if (!FILTER_FIELD.matcher(field).matches() || field.equalsIgnoreCase("type")) {
                    throw new ZendeskException(id + ": a key of 'filter' is not a usable search field name (letters,"
                            + " digits, '_' and '.', not 'type')");
                }
                Object value = entry.getValue();
                if (!(value instanceof CharSequence || value instanceof Number || value instanceof Boolean)) {
                    throw new ZendeskException(
                            id + ": the value of filter '" + field + "' must be text, a number or a boolean");
                }
                String text = value.toString();
                if (text.isBlank() || FILTER_FORBIDDEN.matcher(text).find()) {
                    throw new ZendeskException(id + ": the value of filter '" + field
                            + "' must not be blank and must not contain a quote, a backslash or a control character");
                }
                query.append(' ').append(field).append(":\"").append(text).append('"');
            }
        }
        if (!p.has("query") && filter == null) {
            throw new ZendeskException(id + ": give 'query', 'filter' or both");
        }
        return query.toString();
    }

    /** Adds {@code value} to {@code out} when the answer had it: a variable that Zendesk did not fill stays unset. */
    static void putIfPresent(Map<String, Object> out, String name, Object value) {
        if (value != null) {
            out.put(name, value);
        }
    }

    /**
     * The JSON object of the answer to a change that Zendesk has confirmed (a 2xx). An empty or non-JSON body
     * is not an error here (ERR-9): a retry would repeat the change, so it is logged at WARN and an empty
     * object is returned, which leaves the result variables unset.
     */
    static Map<String, Object> confirmation(ZendeskClient client, String id, ZendeskResult result) {
        try {
            return result.object();
        } catch (ZendeskException e) {
            LOG.warn(
                    "Zendesk instance '{}': {} was accepted (HTTP {}) but the answer is empty or not a JSON object;"
                            + " the result variables that depend on it are not set",
                    client.name(),
                    id,
                    result.status());
            return Map.of();
        }
    }

    /** The {@code ticket} object of an answer; a different shape is an error. */
    static Map<String, Object> ticket(ZendeskResult result) {
        if (!(result.object().get("ticket") instanceof Map<?, ?> ticket)) {
            throw new ZendeskException("Zendesk answered " + result.resource() + " without a 'ticket' object");
        }
        return cast(ticket);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
