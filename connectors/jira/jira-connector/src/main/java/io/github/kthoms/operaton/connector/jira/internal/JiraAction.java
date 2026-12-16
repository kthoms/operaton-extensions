/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.internal;

import io.github.kthoms.operaton.connector.jira.JiraApiException;
import io.github.kthoms.operaton.connector.jira.JiraClient;
import io.github.kthoms.operaton.connector.jira.JiraDeployment;
import io.github.kthoms.operaton.connector.jira.JiraException;
import io.github.kthoms.operaton.connector.jira.JiraInstanceRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The operations of the connector, one per connector id. Each reads its parameters with {@link
 * JiraParams}, calls Jira through the {@link JiraClient} of the selected instance and returns the
 * response parameters. Not API apart from {@link #id()} and the {@code execute} methods.
 */
public enum JiraAction {
    CREATE_ISSUE(
            "jira-create-issue",
            Set.of(
                    "project",
                    "issueType",
                    "summary",
                    "description",
                    "priority",
                    "labels",
                    "components",
                    "assignee",
                    "parentKey",
                    "customFields")) {
        @Override
        Map<String, Object> run(JiraClient client, JiraParams p) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("project", Map.of("key", p.requiredString("project")));
            fields.put("issuetype", Map.of("name", p.requiredString("issueType")));
            fields.put("summary", p.requiredString("summary"));
            putCommonFields(client, p, fields);
            if (p.has("parentKey")) {
                fields.put("parent", Map.of("key", p.issueKey("parentKey")));
            }
            mergeCustomFields(p, fields);
            Map<String, Object> created =
                    client.post("issue", "/issue", Map.of("fields", fields)).object();
            String key = answer(created, "key", "the created issue");
            Map<String, Object> out = new HashMap<>();
            out.put("issueKey", key);
            out.put("issueId", answer(created, "id", "the created issue"));
            out.put("issueUrl", client.browseUrl(key));
            return out;
        }
    },
    GET_ISSUE("jira-get-issue", Set.of("issueKey", "fields")) {
        @Override
        Map<String, Object> run(JiraClient client, JiraParams p) {
            String key = p.issueKey("issueKey");
            List<String> requested = p.stringList("fields");
            Map<String, String> query =
                    Map.of("fields", String.join(",", requested.isEmpty() ? IssueView.DETAIL_FIELDS : requested));
            Map<String, Object> issue = client.get("issue " + key, "/issue/" + Uris.segment(key), query)
                    .object();
            Map<String, Object> out = IssueView.detail(issue);
            out.put("issueKey", out.remove("key"));
            out.put("issueId", out.remove("id"));
            out.put("issueUrl", client.browseUrl((String) out.get("issueKey")));
            return out;
        }
    },
    UPDATE_ISSUE(
            "jira-update-issue",
            Set.of(
                    "issueKey",
                    "summary",
                    "description",
                    "priority",
                    "labels",
                    "components",
                    "customFields",
                    "notifyUsers")) {
        @Override
        Map<String, Object> run(JiraClient client, JiraParams p) {
            String key = p.issueKey("issueKey");
            Map<String, Object> fields = new LinkedHashMap<>();
            if (p.has("summary")) {
                fields.put("summary", p.requiredString("summary"));
            }
            putCommonFields(client, p, fields);
            mergeCustomFields(p, fields);
            if (fields.isEmpty()) {
                throw new JiraException(id + ": no field to change; give at least one of summary, description,"
                        + " priority, labels, components or customFields");
            }
            Map<String, String> query = p.bool("notifyUsers", true) ? Map.of() : Map.of("notifyUsers", "false");
            client.put("issue " + key, "/issue/" + Uris.segment(key), Map.of("fields", fields), query);
            Map<String, Object> out = new HashMap<>();
            out.put("issueKey", key);
            out.put("updated", true);
            return out;
        }
    },
    SEARCH_ISSUES("jira-search-issues", Set.of("jql", "jqlParameters", "maxResults", "fields")) {
        @Override
        Map<String, Object> run(JiraClient client, JiraParams p) {
            String jql = Jql.bind(p.requiredString("jql"), p.map("jqlParameters"));
            Integer requestedMax = p.intValue("maxResults");
            int max = requestedMax == null ? DEFAULT_MAX_RESULTS : requestedMax;
            if (max < 1 || max > MAX_RESULTS_LIMIT) {
                throw new JiraException(
                        id + ": parameter 'maxResults' must be between 1 and " + MAX_RESULTS_LIMIT + ", was " + max);
            }
            List<String> requested = p.stringList("fields");
            List<String> fields = requested.isEmpty() ? IssueView.BRIEF_FIELDS : requested;
            return client.deployment() == JiraDeployment.CLOUD
                    ? searchCloud(client, jql, max, fields)
                    : searchDataCenter(client, jql, max, fields);
        }

        /** Cloud: {@code POST /search/jql} pages with a token and has no total. */
        private Map<String, Object> searchCloud(JiraClient client, String jql, int max, List<String> fields) {
            List<Map<String, Object>> issues = new ArrayList<>();
            String token = null;
            boolean more = false;
            do {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("jql", jql);
                body.put("maxResults", Math.min(PAGE_SIZE, max - issues.size()));
                body.put("fields", fields);
                if (token != null) {
                    body.put("nextPageToken", token);
                }
                Map<String, Object> page =
                        client.post("search", "/search/jql", body).object();
                int before = issues.size();
                addIssues(page, issues);
                token = page.get("nextPageToken") instanceof String t && !t.isBlank() ? t : null;
                more = token != null && !Boolean.TRUE.equals(page.get("isLast"));
                if (issues.size() == before) {
                    more = false;
                }
            } while (more && issues.size() < max);
            return searchResult(issues, more ? Boolean.TRUE : Boolean.FALSE, null);
        }

        /** Data Center: {@code POST /search} pages with {@code startAt} and reports a total. */
        private Map<String, Object> searchDataCenter(JiraClient client, String jql, int max, List<String> fields) {
            List<Map<String, Object>> issues = new ArrayList<>();
            long total;
            do {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("jql", jql);
                body.put("startAt", issues.size());
                body.put("maxResults", Math.min(PAGE_SIZE, max - issues.size()));
                body.put("fields", fields);
                Map<String, Object> page =
                        client.post("search", "/search", body).object();
                int before = issues.size();
                addIssues(page, issues);
                if (!(page.get("total") instanceof Number n)) {
                    throw new JiraException("Jira answered the search without a 'total'");
                }
                total = n.longValue();
                if (issues.size() == before) {
                    break;
                }
            } while (issues.size() < max && issues.size() < total);
            return searchResult(issues, issues.size() < total, total);
        }

        @SuppressWarnings("unchecked")
        private void addIssues(Map<String, Object> page, List<Map<String, Object>> issues) {
            if (!(page.get("issues") instanceof List<?> list)) {
                throw new JiraException("Jira answered the search without an 'issues' list");
            }
            for (Object issue : list) {
                if (!(issue instanceof Map)) {
                    throw new JiraException("Jira answered the search with an entry that is not an issue");
                }
                issues.add(IssueView.brief((Map<String, Object>) issue));
            }
        }

        private Map<String, Object> searchResult(List<Map<String, Object>> issues, boolean truncated, Long total) {
            List<String> keys = issues.stream().map(i -> (String) i.get("key")).toList();
            Map<String, Object> out = new HashMap<>();
            out.put("count", issues.size());
            out.put("total", total);
            out.put("truncated", truncated);
            out.put("keys", keys);
            out.put("keysJson", Json.write(keys));
            out.put("issues", issues);
            out.put("issuesJson", Json.write(issues));
            return out;
        }
    },
    TRANSITION_ISSUE(
            "jira-transition-issue", Set.of("issueKey", "transition", "comment", "resolution", "customFields")) {
        @Override
        @SuppressWarnings("unchecked")
        Map<String, Object> run(JiraClient client, JiraParams p) {
            String key = p.issueKey("issueKey");
            String wanted = p.requiredString("transition");
            String path = "/issue/" + Uris.segment(key) + "/transitions";

            Map<String, Object> available =
                    client.get("issue transitions " + key, path, Map.of()).object();
            if (!(available.get("transitions") instanceof List<?> transitions)) {
                throw new JiraException("Jira answered the transitions of the issue without a 'transitions' list");
            }
            Map<String, Object> match = null;
            Set<String> names = new TreeSet<>();
            for (Object entry : transitions) {
                if (!(entry instanceof Map<?, ?> transition) || !(transition.get("name") instanceof String name)) {
                    throw new JiraException("Jira answered a transition without a name");
                }
                names.add(name);
                if (name.equalsIgnoreCase(wanted.trim())) {
                    if (match != null) {
                        throw new JiraException(id + ": the issue has more than one transition named '" + name
                                + "'; rename one in the workflow");
                    }
                    match = (Map<String, Object>) transition;
                }
            }
            if (match == null) {
                // the available names come from Jira (workflow configuration); the requested one is not echoed
                throw new JiraException(
                        id + ": the issue has no available transition with the requested name; available: " + names);
            }
            String transitionId = answer(match, "id", "the transition");

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("transition", Map.of("id", transitionId));
            Map<String, Object> fields = new LinkedHashMap<>();
            if (p.has("resolution")) {
                fields.put("resolution", Map.of("name", p.requiredString("resolution")));
            }
            mergeCustomFields(p, fields);
            if (!fields.isEmpty()) {
                body.put("fields", fields);
            }
            if (p.has("comment")) {
                body.put(
                        "update",
                        Map.of(
                                "comment",
                                List.of(Map.of(
                                        "add",
                                        Map.of("body", Adf.body(client.deployment(), p.requiredString("comment")))))));
            }
            client.post("issue transition " + key, path, body);

            Map<String, Object> out = new HashMap<>();
            out.put("issueKey", key);
            out.put("transition", match.get("name"));
            out.put("transitionId", transitionId);
            out.put("status", match.get("to") instanceof Map<?, ?> to ? to.get("name") : null);
            return out;
        }
    },
    ADD_COMMENT("jira-add-comment", Set.of("issueKey", "comment", "visibilityType", "visibilityValue")) {
        @Override
        Map<String, Object> run(JiraClient client, JiraParams p) {
            String key = p.issueKey("issueKey");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("body", Adf.body(client.deployment(), p.requiredString("comment")));
            if (p.has("visibilityType") || p.has("visibilityValue")) {
                String type = p.requiredString("visibilityType").toLowerCase(Locale.ROOT);
                if (!type.equals("role") && !type.equals("group")) {
                    throw new JiraException(id + ": parameter 'visibilityType' must be 'role' or 'group'");
                }
                body.put("visibility", Map.of("type", type, "value", p.requiredString("visibilityValue")));
            }
            Map<String, Object> created = client.post(
                            "issue comment " + key, "/issue/" + Uris.segment(key) + "/comment", body)
                    .object();
            Map<String, Object> out = new HashMap<>();
            out.put("issueKey", key);
            out.put("commentId", answer(created, "id", "the created comment"));
            out.put("created", created.get("created"));
            return out;
        }
    },
    ASSIGN_ISSUE("jira-assign-issue", Set.of("issueKey", "assignee", "unassign")) {
        @Override
        Map<String, Object> run(JiraClient client, JiraParams p) {
            String key = p.issueKey("issueKey");
            boolean unassign = p.bool("unassign", false);
            if (unassign == p.has("assignee")) {
                throw new JiraException(id + ": give exactly one of 'assignee' and 'unassign=true'");
            }
            String assignee = unassign ? null : p.requiredString("assignee");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put(client.deployment() == JiraDeployment.CLOUD ? "accountId" : "name", assignee);
            client.put("issue assignee " + key, "/issue/" + Uris.segment(key) + "/assignee", body, Map.of());
            Map<String, Object> out = new HashMap<>();
            out.put("issueKey", key);
            out.put("assigned", assignee != null);
            out.put("assignee", assignee);
            return out;
        }
    };

    private static final int DEFAULT_MAX_RESULTS = 50;
    private static final int MAX_RESULTS_LIMIT = 1000;
    private static final int PAGE_SIZE = 100;
    private static final Set<String> BPMN_ERROR_KINDS = Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT");

    /** Holder, because enum constants are constructed before the static fields of the enum itself are set. */
    private static final class Common {
        static final Set<String> PARAMETERS = Set.of("instance", "bpmnErrorOn");
    }

    final String id;
    private final Set<String> parameters;

    JiraAction(String id, Set<String> parameters) {
        this.id = id;
        Set<String> all = new LinkedHashSet<>(parameters);
        all.addAll(Common.PARAMETERS);
        this.parameters = Set.copyOf(all);
    }

    /** The connector id, for example {@code jira-create-issue}. */
    public String id() {
        return id;
    }

    /** Whether the operation changes something in Jira (everything except reading an issue and searching). */
    public boolean changesJira() {
        return this != GET_ISSUE && this != SEARCH_ISSUES;
    }

    /** The parameter names this operation accepts (its own and the common ones). */
    public Set<String> parameters() {
        return parameters;
    }

    /** Runs the action against the registry of the current engine, as a connector: unknown parameters fail. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(JiraInstanceRegistry.current(), parameters, true);
    }

    /**
     * Runs the action against {@code registry}; the instance comes from the {@code instance} parameter.
     *
     * @param strict whether names outside {@link #parameters()} fail the call: connectors are strict, a
     *     delegate reads from all local variables and is not
     * @throws BpmnError when Jira answers with a failure that {@code bpmnErrorOn} selects
     * @throws JiraException for every other failure
     */
    public Map<String, Object> execute(JiraInstanceRegistry registry, Map<String, Object> parameters, boolean strict) {
        JiraParams params = new JiraParams(id, parameters);
        params.check(this.parameters, strict);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        JiraClient client = registry.instance(params.string("instance")).forOperation();
        try {
            return run(client, params);
        } catch (JiraApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(JiraClient client, JiraParams params);

    private Set<String> bpmnErrorOn(JiraParams params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new JiraException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    /** The fields that create and update share: description, priority, labels, components, assignee. */
    void putCommonFields(JiraClient client, JiraParams p, Map<String, Object> fields) {
        if (p.has("description")) {
            fields.put("description", Adf.body(client.deployment(), p.requiredString("description")));
        }
        if (p.has("priority")) {
            fields.put("priority", Map.of("name", p.requiredString("priority")));
        }
        if (p.has("labels")) {
            fields.put("labels", p.stringList("labels"));
        }
        if (p.has("components")) {
            fields.put(
                    "components",
                    p.stringList("components").stream()
                            .map(name -> Map.of("name", name))
                            .toList());
        }
        if (parameters.contains("assignee") && p.has("assignee")) {
            fields.put(
                    "assignee",
                    Map.of(
                            client.deployment() == JiraDeployment.CLOUD ? "accountId" : "name",
                            p.requiredString("assignee")));
        }
    }

    /** Adds the raw {@code customFields}; a field that a named parameter already set is a conflict. */
    void mergeCustomFields(JiraParams p, Map<String, Object> fields) {
        Map<String, Object> custom = p.object("customFields");
        if (custom == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : custom.entrySet()) {
            if (fields.containsKey(entry.getKey())) {
                String field = Codes.identifier(entry.getKey());
                throw new JiraException(id + ": 'customFields' sets "
                        + (field != null ? "'" + field + "'" : "a field")
                        + ", which a named parameter sets already; use one of the two");
            }
            fields.put(entry.getKey(), entry.getValue());
        }
    }

    /** A text member of an answer that the operation cannot go on without. */
    static String answer(Map<String, Object> answer, String name, String what) {
        if (!(answer.get(name) instanceof String value) || value.isBlank()) {
            throw new JiraException("Jira answered " + what + " without '" + name + "'");
        }
        return value;
    }
}
