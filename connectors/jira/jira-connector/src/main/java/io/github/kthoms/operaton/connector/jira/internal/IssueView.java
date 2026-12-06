/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.internal;

import io.github.kthoms.operaton.connector.jira.JiraException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the parts of an issue (as Jira returns it) that the operations hand to the process. A
 * field that the issue does not have, or that was not requested, is {@code null}. Not API.
 */
final class IssueView {

    /** The fields {@code jira-get-issue} requests when the call names none. */
    static final List<String> DETAIL_FIELDS = List.of(
            "summary",
            "status",
            "issuetype",
            "priority",
            "assignee",
            "reporter",
            "project",
            "labels",
            "description",
            "resolution",
            "created",
            "updated");

    /** The fields {@code jira-search-issues} requests when the call names none. */
    static final List<String> BRIEF_FIELDS =
            List.of("summary", "status", "issuetype", "priority", "assignee", "updated");

    private IssueView() {}

    /** The short form of an issue, as the entries of a search result. */
    static Map<String, Object> brief(Map<String, Object> issue) {
        Map<String, Object> view = new HashMap<>();
        Map<String, Object> fields = fields(issue);
        view.put("key", string(issue, "key", "the issue"));
        view.put("id", string(issue, "id", "the issue"));
        view.put("summary", fields.get("summary"));
        view.put("status", name(fields.get("status")));
        view.put("issueType", name(fields.get("issuetype")));
        view.put("priority", name(fields.get("priority")));
        putUser(view, "assignee", fields.get("assignee"));
        view.put("updated", fields.get("updated"));
        return view;
    }

    /** The full form of an issue, the result of {@code jira-get-issue}. */
    static Map<String, Object> detail(Map<String, Object> issue) {
        Map<String, Object> view = brief(issue);
        Map<String, Object> fields = fields(issue);
        view.put("statusCategory", statusCategory(fields.get("status")));
        view.put("project", fields.get("project") instanceof Map<?, ?> project ? project.get("key") : null);
        putUser(view, "reporter", fields.get("reporter"));
        view.put("resolution", name(fields.get("resolution")));
        view.put("created", fields.get("created"));
        view.put("description", Adf.toText(fields.get("description")));
        List<String> labels = fields.get("labels") == null ? null : labels(fields.get("labels"));
        view.put("labels", labels);
        view.put("labelsJson", labels == null ? null : Json.write(labels));
        view.put("fieldsJson", Json.write(fields));
        return view;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Map<String, Object> issue) {
        Object fields = issue.get("fields");
        if (fields == null) {
            return Map.of();
        }
        if (!(fields instanceof Map)) {
            throw new JiraException("Jira answered an issue whose 'fields' is not an object");
        }
        return (Map<String, Object>) fields;
    }

    private static String string(Map<String, Object> object, String name, String what) {
        Object value = object.get(name);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new JiraException("Jira answered " + what + " without '" + name + "'");
        }
        return text;
    }

    private static String name(Object value) {
        return value instanceof Map<?, ?> map && map.get("name") instanceof String s ? s : null;
    }

    private static String statusCategory(Object status) {
        return status instanceof Map<?, ?> map && map.get("statusCategory") instanceof Map<?, ?> category
                ? name(category)
                : null;
    }

    /** {@code <prefix>Id} (Cloud accountId, Data Center username) and {@code <prefix>Name} (display name). */
    private static void putUser(Map<String, Object> view, String prefix, Object user) {
        String id = null;
        String display = null;
        if (user instanceof Map<?, ?> map) {
            id = map.get("accountId") instanceof String s ? s : map.get("name") instanceof String n ? n : null;
            display = map.get("displayName") instanceof String d ? d : null;
        }
        view.put(prefix + "Id", id);
        view.put(prefix + "Name", display);
    }

    private static List<String> labels(Object value) {
        if (!(value instanceof List<?> list)) {
            throw new JiraException("Jira answered an issue whose 'labels' is not a list");
        }
        return list.stream().map(String::valueOf).toList();
    }
}
