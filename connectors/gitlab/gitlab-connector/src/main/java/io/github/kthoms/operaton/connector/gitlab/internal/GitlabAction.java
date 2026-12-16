/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.internal;

import io.github.kthoms.operaton.connector.gitlab.GitlabAccountRegistry;
import io.github.kthoms.operaton.connector.gitlab.GitlabApiException;
import io.github.kthoms.operaton.connector.gitlab.GitlabClient;
import io.github.kthoms.operaton.connector.gitlab.GitlabException;
import io.github.kthoms.operaton.connector.gitlab.GitlabPipelineFailedException;
import java.time.Duration;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The operations, shared by the connectors and the delegates: request parameters in, response
 * parameters out. Not API; the parameters and results are documented in the README, the requests
 * follow the REST API v4 pages cited in the comments.
 */
public enum GitlabAction {

    /** https://docs.gitlab.com/ee/api/issues.html#new-issue */
    ISSUE_CREATE(
            "gitlab-issue-create", "title", "description", "labels", "assigneeIds", "confidential", "milestoneId") {
        @Override
        Map<String, Object> run(GitlabClient client, GitlabParams p) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("title", p.requiredString("title"));
            putText(body, "description", p, "description");
            putLabels(body, p);
            putIds(body, "assignee_ids", p.idList("assigneeIds"));
            if (p.bool("confidential", false)) {
                body.put("confidential", true);
            }
            putNumber(body, "milestone_id", p.longValue("milestoneId"));
            Map<String, Object> issue = confirmedObject(client.post(project(client, p) + "/issues", body), "issue");
            return issueResult(issue, true);
        }
    },

    /** https://docs.gitlab.com/ee/api/issues.html#edit-an-issue */
    ISSUE_UPDATE(
            "gitlab-issue-update",
            "issueIid",
            "title",
            "description",
            "labels",
            "assigneeIds",
            "stateEvent",
            "confidential",
            "milestoneId") {
        @Override
        Map<String, Object> run(GitlabClient client, GitlabParams p) {
            long iid = p.requiredNumber("issueIid");
            Map<String, Object> body = new LinkedHashMap<>();
            if (p.has("title")) {
                body.put("title", p.requiredString("title"));
            }
            if (p.has("description")) {
                body.put("description", p.text("description"));
            }
            if (p.has("labels")) {
                // an empty list removes all labels: GitLab takes an empty string for that
                body.put("labels", String.join(",", p.stringList("labels")));
            }
            if (p.has("assigneeIds")) {
                // GitLab unassigns everybody for 0
                List<Long> ids = p.idList("assigneeIds");
                body.put("assignee_ids", ids.isEmpty() ? List.of(0L) : ids);
            }
            String event = p.string("stateEvent");
            if (event != null) {
                body.put("state_event", oneOf("stateEvent", event, Set.of("close", "reopen")));
            }
            if (p.has("confidential")) {
                body.put("confidential", p.bool("confidential", false));
            }
            putNumber(body, "milestone_id", p.longValue("milestoneId"));
            if (body.isEmpty()) {
                throw new GitlabException(id + ": nothing to update; give at least one of title, description, labels, "
                        + "assigneeIds, stateEvent, confidential, milestoneId");
            }
            Map<String, Object> issue =
                    client.put(project(client, p) + "/issues/" + iid, body).object(id + ": the updated issue");
            return issueResult(issue, false);
        }
    },

    /**
     * https://docs.gitlab.com/ee/api/notes.html#create-new-issue-note and
     * https://docs.gitlab.com/ee/api/notes.html#create-new-merge-request-note
     */
    COMMENT_CREATE("gitlab-comment-create", "targetType", "targetIid", "body") {
        @Override
        Map<String, Object> run(GitlabClient client, GitlabParams p) {
            String type = oneOf("targetType", p.requiredString("targetType"), Set.of("issue", "merge_request"));
            long iid = p.requiredNumber("targetIid");
            String family = type.equals("issue") ? "/issues/" : "/merge_requests/";
            Map<String, Object> note = confirmedObject(
                    client.post(project(client, p) + family + iid + "/notes", Map.of("body", p.requiredString("body"))),
                    "comment");
            Map<String, Object> result = new LinkedHashMap<>();
            take(result, "noteId", note, "id", Long.class, true);
            result.put("targetType", type);
            result.put("targetIid", iid);
            return result;
        }
    },

    /** https://docs.gitlab.com/ee/api/merge_requests.html#create-mr */
    MR_CREATE(
            "gitlab-mr-create",
            "sourceBranch",
            "targetBranch",
            "title",
            "description",
            "labels",
            "assigneeIds",
            "draft",
            "removeSourceBranch",
            "squash") {
        @Override
        Map<String, Object> run(GitlabClient client, GitlabParams p) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("source_branch", p.requiredString("sourceBranch"));
            body.put("target_branch", p.requiredString("targetBranch"));
            String title = p.requiredString("title");
            body.put("title", p.bool("draft", false) && !DRAFT.matcher(title).find() ? "Draft: " + title : title);
            putText(body, "description", p, "description");
            putLabels(body, p);
            putIds(body, "assignee_ids", p.idList("assigneeIds"));
            if (p.bool("removeSourceBranch", false)) {
                body.put("remove_source_branch", true);
            }
            if (p.bool("squash", false)) {
                body.put("squash", true);
            }
            Map<String, Object> mr =
                    confirmedObject(client.post(project(client, p) + "/merge_requests", body), "merge request");
            Map<String, Object> result = new LinkedHashMap<>();
            take(result, "iid", mr, "iid", Long.class, true);
            take(result, "mergeRequestId", mr, "id", Long.class, true);
            take(result, "webUrl", mr, "web_url", String.class, true);
            take(result, "state", mr, "state", String.class, true);
            take(result, "draft", mr, "draft", Boolean.class, true);
            return result;
        }
    },

    /**
     * https://docs.gitlab.com/ee/api/pipelines.html#create-a-new-pipeline, then, with a {@code waitTimeout},
     * https://docs.gitlab.com/ee/api/pipelines.html#get-a-single-pipeline until the pipeline is finished.
     *
     * <p>Once GitLab has created the pipeline the call never fails: a retry of the job would start another
     * pipeline. A pipeline that is still running when the wait ends, or a read that fails while waiting
     * (logged at WARN), returns the last known status with {@code finished=false}.
     */
    PIPELINE_RUN("gitlab-pipeline-run", "ref", "variables", "waitTimeout", "pollInterval") {
        @Override
        Map<String, Object> run(GitlabClient client, GitlabParams p) {
            String ref = p.requiredString("ref");
            Duration wait = p.duration("waitTimeout");
            Duration interval = p.duration("pollInterval");
            if (wait != null) {
                if (wait.isNegative()) {
                    throw new GitlabException(id + ": parameter 'waitTimeout' must not be negative");
                }
                if (wait.compareTo(client.maxPipelineWait()) > 0) {
                    throw new GitlabException(id + ": parameter 'waitTimeout' " + wait
                            + " is longer than the account's max-pipeline-wait " + client.maxPipelineWait()
                            + "; poll with gitlab-pipeline-get for a longer wait");
                }
            }
            if (interval != null
                    && (interval.compareTo(Duration.ofSeconds(1)) < 0
                            || interval.compareTo(Duration.ofMinutes(5)) > 0)) {
                throw new GitlabException(id + ": parameter 'pollInterval' must be between PT1S and PT5M");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ref", ref);
            List<Map<String, String>> variables = new ArrayList<>();
            for (Map.Entry<String, String> variable : p.stringMap("variables").entrySet()) {
                if (!VARIABLE_KEY.matcher(variable.getKey()).matches()) {
                    throw new GitlabException(id + ": a pipeline variable name must consist of letters, digits and "
                            + "'_' (at most 255 characters)");
                }
                variables.add(
                        Map.of("key", variable.getKey(), "value", variable.getValue(), "variable_type", "env_var"));
            }
            if (!variables.isEmpty()) {
                body.put("variables", variables);
            }
            String project = project(client, p);
            Map<String, Object> pipeline = confirmedObject(client.post(project + "/pipeline", body), "pipeline");
            // from here on the pipeline exists: nothing below may fail the call (see the Javadoc)
            Map<String, Object> result = pipelineResult(pipeline, true);
            boolean readable = pipeline.get("id") instanceof Long && pipeline.get("status") instanceof String;
            if (wait != null && !wait.isZero() && readable && !isFinished(pipeline)) {
                pipeline =
                        waitFor(client, project, pipeline, wait, interval == null ? client.pollInterval() : interval);
                result = pipelineResult(pipeline, true);
            } else if (wait != null && !wait.isZero() && !readable) {
                LOG.warn("{}: not waiting: the answer of GitLab lacks the pipeline id or status", id);
            }
            addFailedJobsQuietly(client, project, pipeline, result);
            return result;
        }
    },

    /** https://docs.gitlab.com/ee/api/pipelines.html#get-a-single-pipeline */
    PIPELINE_GET("gitlab-pipeline-get", "pipelineId", "failOnFailure") {
        @Override
        Map<String, Object> run(GitlabClient client, GitlabParams p) {
            long pipelineId = p.requiredNumber("pipelineId");
            boolean failOnFailure = p.bool("failOnFailure", false);
            String project = project(client, p);
            Map<String, Object> pipeline =
                    client.get(project + "/pipelines/" + pipelineId, Map.of()).object(id + ": the pipeline");
            Map<String, Object> result = pipelineResult(pipeline, false);
            String status = (String) result.get("status");
            if (FAILED_STATUSES.contains(status)) {
                List<String> jobs = failedJobs(client, project, pipelineId);
                putFailedJobs(result, jobs);
                if (failOnFailure) {
                    throw new GitlabPipelineFailedException(
                            id + ": pipeline " + pipelineId + " ended with status " + status
                                    + (jobs.isEmpty() ? "" : "; failed jobs: " + String.join(", ", jobs)),
                            pipelineId,
                            status,
                            jobs);
                }
            }
            return result;
        }
    };

    private static final Logger LOG = LoggerFactory.getLogger(GitlabAction.class);
    private static final Set<String> FINISHED_STATUSES = Set.of("success", "failed", "canceled", "skipped");
    private static final Set<String> FAILED_STATUSES = Set.of("failed", "canceled");
    private static final int MAX_FAILED_JOBS = 10;
    private static final Pattern DRAFT =
            Pattern.compile("^\\s*(\\[draft]|\\(draft\\)|draft:)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VARIABLE_KEY = Pattern.compile("[A-Za-z0-9_]{1,255}");
    /** Accepted by every operation. */
    private static final Set<String> COMMON_PARAMETERS = Set.of("account", "project", "bpmnErrorOn");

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
            "private_key",
            "private-token",
            "private_token",
            "privatetoken");
    private static final Set<String> BPMN_ERROR_KINDS =
            Set.of("BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "CONFLICT", "UNPROCESSABLE");

    /** The connector id, for example {@code gitlab-issue-create}. */
    final String id;

    /** The parameter names of the operation, besides the common ones; any other name fails the call. */
    private final Set<String> parameters;

    GitlabAction(String id, String... parameters) {
        this.id = id;
        this.parameters = Set.of(parameters);
    }

    public String id() {
        return id;
    }

    /** Runs the action against the registry of the engine that executes the current command; strict, see below. */
    public Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(GitlabAccountRegistry.current(), parameters);
    }

    /**
     * Whether the operation creates something on GitLab that a repeated call would create again: an issue, a
     * comment, a merge request, a pipeline. Updates leave the same state when repeated and reads change nothing.
     */
    public boolean createsOnGitlab() {
        return this == ISSUE_CREATE || this == COMMENT_CREATE || this == MR_CREATE || this == PIPELINE_RUN;
    }

    /** Like {@link #execute(Map)} for delegates: unknown parameter names are tolerated. */
    public Map<String, Object> executeLenient(Map<String, Object> parameters) {
        return executeLenient(GitlabAccountRegistry.current(), parameters);
    }

    /** Like {@link #execute(GitlabAccountRegistry, Map)} for delegates: unknown parameter names are tolerated. */
    public Map<String, Object> executeLenient(GitlabAccountRegistry registry, Map<String, Object> parameters) {
        return execute(registry, parameters, false);
    }

    /**
     * Runs the action against {@code registry}; the account comes from the {@code account} parameter.
     *
     * @throws BpmnError when GitLab answers with a failure that {@code bpmnErrorOn} selects
     * @throws GitlabException for every other failure
     */
    public Map<String, Object> execute(GitlabAccountRegistry registry, Map<String, Object> parameters) {
        return execute(registry, parameters, true);
    }

    /**
     * @param strict whether parameter names outside the operation's own fail the call. The connectors are
     *     strict; a delegate reads all local variables of its task (in a multi-instance activity also the
     *     engine's {@code loopCounter}) and is not. Names that look like a credential or an endpoint fail in
     *     both: those are configuration, never call input.
     */
    private Map<String, Object> execute(
            GitlabAccountRegistry registry, Map<String, Object> parameters, boolean strict) {
        for (String name : parameters.keySet()) {
            if (FORBIDDEN_PARAMETERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new GitlabException(id + ": parameter '" + name + "' is not accepted: tokens, keys and endpoints"
                        + " are configuration (operaton.extensions.connector.gitlab.accounts.<name>.*), never call"
                        + " input; select the configuration with 'account'");
            }
            if (strict && !this.parameters.contains(name) && !COMMON_PARAMETERS.contains(name)) {
                Set<String> known = new TreeSet<>(this.parameters);
                known.addAll(COMMON_PARAMETERS);
                throw new GitlabException(id + ": unknown parameter '" + name + "'; known parameters: " + known);
            }
        }
        GitlabParams params = new GitlabParams(id, parameters);
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        GitlabClient client = registry.account(params.string("account"));
        try {
            return run(client, params);
        } catch (GitlabApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
    }

    abstract Map<String, Object> run(GitlabClient client, GitlabParams params);

    private Set<String> bpmnErrorOn(GitlabParams params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT).replace('-', '_');
            if (!BPMN_ERROR_KINDS.contains(normalized)) {
                throw new GitlabException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(BPMN_ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    // --- helpers shared by the operations ---------------------------------------------------------

    /** {@code /projects/<id or encoded path>} from the {@code project} parameter, else the account's default. */
    String project(GitlabClient client, GitlabParams p) {
        String project = p.string("project") != null ? p.string("project") : client.defaultProject();
        if (project == null) {
            throw new GitlabException(id + ": no 'project' given and the account has no default-project");
        }
        return "/projects/" + Uris.requireProject(id + ": parameter 'project'", project.trim());
    }

    String oneOf(String parameter, String value, Set<String> allowed) {
        if (!allowed.contains(value)) {
            throw new GitlabException(id + ": parameter '" + parameter + "' must be one of " + new TreeSet<>(allowed));
        }
        return value;
    }

    private static void putText(Map<String, Object> body, String key, GitlabParams p, String parameter) {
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

    private static void putLabels(Map<String, Object> body, GitlabParams p) {
        List<String> labels = p.stringList("labels");
        if (!labels.isEmpty()) {
            body.put("labels", String.join(",", labels));
        }
    }

    private static void putIds(Map<String, Object> body, String key, List<Long> ids) {
        if (!ids.isEmpty()) {
            body.put(key, ids);
        }
    }

    Map<String, Object> issueResult(Map<String, Object> issue, boolean confirmed) {
        Map<String, Object> result = new LinkedHashMap<>();
        take(result, "iid", issue, "iid", Long.class, confirmed);
        take(result, "issueId", issue, "id", Long.class, confirmed);
        take(result, "webUrl", issue, "web_url", String.class, confirmed);
        take(result, "state", issue, "state", String.class, confirmed);
        return result;
    }

    /**
     * The pipeline fields of the result. {@code confirmed}: GitLab has created the pipeline, so a field the answer
     * lacks is logged and returned as null (ERR-9) instead of failing the call and making a retry start another pipeline.
     */
    Map<String, Object> pipelineResult(Map<String, Object> pipeline, boolean confirmed) {
        Map<String, Object> result = new LinkedHashMap<>();
        take(result, "pipelineId", pipeline, "id", Long.class, confirmed);
        take(result, "webUrl", pipeline, "web_url", String.class, confirmed);
        take(result, "status", pipeline, "status", String.class, confirmed);
        take(result, "ref", pipeline, "ref", String.class, confirmed);
        take(result, "sha", pipeline, "sha", String.class, confirmed);
        if (result.get("status") instanceof String status) {
            result.put("finished", FINISHED_STATUSES.contains(status));
            result.put("successful", status.equals("success"));
        } else {
            result.put("finished", null);
            result.put("successful", null);
        }
        return result;
    }

    /**
     * The JSON object of the answer to a call that has created something on GitLab. An answer that is empty or not a
     * JSON object is logged and read as an object without fields: the effect is confirmed (ERR-9), the result
     * results are null.
     */
    Map<String, Object> confirmedObject(GitlabClient.Response response, String what) {
        try {
            return response.object(id + ": the created " + what);
        } catch (GitlabException e) {
            LOG.warn(
                    "{}: GitLab confirmed that it created the {} (HTTP {}) but the answer cannot be read ({}); "
                            + "the results are null",
                    id,
                    what,
                    response.status(),
                    e.getMessage());
            return Map.of();
        }
    }

    /** Puts {@code json[jsonKey]} as {@code key}; a missing or mistyped field fails the call, or, once {@code confirmed}, is logged. */
    void take(
            Map<String, Object> result,
            String key,
            Map<String, Object> json,
            String jsonKey,
            Class<?> type,
            boolean confirmed) {
        Object value = json.get(jsonKey);
        if (type.isInstance(value)) {
            result.put(key, value);
        } else if (confirmed) {
            // null, not absent: a connector's output mapping such as ${iid} cannot resolve a missing key and
            // would fail the job after the creation, whose retry would create the object again
            result.put(key, null);
            LOG.warn(
                    "{}: GitLab confirmed the call but its answer has no '{}' of the expected type; "
                            + "the result '{}' is null",
                    id,
                    jsonKey,
                    key);
        } else {
            throw new GitlabException(id + ": the GitLab answer has no '" + jsonKey + "' of the expected type");
        }
    }

    boolean isFinished(Map<String, Object> pipeline) {
        return pipeline.get("status") instanceof String status && FINISHED_STATUSES.contains(status);
    }

    /**
     * Reads the pipeline every {@code interval} until it is finished or {@code timeout} has passed. A read that
     * fails is logged and ends the wait with the last known pipeline: the pipeline exists, a failed job would
     * start another one on retry.
     */
    Map<String, Object> waitFor(
            GitlabClient client, String project, Map<String, Object> created, Duration timeout, Duration interval) {
        long pipelineId = (Long) created.get("id");
        Map<String, Object> last = created;
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        while (true) {
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            Duration left = timeout.minus(elapsed);
            if (left.isNegative() || left.isZero()) {
                LOG.info(
                        "{}: pipeline {} is still {} after the wait of {}",
                        id,
                        pipelineId,
                        last.get("status"),
                        timeout);
                return last;
            }
            Duration pause = left.compareTo(interval) < 0 ? left : interval;
            Map<String, Object> next;
            try {
                client.pause(pause);
                slept = slept.plus(pause);
                next = client.get(project + "/pipelines/" + pipelineId, Map.of())
                        .object(id + ": the pipeline");
                pipelineResult(next, false); // the answer must carry what the result needs
            } catch (GitlabException e) {
                LOG.warn(
                        "{}: waiting for or reading pipeline {} failed ({}); returning its last known status {}",
                        id,
                        pipelineId,
                        e.getMessage(),
                        last.get("status"));
                return last;
            }
            last = next;
            if (isFinished(last)) {
                return last;
            }
        }
    }

    /** The names of the failed jobs of a pipeline, at most {@value #MAX_FAILED_JOBS}. */
    List<String> failedJobs(GitlabClient client, String project, long pipelineId) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("scope[]", "failed");
        query.put("per_page", Integer.toString(MAX_FAILED_JOBS));
        List<String> names = new ArrayList<>();
        for (Map<String, Object> job : client.get(project + "/pipelines/" + pipelineId + "/jobs", query)
                .array(id + ": the jobs of the pipeline")) {
            names.add(Codes.jobName(required(job, "name", String.class)));
        }
        return names;
    }

    /** After the pipeline exists: the failed jobs are a courtesy, their lookup never fails the call. */
    void addFailedJobsQuietly(
            GitlabClient client, String project, Map<String, Object> pipeline, Map<String, Object> result) {
        if (!(result.get("status") instanceof String status)
                || !FAILED_STATUSES.contains(status)
                || !(pipeline.get("id") instanceof Long pipelineId)) {
            return;
        }
        try {
            putFailedJobs(result, failedJobs(client, project, pipelineId));
        } catch (GitlabException e) {
            LOG.warn(
                    "{}: reading the failed jobs of pipeline {} failed ({}); the result has none",
                    id,
                    pipelineId,
                    e.getMessage());
        }
    }

    static void putFailedJobs(Map<String, Object> result, List<String> jobs) {
        result.put("failedJobs", jobs);
        result.put("failedJobsJson", Json.write(jobs));
        result.put("failedJobCount", (long) jobs.size());
    }

    /** A field the answer must carry, with the expected type; fails loudly instead of returning a default. */
    <T> T required(Map<String, Object> json, String key, Class<T> type) {
        Object value = json.get(key);
        if (!type.isInstance(value)) {
            throw new GitlabException(id + ": the GitLab answer has no '" + key + "' of the expected type");
        }
        return type.cast(value);
    }
}
