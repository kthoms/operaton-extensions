/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.internal;

import io.github.kthoms.operaton.connector.github.GithubAccountRegistry;
import io.github.kthoms.operaton.connector.github.GithubApiException;
import io.github.kthoms.operaton.connector.github.GithubClient;
import io.github.kthoms.operaton.connector.github.GithubException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The operations, shared by the connectors and the delegates: request parameters in, response
 * parameters out. Not API; the parameters and results are documented in the README, the requests
 * follow the REST API pages cited in the comments (API version 2022-11-28).
 */
public enum GithubAction {

    /** https://docs.github.com/en/rest/issues/issues#create-an-issue */
    ISSUE_CREATE("github-issue-create", "title", "body", "labels", "assignees", "milestone") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("title", p.requiredString("title"));
            putText(body, "body", p, "body");
            putList(body, "labels", p.stringList("labels"));
            putList(body, "assignees", p.stringList("assignees"));
            putNumber(body, "milestone", p.longValue("milestone"));
            Map<String, Object> issue =
                    client.post(repo(client, p) + "/issues", body).object(id + ": the created issue");
            return issueResult(issue);
        }
    },

    /** https://docs.github.com/en/rest/issues/issues#update-an-issue */
    ISSUE_UPDATE(
            "github-issue-update",
            "issueNumber",
            "title",
            "body",
            "state",
            "stateReason",
            "labels",
            "assignees",
            "milestone") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            long number = p.requiredNumber("issueNumber");
            Map<String, Object> body = new LinkedHashMap<>();
            if (p.has("title")) {
                body.put("title", p.requiredString("title"));
            }
            if (p.has("body")) {
                body.put("body", p.text("body"));
            }
            String state = p.string("state");
            if (state != null) {
                body.put("state", oneOf("state", state, Set.of("open", "closed")));
            }
            String reason = p.string("stateReason");
            if (reason != null) {
                body.put(
                        "state_reason",
                        oneOf("stateReason", reason, Set.of("completed", "not_planned", "duplicate", "reopened")));
            }
            if (p.has("labels")) {
                body.put("labels", p.stringList("labels"));
            }
            if (p.has("assignees")) {
                body.put("assignees", p.stringList("assignees"));
            }
            putNumber(body, "milestone", p.longValue("milestone"));
            if (body.isEmpty()) {
                throw new GithubException(id + ": nothing to update; give at least one of title, body, state, "
                        + "stateReason, labels, assignees, milestone");
            }
            Map<String, Object> issue =
                    client.patch(repo(client, p) + "/issues/" + number, body).object(id + ": the updated issue");
            return issueResult(issue);
        }
    },

    /** Closes an issue: https://docs.github.com/en/rest/issues/issues#update-an-issue with {@code state: closed}. */
    ISSUE_CLOSE("github-issue-close", "issueNumber", "stateReason") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            long number = p.requiredNumber("issueNumber");
            String reason = p.string("stateReason") == null ? "completed" : p.string("stateReason");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("state", "closed");
            body.put("state_reason", oneOf("stateReason", reason, Set.of("completed", "not_planned", "duplicate")));
            Map<String, Object> issue =
                    client.patch(repo(client, p) + "/issues/" + number, body).object(id + ": the closed issue");
            return issueResult(issue);
        }
    },

    /** https://docs.github.com/en/rest/issues/comments#create-an-issue-comment (also for pull requests) */
    ISSUE_COMMENT("github-issue-comment", "issueNumber", "body") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            long number = p.requiredNumber("issueNumber");
            Map<String, Object> comment = client.post(
                            repo(client, p) + "/issues/" + number + "/comments",
                            Map.of("body", p.requiredString("body")))
                    .object(id + ": the created comment");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("commentId", required(comment, "id", Long.class));
            result.put("htmlUrl", required(comment, "html_url", String.class));
            return result;
        }
    },

    /** https://docs.github.com/en/rest/issues/labels#add-labels-to-an-issue (also for pull requests) */
    LABELS_ADD("github-issue-labels-add", "issueNumber", "labels") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            long number = p.requiredNumber("issueNumber");
            List<String> labels = p.stringList("labels");
            if (labels.isEmpty()) {
                throw new GithubException(id + ": parameter 'labels' is required");
            }
            List<Map<String, Object>> answer = client.post(
                            repo(client, p) + "/issues/" + number + "/labels", Map.of("labels", labels))
                    .array(id + ": the labels of the issue");
            List<String> names = new ArrayList<>();
            for (Map<String, Object> label : answer) {
                names.add(required(label, "name", String.class));
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("labels", names);
            result.put("labelsJson", Json.write(names));
            result.put("labelCount", (long) names.size());
            return result;
        }
    },

    /** https://docs.github.com/en/rest/pulls/pulls#create-a-pull-request */
    PR_CREATE("github-pr-create", "title", "head", "base", "body", "draft", "maintainerCanModify") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("title", p.requiredString("title"));
            body.put("head", p.requiredString("head"));
            body.put("base", p.requiredString("base"));
            putText(body, "body", p, "body");
            if (p.bool("draft", false)) {
                body.put("draft", true);
            }
            if (p.has("maintainerCanModify")) {
                body.put("maintainer_can_modify", p.bool("maintainerCanModify", true));
            }
            Map<String, Object> pr =
                    client.post(repo(client, p) + "/pulls", body).object(id + ": the created pull request");
            return prResult(pr);
        }
    },

    /** https://docs.github.com/en/rest/pulls/pulls#get-a-pull-request */
    PR_GET("github-pr-get", "pullNumber") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            long number = p.requiredNumber("pullNumber");
            Map<String, Object> pr =
                    client.get(repo(client, p) + "/pulls/" + number, Map.of()).object(id + ": the pull request");
            Map<String, Object> result = prResult(pr);
            result.put("merged", required(pr, "merged", Boolean.class));
            // null while GitHub still computes it: poll again, do not treat it as "not mergeable"
            result.put("mergeable", pr.get("mergeable") instanceof Boolean b ? b : null);
            result.put("mergeableState", required(pr, "mergeable_state", String.class));
            result.put("title", required(pr, "title", String.class));
            result.put("baseRef", ref(pr, "base", "ref"));
            result.put("headRef", ref(pr, "head", "ref"));
            return result;
        }
    },

    /**
     * Combined commit status https://docs.github.com/en/rest/commits/statuses#get-the-combined-status-for-a-specific-reference
     * and check runs https://docs.github.com/en/rest/checks/runs#list-check-runs-for-a-git-reference
     */
    COMMIT_STATUS("github-commit-status", "ref") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            String ref = p.requiredString("ref");
            if (ref.equals("..") || ref.equals(".")) {
                throw new GithubException(id + ": parameter 'ref' is not a valid reference");
            }
            String base = repo(client, p) + "/commits/" + Uris.segment(ref);
            Map<String, Object> status =
                    client.get(base + "/status", Map.of("per_page", "1")).object(id + ": the combined status");
            long statusCount = required(status, "total_count", Long.class);
            String statusState = statusCount == 0 ? "none" : required(status, "state", String.class);

            long total = 0;
            long failing = 0;
            long pending = 0;
            long seen = 0;
            for (int page = 1; page <= MAX_CHECK_PAGES; page++) {
                Map<String, Object> runs = client.get(
                                base + "/check-runs", Map.of("per_page", "100", "page", Integer.toString(page)))
                        .object(id + ": the check runs");
                total = required(runs, "total_count", Long.class);
                List<Map<String, Object>> list = GithubClient.list(runs, "check_runs");
                for (Map<String, Object> run : list) {
                    seen++;
                    if (!"completed".equals(run.get("status"))) {
                        pending++;
                    } else if (FAILING_CONCLUSIONS.contains(String.valueOf(run.get("conclusion")))) {
                        failing++;
                    }
                }
                if (seen >= total || list.isEmpty()) {
                    break;
                }
            }
            if (seen < total) {
                throw new GithubException(id + ": the commit has " + total + " check runs, more than the "
                        + (MAX_CHECK_PAGES * 100) + " this operation reads");
            }
            String checksState = total == 0 ? "none" : failing > 0 ? "failure" : pending > 0 ? "pending" : "success";
            String overall;
            if (statusState.equals("failure") || statusState.equals("error") || checksState.equals("failure")) {
                overall = "failure";
            } else if (statusState.equals("pending") || checksState.equals("pending")) {
                overall = "pending";
            } else if (statusState.equals("none") && checksState.equals("none")) {
                overall = "none";
            } else {
                overall = "success";
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("overallState", overall);
            result.put("statusState", statusState);
            result.put("statusCount", statusCount);
            result.put("checksState", checksState);
            result.put("checkRunsTotal", total);
            result.put("checkRunsFailing", failing);
            result.put("checkRunsPending", pending);
            result.put("sha", required(status, "sha", String.class));
            return result;
        }
    },

    /** https://docs.github.com/en/rest/actions/workflows#create-a-workflow-dispatch-event */
    WORKFLOW_DISPATCH("github-workflow-dispatch", "workflowId", "ref", "inputs") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            String workflow = p.requiredString("workflowId");
            if (workflow.equals("..") || workflow.equals(".")) {
                throw new GithubException(id + ": parameter 'workflowId' is not a valid workflow file name or id");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ref", p.requiredString("ref"));
            Map<String, String> inputs = p.stringMap("inputs");
            if (!inputs.isEmpty()) {
                body.put("inputs", inputs);
            }
            GithubClient.Response response =
                    client.post(repo(client, p) + "/actions/workflows/" + Uris.segment(workflow) + "/dispatches", body);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("dispatched", true);
            result.put("status", (long) response.status());
            return result;
        }
    },

    /** https://docs.github.com/en/rest/releases/releases#create-a-release */
    RELEASE_CREATE(
            "github-release-create",
            "tagName",
            "targetCommitish",
            "name",
            "body",
            "draft",
            "prerelease",
            "generateReleaseNotes") {
        @Override
        Map<String, Object> run(GithubClient client, GithubParams p) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("tag_name", p.requiredString("tagName"));
            putText(body, "target_commitish", p, "targetCommitish");
            putText(body, "name", p, "name");
            putText(body, "body", p, "body");
            if (p.bool("draft", false)) {
                body.put("draft", true);
            }
            if (p.bool("prerelease", false)) {
                body.put("prerelease", true);
            }
            if (p.bool("generateReleaseNotes", false)) {
                body.put("generate_release_notes", true);
            }
            Map<String, Object> release =
                    client.post(repo(client, p) + "/releases", body).object(id + ": the created release");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("releaseId", required(release, "id", Long.class));
            result.put("tagName", required(release, "tag_name", String.class));
            // GitHub answers name as null for a release created without one: the only nullable result
            result.put("name", release.get("name") instanceof String n ? n : null);
            result.put("htmlUrl", required(release, "html_url", String.class));
            result.put("draft", required(release, "draft", Boolean.class));
            result.put("prerelease", required(release, "prerelease", Boolean.class));
            return result;
        }
    };

    private static final int MAX_CHECK_PAGES = 10;
    private static final Set<String> FAILING_CONCLUSIONS =
            Set.of("failure", "timed_out", "cancelled", "action_required", "startup_failure", "stale");
    /** Accepted by every operation. */
    private static final Set<String> COMMON_PARAMETERS = Set.of("account", "owner", "repo", "bpmnErrorOn");

    private static final Set<String> FORBIDDEN_PARAMETERS = Set.of(
            "token",
            "url",
            "baseurl",
            "base-url",
            "base_url",
            "apiurl",
            "api-url",
            "api_url",
            "headers",
            "secret",
            "apikey",
            "api-key",
            "api_key",
            "password",
            "authorization",
            "privatekey",
            "private-key",
            "private_key");
    private static final Set<String> BPMN_ERROR_KINDS =
            Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "UNPROCESSABLE");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,100}");

    /** The connector id, for example {@code github-issue-create}. */
    final String id;

    /** The parameter names of the operation, besides the common ones; any other name fails the call. */
    private final Set<String> parameters;

    GithubAction(String id, String... parameters) {
        this.id = id;
        this.parameters = Set.of(parameters);
    }

    public String id() {
        return id;
    }

    /** Runs the action against the registry of the engine that executes the current command; strict, see below. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(GithubAccountRegistry.current(), parameters);
    }

    /**
     * Whether the operation creates something on GitHub that a repeated call would create again: an issue, a
     * comment, a pull request, a release, a workflow run. Updates and closing an issue, adding labels and
     * setting a commit status leave the same state when repeated, and reads change nothing.
     */
    public boolean createsOnGithub() {
        return this == ISSUE_CREATE
                || this == ISSUE_COMMENT
                || this == PR_CREATE
                || this == RELEASE_CREATE
                || this == WORKFLOW_DISPATCH;
    }

    /** Like {@link #execute(Map)} for delegates: unknown parameter names are tolerated. */
    public Map<String, Object> executeLenient(Map<String, Object> parameters) {
        return executeLenient(GithubAccountRegistry.current(), parameters);
    }

    /** Like {@link #execute(GithubAccountRegistry, Map)} for delegates: unknown parameter names are tolerated. */
    public Map<String, Object> executeLenient(GithubAccountRegistry registry, Map<String, Object> parameters) {
        return execute(registry, parameters, false);
    }

    /**
     * Runs the action against {@code registry}; the account comes from the {@code account} parameter.
     *
     * @throws BpmnError when GitHub answers with a failure that {@code bpmnErrorOn} selects
     * @throws GithubException for every other failure
     */
    public Map<String, Object> execute(GithubAccountRegistry registry, Map<String, Object> parameters) {
        return execute(registry, parameters, true);
    }

    /**
     * @param strict whether parameter names outside the operation's own fail the call. The connectors are
     *     strict; a delegate reads all local variables of its task (in a multi-instance activity also the
     *     engine's {@code loopCounter}) and is not. Names that look like a credential or an endpoint fail in
     *     both: those are configuration, never call input.
     */
    private Map<String, Object> execute(
            GithubAccountRegistry registry, Map<String, Object> parameters, boolean strict) {
        for (String name : parameters.keySet()) {
            if (FORBIDDEN_PARAMETERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new GithubException(id + ": parameter '" + name + "' is not accepted: tokens, keys and endpoints"
                        + " are configuration (operaton.extensions.connector.github.accounts.<name>.*), never call"
                        + " input; select the configuration with 'account'");
            }
            if (strict && !this.parameters.contains(name) && !COMMON_PARAMETERS.contains(name)) {
                Set<String> known = new TreeSet<>(this.parameters);
                known.addAll(COMMON_PARAMETERS);
                throw new GithubException(id + ": unknown parameter '" + name + "'; known parameters: " + known);
            }
        }
        GithubParams params = new GithubParams(id, parameters);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        GithubClient client = registry.account(params.string("account"));
        try {
            return run(client, params);
        } catch (GithubApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(GithubClient client, GithubParams params);

    private Set<String> bpmnErrorOn(GithubParams params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new GithubException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    /** {@code /repos/<owner>/<repo>} from the parameters, else the account's defaults. */
    String repo(GithubClient client, GithubParams p) {
        String owner = p.string("owner") != null ? p.string("owner") : client.defaultOwner();
        String repo = p.string("repo") != null ? p.string("repo") : client.defaultRepo();
        if (owner == null) {
            throw new GithubException(id + ": no 'owner' given and the account has no default-owner");
        }
        if (repo == null) {
            throw new GithubException(id + ": no 'repo' given and the account has no default-repo");
        }
        return "/repos/" + name("owner", owner) + "/" + name("repo", repo);
    }

    String name(String parameter, String value) {
        if (!NAME.matcher(value).matches() || value.equals(".") || value.equals("..")) {
            throw new GithubException(id + ": parameter '" + parameter
                    + "' must be a GitHub user, organization or repository name (letters, digits, '-', '_', '.')");
        }
        return Uris.segment(value);
    }

    String oneOf(String parameter, String value, Set<String> allowed) {
        if (!allowed.contains(value)) {
            throw new GithubException(id + ": parameter '" + parameter + "' must be one of " + new TreeSet<>(allowed));
        }
        return value;
    }

    private static void putText(Map<String, Object> body, String key, GithubParams p, String parameter) {
        String value = p.string(parameter);
        if (value != null) {
            body.put(key, value);
        }
    }

    private static void putList(Map<String, Object> body, String key, List<String> values) {
        if (!values.isEmpty()) {
            body.put(key, values);
        }
    }

    private static void putNumber(Map<String, Object> body, String key, Long value) {
        if (value != null) {
            body.put(key, value);
        }
    }

    Map<String, Object> issueResult(Map<String, Object> issue) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("number", required(issue, "number", Long.class));
        result.put("issueId", required(issue, "id", Long.class));
        result.put("htmlUrl", required(issue, "html_url", String.class));
        result.put("state", required(issue, "state", String.class));
        return result;
    }

    Map<String, Object> prResult(Map<String, Object> pr) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("number", required(pr, "number", Long.class));
        result.put("pullId", required(pr, "id", Long.class));
        result.put("htmlUrl", required(pr, "html_url", String.class));
        result.put("state", required(pr, "state", String.class));
        result.put("draft", required(pr, "draft", Boolean.class));
        result.put("headSha", ref(pr, "head", "sha"));
        return result;
    }

    /** {@code branch.key} of the answer, for example {@code head.sha}; the answer must carry it. */
    String ref(Map<String, Object> json, String branch, String key) {
        if (json.get(branch) instanceof Map<?, ?> map && map.get(key) instanceof String s) {
            return s;
        }
        throw new GithubException(id + ": the GitHub answer has no '" + branch + "." + key + "'");
    }

    /** A field the answer must carry, with the expected type; fails loudly instead of returning a default. */
    <T> T required(Map<String, Object> json, String key, Class<T> type) {
        Object value = json.get(key);
        if (!type.isInstance(value)) {
            throw new GithubException(id + ": the GitHub answer has no '" + key + "' of the expected type");
        }
        return type.cast(value);
    }
}
