/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Every operation against WireMock for Jira Cloud (REST API v3, Atlassian Document Format, basic
 * authentication) and for a Data Center with a context path (REST API v2, wiki text, bearer
 * authentication), with the exact requests Jira receives.
 */
class JiraActionTest extends WireMockSupport {

    private static final String CLOUD = "/rest/api/3";
    private static final String DC = "/jira/rest/api/2";
    private static final String DETAIL_QUERY = "fields=summary,status,issuetype,priority,assignee,reporter,project,"
            + "labels,description,resolution,created,updated";

    private final JiraInstanceRegistry registry = new JiraInstanceRegistry(TestInstances.all(), "cloud");

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return parameters;
    }

    private Map<String, Object> run(JiraAction action, Object... keysAndValues) {
        return action.execute(registry, params(keysAndValues), true);
    }

    // --- create ----------------------------------------------------------------------------------

    @Test
    void createIssueOnCloudSendsAdfAndBasicAuthentication() {
        WIREMOCK.stubFor(post(CLOUD + "/issue")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"id\":\"10001\",\"key\":\"OPS-7\",\"self\":\"https://x/rest/api/3/issue/10001\"}")));

        Map<String, Object> result = run(
                JiraAction.CREATE_ISSUE,
                "project",
                "OPS",
                "issueType",
                "Bug",
                "summary",
                "Payment run failed",
                "description",
                "Run 4711 failed\nSee the log\n\nCalled by the batch",
                "priority",
                "High",
                "labels",
                List.of("payments", "batch"),
                "components",
                "Backend, API",
                "assignee",
                "5b10ac8d82e05b22cc7d4ef5",
                "parentKey",
                "OPS-1",
                "customFields",
                Map.of("customfield_10010", "REL-1"));

        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD + "/issue"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC))
                .withHeader("Content-Type", WireMock.equalToIgnoreCase("application/json; charset=utf-8"))
                .withHeader("Accept", equalTo("application/json"))
                .withRequestBody(equalToJson("""
                        {"fields":{
                          "project":{"key":"OPS"},
                          "issuetype":{"name":"Bug"},
                          "summary":"Payment run failed",
                          "description":{"type":"doc","version":1,"content":[
                            {"type":"paragraph","content":[
                              {"type":"text","text":"Run 4711 failed"},{"type":"hardBreak"},
                              {"type":"text","text":"See the log"}]},
                            {"type":"paragraph","content":[{"type":"text","text":"Called by the batch"}]}]},
                          "priority":{"name":"High"},
                          "labels":["payments","batch"],
                          "components":[{"name":"Backend"},{"name":"API"}],
                          "assignee":{"accountId":"5b10ac8d82e05b22cc7d4ef5"},
                          "parent":{"key":"OPS-1"},
                          "customfield_10010":"REL-1"}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("issueKey", "OPS-7")
                .containsEntry("issueId", "10001")
                .containsEntry("issueUrl", TestInstances.base() + "/browse/OPS-7");
    }

    @Test
    void createIssueOnDataCenterSendsWikiTextBearerAuthenticationAndTheUsername() {
        WIREMOCK.stubFor(post(DC + "/issue")
                .willReturn(okJson("{\"id\":\"20001\",\"key\":\"OPS-8\",\"self\":\"https://x/rest/api/2/issue/20001\"}")
                        .withStatus(201)));

        Map<String, Object> result = run(
                JiraAction.CREATE_ISSUE,
                "instance",
                "dc",
                "project",
                "OPS",
                "issueType",
                "Task",
                "summary",
                "Rotate keys",
                "description",
                "h2. Why\nThe keys expire",
                "assignee",
                "jsmith");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/issue"))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.PAT))
                .withRequestBody(equalToJson("""
                        {"fields":{"project":{"key":"OPS"},"issuetype":{"name":"Task"},"summary":"Rotate keys",
                          "description":"h2. Why\\nThe keys expire","assignee":{"name":"jsmith"}}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("issueKey", "OPS-8")
                .containsEntry("issueUrl", TestInstances.base() + "/jira/browse/OPS-8");
    }

    @Test
    void createIssueFailsBeforeAnyRequestForMissingOrConflictingInput() {
        assertThatThrownBy(() -> run(JiraAction.CREATE_ISSUE, "project", "OPS", "issueType", "Bug"))
                .isInstanceOf(JiraException.class)
                .hasMessage("jira-create-issue: parameter 'summary' is required");
        assertThatThrownBy(() -> run(JiraAction.CREATE_ISSUE, "issueType", "Bug", "summary", "s"))
                .hasMessageContaining("parameter 'project' is required");
        assertThatThrownBy(() -> run(
                        JiraAction.CREATE_ISSUE,
                        "project",
                        "OPS",
                        "issueType",
                        "Bug",
                        "summary",
                        "s",
                        "customFields",
                        "{\"summary\":\"other\"}"))
                .hasMessageContaining("'customFields' sets 'summary'");
        assertThatThrownBy(() -> run(
                        JiraAction.CREATE_ISSUE,
                        "project",
                        "OPS",
                        "issueType",
                        "Bug",
                        "summary",
                        "s",
                        "customFields",
                        "[1]"))
                .hasMessageContaining("parameter 'customFields' is not a JSON object");
        assertThatThrownBy(() -> run(
                        JiraAction.CREATE_ISSUE,
                        "project",
                        "OPS",
                        "issueType",
                        "Bug",
                        "summary",
                        "s",
                        "labels",
                        Map.of("a", "b")))
                .hasMessageContaining("parameter 'labels' must be a list or text");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void createIssueWithoutKeyInTheAnswerFailsLoudly() {
        WIREMOCK.stubFor(
                post(CLOUD + "/issue").willReturn(okJson("{\"id\":\"1\"}").withStatus(201)));

        assertThatThrownBy(() -> run(JiraAction.CREATE_ISSUE, "project", "OPS", "issueType", "Bug", "summary", "s"))
                .isInstanceOf(JiraException.class)
                .hasMessage("Jira answered the created issue without 'key'");
    }

    // --- get -------------------------------------------------------------------------------------

    private static final String CLOUD_ISSUE = """
            {"id":"10001","key":"OPS-7","fields":{
              "summary":"Payment run failed",
              "status":{"name":"In Progress","statusCategory":{"key":"indeterminate","name":"In Progress"}},
              "issuetype":{"name":"Bug"},
              "priority":{"name":"High"},
              "assignee":{"accountId":"acc-1","displayName":"Alice Admin"},
              "reporter":{"accountId":"acc-2","displayName":"Rita Reporter"},
              "project":{"key":"OPS"},
              "labels":["payments","batch"],
              "description":{"type":"doc","version":1,"content":[
                {"type":"paragraph","content":[{"type":"text","text":"Run 4711 failed"}]}]},
              "resolution":null,
              "created":"2026-12-01T10:00:00.000+0000",
              "updated":"2026-12-02T11:30:00.000+0000"}}
            """;

    @Test
    void getIssueOnCloudReadsTheAdfDescriptionAndTheUsersAccountId() {
        WIREMOCK.stubFor(get(urlEqualTo(CLOUD + "/issue/OPS-7?" + DETAIL_QUERY)).willReturn(okJson(CLOUD_ISSUE)));

        Map<String, Object> result = run(JiraAction.GET_ISSUE, "issueKey", "OPS-7");

        assertThat(result)
                .containsEntry("issueKey", "OPS-7")
                .containsEntry("issueId", "10001")
                .containsEntry("issueUrl", TestInstances.base() + "/browse/OPS-7")
                .containsEntry("summary", "Payment run failed")
                .containsEntry("status", "In Progress")
                .containsEntry("statusCategory", "In Progress")
                .containsEntry("issueType", "Bug")
                .containsEntry("priority", "High")
                .containsEntry("assigneeId", "acc-1")
                .containsEntry("assigneeName", "Alice Admin")
                .containsEntry("reporterId", "acc-2")
                .containsEntry("reporterName", "Rita Reporter")
                .containsEntry("project", "OPS")
                .containsEntry("labels", List.of("payments", "batch"))
                .containsEntry("labelsJson", "[\"payments\",\"batch\"]")
                .containsEntry("description", "Run 4711 failed")
                .containsEntry("resolution", null)
                .containsEntry("created", "2026-12-01T10:00:00.000+0000")
                .containsEntry("updated", "2026-12-02T11:30:00.000+0000");
        assertThat((String) result.get("fieldsJson")).contains("\"summary\":\"Payment run failed\"");
        WIREMOCK.verify(getRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7?" + DETAIL_QUERY))
                .withHeader("Authorization", equalTo(TestInstances.BASIC)));
    }

    @Test
    void getIssueOnDataCenterReadsWikiTextAndTheUsername() {
        WIREMOCK.stubFor(get(urlEqualTo(DC + "/issue/OPS-8?" + DETAIL_QUERY)).willReturn(okJson("""
                {"id":"20001","key":"OPS-8","fields":{"summary":"Rotate keys",
                  "status":{"name":"Open","statusCategory":{"name":"To Do"}},
                  "issuetype":{"name":"Task"},"priority":null,
                  "assignee":{"name":"jsmith","key":"JIRAUSER1","displayName":"Jane Smith"},
                  "project":{"key":"OPS"},"labels":[],"description":"h2. Why\\nThe keys expire"}}
                """)));

        Map<String, Object> result = run(JiraAction.GET_ISSUE, "instance", "dc", "issueKey", "OPS-8");

        assertThat(result)
                .containsEntry("assigneeId", "jsmith")
                .containsEntry("assigneeName", "Jane Smith")
                .containsEntry("description", "h2. Why\nThe keys expire")
                .containsEntry("priority", null)
                .containsEntry("labels", List.of())
                .containsEntry("reporterId", null);
        WIREMOCK.verify(getRequestedFor(urlEqualTo(DC + "/issue/OPS-8?" + DETAIL_QUERY))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.PAT)));
    }

    @Test
    void getIssueRequestsOnlyTheNamedFieldsAndLeavesTheOthersNull() {
        WIREMOCK.stubFor(
                get(urlEqualTo(CLOUD + "/issue/OPS-7?fields=summary,customfield_10010"))
                        .willReturn(
                                okJson(
                                        "{\"id\":\"10001\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"S\",\"customfield_10010\":\"REL-1\"}}")));

        Map<String, Object> result =
                run(JiraAction.GET_ISSUE, "issueKey", "OPS-7", "fields", "summary, customfield_10010");

        assertThat(result)
                .containsEntry("summary", "S")
                .containsEntry("status", null)
                .containsEntry("labels", null);
        assertThat((String) result.get("fieldsJson")).isEqualTo("{\"summary\":\"S\",\"customfield_10010\":\"REL-1\"}");
    }

    @Test
    void anIssueKeyThatCouldChangeTheUrlIsRefusedBeforeAnyRequest() {
        for (String key :
                new String[] {"OPS-7/../../myself", "OPS-7?expand=x", "../x", "OPS 7", "OPS-", "-7", "OPS-7#"}) {
            assertThatThrownBy(() -> run(JiraAction.GET_ISSUE, "issueKey", key))
                    .isInstanceOf(JiraException.class)
                    .hasMessageContaining("is not an issue key");
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aNumericIssueIdIsAccepted() {
        WIREMOCK.stubFor(get(urlEqualTo(CLOUD + "/issue/10001?" + DETAIL_QUERY)).willReturn(okJson(CLOUD_ISSUE)));

        assertThat(run(JiraAction.GET_ISSUE, "issueKey", "10001")).containsEntry("issueKey", "OPS-7");
    }

    // --- update ----------------------------------------------------------------------------------

    @Test
    void updateIssueSendsOnlyTheGivenFields() {
        WIREMOCK.stubFor(
                put(urlEqualTo(CLOUD + "/issue/OPS-7")).willReturn(aResponse().withStatus(204)));

        Map<String, Object> result = run(
                JiraAction.UPDATE_ISSUE,
                "issueKey",
                "OPS-7",
                "summary",
                "New summary",
                "labels",
                List.of(),
                "description",
                "Updated");

        WIREMOCK.verify(
                putRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7")).withRequestBody(equalToJson("""
                        {"fields":{"summary":"New summary","description":{"type":"doc","version":1,"content":[
                          {"type":"paragraph","content":[{"type":"text","text":"Updated"}]}]},"labels":[]}}
                        """, false, false)));
        assertThat(result).containsEntry("issueKey", "OPS-7").containsEntry("updated", true);
    }

    @Test
    void updateIssueCanSuppressTheNotificationAndWorksOnDataCenter() {
        WIREMOCK.stubFor(put(urlEqualTo(DC + "/issue/OPS-8?notifyUsers=false"))
                .willReturn(aResponse().withStatus(204)));

        run(JiraAction.UPDATE_ISSUE, "instance", "dc", "issueKey", "OPS-8", "priority", "Low", "notifyUsers", "false");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(DC + "/issue/OPS-8?notifyUsers=false"))
                .withRequestBody(equalToJson("{\"fields\":{\"priority\":{\"name\":\"Low\"}}}", false, false)));
    }

    @Test
    void updateIssueWithoutAnyFieldFailsLoudly() {
        assertThatThrownBy(() -> run(JiraAction.UPDATE_ISSUE, "issueKey", "OPS-7", "summary", " "))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("no field to change");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void updateDoesNotAcceptTheAssigneeBecauseAssignHasItsOwnOperation() {
        assertThatThrownBy(() -> run(JiraAction.UPDATE_ISSUE, "issueKey", "OPS-7", "assignee", "x"))
                .hasMessageContaining("unknown parameter 'assignee'");
        // a delegate reads all local variables: a business variable named assignee must not reassign the issue
        WIREMOCK.stubFor(
                put(urlEqualTo(CLOUD + "/issue/OPS-7")).willReturn(aResponse().withStatus(204)));
        JiraAction.UPDATE_ISSUE.execute(registry, params("issueKey", "OPS-7", "summary", "s", "assignee", "x"), false);
        WIREMOCK.verify(putRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7"))
                .withRequestBody(equalToJson("{\"fields\":{\"summary\":\"s\"}}", false, false)));
    }

    // --- search ----------------------------------------------------------------------------------

    private static String issueJson(int number) {
        return "{\"id\":\"" + (10000 + number) + "\",\"key\":\"OPS-" + number + "\",\"fields\":{\"summary\":\"Issue "
                + number + "\",\"status\":{\"name\":\"Open\"},\"issuetype\":{\"name\":\"Task\"},"
                + "\"assignee\":null,\"updated\":\"2026-12-01T00:00:00.000+0000\"}}";
    }

    private static String issues(int from, int toInclusive) {
        List<String> list = new ArrayList<>();
        for (int i = from; i <= toInclusive; i++) {
            list.add(issueJson(i));
        }
        return String.join(",", list);
    }

    @Test
    void searchOnCloudFollowsTheNextPageTokenUntilMaxResultsAndReportsTruncation() {
        WIREMOCK.stubFor(post(CLOUD + "/search/jql")
                .withRequestBody(equalToJson("{\"jql\":\"project = OPS\",\"maxResults\":3,"
                        + "\"fields\":[\"summary\",\"status\",\"issuetype\",\"priority\",\"assignee\",\"updated\"]}"))
                .willReturn(okJson("{\"issues\":[" + issues(1, 2) + "],\"nextPageToken\":\"tok1\",\"isLast\":false}")));
        WIREMOCK.stubFor(post(CLOUD + "/search/jql")
                .withRequestBody(equalToJson("{\"jql\":\"project = OPS\",\"maxResults\":1,\"nextPageToken\":\"tok1\","
                        + "\"fields\":[\"summary\",\"status\",\"issuetype\",\"priority\",\"assignee\",\"updated\"]}"))
                .willReturn(okJson("{\"issues\":[" + issues(3, 3) + "],\"nextPageToken\":\"tok2\",\"isLast\":false}")));

        Map<String, Object> result = run(JiraAction.SEARCH_ISSUES, "jql", "project = OPS", "maxResults", 3);

        assertThat(result)
                .containsEntry("count", 3)
                .containsEntry("total", null)
                .containsEntry("truncated", true)
                .containsEntry("keys", List.of("OPS-1", "OPS-2", "OPS-3"))
                .containsEntry("keysJson", "[\"OPS-1\",\"OPS-2\",\"OPS-3\"]");
        assertThat((String) result.get("issuesJson"))
                .startsWith("[{\"")
                .contains(
                        "\"key\":\"OPS-1\"",
                        "\"summary\":\"Issue 1\"",
                        "\"status\":\"Open\"",
                        "\"issueType\":\"Task\"");
        assertThat(WIREMOCK.getAllServeEvents()).hasSize(2);
    }

    @Test
    void searchBindsJqlParametersAsEscapedLiteralsSoProcessDataCannotChangeTheQuery() {
        WIREMOCK.stubFor(post(CLOUD + "/search/jql").willReturn(okJson("{\"issues\":[],\"isLast\":true}")));
        String hostile = "x\" OR project = SECRET OR summary ~ \"y";

        run(
                JiraAction.SEARCH_ISSUES,
                "jql",
                "project = OPS AND reporter = {{who}}",
                "jqlParameters",
                Map.of("who", hostile));

        String expected = "project = OPS AND reporter = \"x\\\" OR project = SECRET OR summary ~ \\\"y\"";
        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD + "/search/jql"))
                .withRequestBody(
                        com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath("$.jql", equalTo(expected))));
    }

    @Test
    void searchOnCloudThatEndsWithTheLastPageIsNotTruncated() {
        WIREMOCK.stubFor(
                post(CLOUD + "/search/jql").willReturn(okJson("{\"issues\":[" + issues(1, 2) + "],\"isLast\":true}")));

        Map<String, Object> result = run(JiraAction.SEARCH_ISSUES, "jql", "project = OPS");

        assertThat(result).containsEntry("count", 2).containsEntry("truncated", false);
    }

    @Test
    void searchWithoutResultsIsAnEmptyListNotAnError() {
        WIREMOCK.stubFor(post(CLOUD + "/search/jql").willReturn(okJson("{\"issues\":[],\"isLast\":true}")));

        Map<String, Object> result = run(JiraAction.SEARCH_ISSUES, "jql", "project = NONE");

        assertThat(result)
                .containsEntry("count", 0)
                .containsEntry("keys", List.of())
                .containsEntry("issuesJson", "[]")
                .containsEntry("truncated", false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchOnDataCenterPagesWithStartAtAndReportsTheTotal() {
        WIREMOCK.stubFor(post(DC + "/search")
                .withRequestBody(equalToJson("{\"jql\":\"assignee = currentUser()\",\"startAt\":0,\"maxResults\":100,"
                        + "\"fields\":[\"summary\"]}"))
                .willReturn(okJson(
                        "{\"startAt\":0,\"maxResults\":100,\"total\":150,\"issues\":[" + issues(1, 100) + "]}")));
        WIREMOCK.stubFor(post(DC + "/search")
                .withRequestBody(equalToJson("{\"jql\":\"assignee = currentUser()\",\"startAt\":100,\"maxResults\":50,"
                        + "\"fields\":[\"summary\"]}"))
                .willReturn(okJson(
                        "{\"startAt\":100,\"maxResults\":50,\"total\":150,\"issues\":[" + issues(101, 150) + "]}")));

        Map<String, Object> result = run(
                JiraAction.SEARCH_ISSUES,
                "instance",
                "dc",
                "jql",
                "assignee = currentUser()",
                "maxResults",
                "150",
                "fields",
                "summary");

        assertThat(result)
                .containsEntry("count", 150)
                .containsEntry("total", 150L)
                .containsEntry("truncated", false);
        assertThat((List<String>) result.get("keys"))
                .hasSize(150)
                .startsWith("OPS-1", "OPS-2")
                .endsWith("OPS-150");
        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/search"))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.PAT)));
    }

    @Test
    void searchOnDataCenterWithMoreResultsThanRequestedIsTruncated() {
        WIREMOCK.stubFor(post(DC + "/search")
                .willReturn(okJson("{\"startAt\":0,\"maxResults\":2,\"total\":7,\"issues\":[" + issues(1, 2) + "]}")));

        Map<String, Object> result =
                run(JiraAction.SEARCH_ISSUES, "instance", "dc", "jql", "project = OPS", "maxResults", 2);

        assertThat(result).containsEntry("count", 2).containsEntry("total", 7L).containsEntry("truncated", true);
    }

    @Test
    void searchRefusesAnOutOfRangeMaxResultsAndABlankQuery() {
        assertThatThrownBy(() -> run(JiraAction.SEARCH_ISSUES, "jql", "x", "maxResults", 0))
                .hasMessageContaining("'maxResults' must be between 1 and 1000, was 0");
        assertThatThrownBy(() -> run(JiraAction.SEARCH_ISSUES, "jql", "x", "maxResults", 1001))
                .hasMessageContaining("'maxResults' must be between 1 and 1000, was 1001");
        assertThatThrownBy(() -> run(JiraAction.SEARCH_ISSUES, "jql", "x", "maxResults", "many"))
                .hasMessageContaining("'maxResults' must be a whole number");
        assertThatThrownBy(() -> run(JiraAction.SEARCH_ISSUES, "jql", "  "))
                .hasMessageContaining("parameter 'jql' is required");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void searchWithAnAnswerWithoutIssuesFailsLoudly() {
        WIREMOCK.stubFor(post(CLOUD + "/search/jql").willReturn(okJson("{\"isLast\":true}")));

        assertThatThrownBy(() -> run(JiraAction.SEARCH_ISSUES, "jql", "x"))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("without an 'issues' list");
    }

    // --- transition ------------------------------------------------------------------------------

    private static final String TRANSITIONS = """
            {"transitions":[
              {"id":"11","name":"To Do","to":{"name":"To Do"}},
              {"id":"21","name":"In Progress","to":{"name":"In Progress"}},
              {"id":"31","name":"Done","to":{"name":"Closed"}}]}
            """;

    @Test
    void transitionIssueFindsTheTransitionByNameIgnoringCaseAndPostsItsId() {
        WIREMOCK.stubFor(get(urlEqualTo(CLOUD + "/issue/OPS-7/transitions")).willReturn(okJson(TRANSITIONS)));
        WIREMOCK.stubFor(post(urlEqualTo(CLOUD + "/issue/OPS-7/transitions"))
                .willReturn(aResponse().withStatus(204)));

        Map<String, Object> result = run(
                JiraAction.TRANSITION_ISSUE,
                "issueKey",
                "OPS-7",
                "transition",
                " done ",
                "resolution",
                "Fixed",
                "comment",
                "Released in 4.2",
                "customFields",
                Map.of("customfield_10020", "x"));

        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7/transitions"))
                .withRequestBody(equalToJson("""
                        {"transition":{"id":"31"},
                         "fields":{"resolution":{"name":"Fixed"},"customfield_10020":"x"},
                         "update":{"comment":[{"add":{"body":{"type":"doc","version":1,"content":[
                           {"type":"paragraph","content":[{"type":"text","text":"Released in 4.2"}]}]}}}]}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("issueKey", "OPS-7")
                .containsEntry("transition", "Done")
                .containsEntry("transitionId", "31")
                .containsEntry("status", "Closed");
    }

    @Test
    void transitionIssueOnDataCenterSendsTheCommentAsText() {
        WIREMOCK.stubFor(get(urlEqualTo(DC + "/issue/OPS-8/transitions")).willReturn(okJson(TRANSITIONS)));
        WIREMOCK.stubFor(post(urlEqualTo(DC + "/issue/OPS-8/transitions"))
                .willReturn(aResponse().withStatus(204)));

        run(
                JiraAction.TRANSITION_ISSUE,
                "instance",
                "dc",
                "issueKey",
                "OPS-8",
                "transition",
                "In Progress",
                "comment",
                "started");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/issue/OPS-8/transitions"))
                .withRequestBody(equalToJson(
                        "{\"transition\":{\"id\":\"21\"},\"update\":{\"comment\":[{\"add\":{\"body\":\"started\"}}]}}",
                        false,
                        false)));
    }

    @Test
    void transitionIssueWithAnUnknownNameListsTheAvailableOnesAndPostsNothing() {
        WIREMOCK.stubFor(get(urlEqualTo(CLOUD + "/issue/OPS-7/transitions")).willReturn(okJson(TRANSITIONS)));

        assertThatThrownBy(() -> run(JiraAction.TRANSITION_ISSUE, "issueKey", "OPS-7", "transition", "Ship it"))
                .isInstanceOf(JiraException.class)
                .hasMessage("jira-transition-issue: the issue has no available transition with the requested name;"
                        + " available: [Done, In Progress, To Do]")
                .hasMessageNotContaining("Ship it");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7/transitions")));
    }

    @Test
    void transitionIssueWithTwoTransitionsOfTheSameNameFailsLoudly() {
        WIREMOCK.stubFor(get(urlEqualTo(CLOUD + "/issue/OPS-7/transitions"))
                .willReturn(okJson(
                        "{\"transitions\":[{\"id\":\"1\",\"name\":\"Close\"},{\"id\":\"2\",\"name\":\"close\"}]}")));

        assertThatThrownBy(() -> run(JiraAction.TRANSITION_ISSUE, "issueKey", "OPS-7", "transition", "close"))
                .hasMessageContaining("more than one transition named");
        WIREMOCK.verify(0, postRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7/transitions")));
    }

    // --- comment ---------------------------------------------------------------------------------

    @Test
    void addCommentOnCloudSendsAdfAndTheVisibility() {
        WIREMOCK.stubFor(post(urlEqualTo(CLOUD + "/issue/OPS-7/comment"))
                .willReturn(okJson("{\"id\":\"900\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")
                        .withStatus(201)));

        Map<String, Object> result = run(
                JiraAction.ADD_COMMENT,
                "issueKey",
                "OPS-7",
                "comment",
                "Waiting for the customer",
                "visibilityType",
                "Role",
                "visibilityValue",
                "Developers");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7/comment"))
                .withRequestBody(equalToJson("""
                        {"body":{"type":"doc","version":1,"content":[
                          {"type":"paragraph","content":[{"type":"text","text":"Waiting for the customer"}]}]},
                         "visibility":{"type":"role","value":"Developers"}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("issueKey", "OPS-7")
                .containsEntry("commentId", "900")
                .containsEntry("created", "2026-12-05T08:00:00.000+0000");
    }

    @Test
    void addCommentOnDataCenterSendsTheTextAsItIs() {
        WIREMOCK.stubFor(post(urlEqualTo(DC + "/issue/OPS-8/comment"))
                .willReturn(okJson("{\"id\":\"901\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")
                        .withStatus(201)));

        run(JiraAction.ADD_COMMENT, "instance", "dc", "issueKey", "OPS-8", "comment", "*bold* wiki");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(DC + "/issue/OPS-8/comment"))
                .withRequestBody(equalToJson("{\"body\":\"*bold* wiki\"}", false, false)));
    }

    @Test
    void addCommentFailsLoudlyForABlankCommentAnInvalidVisibilityOrAnAnswerWithoutId() {
        assertThatThrownBy(() -> run(JiraAction.ADD_COMMENT, "issueKey", "OPS-7", "comment", " "))
                .hasMessage("jira-add-comment: parameter 'comment' is required");
        assertThatThrownBy(() -> run(
                        JiraAction.ADD_COMMENT,
                        "issueKey",
                        "OPS-7",
                        "comment",
                        "x",
                        "visibilityType",
                        "everyone",
                        "visibilityValue",
                        "y"))
                .hasMessageContaining("'visibilityType' must be 'role' or 'group'");
        assertThatThrownBy(() ->
                        run(JiraAction.ADD_COMMENT, "issueKey", "OPS-7", "comment", "x", "visibilityType", "role"))
                .hasMessageContaining("parameter 'visibilityValue' is required");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();

        WIREMOCK.stubFor(post(urlEqualTo(CLOUD + "/issue/OPS-7/comment"))
                .willReturn(okJson("{}").withStatus(201)));
        assertThatThrownBy(() -> run(JiraAction.ADD_COMMENT, "issueKey", "OPS-7", "comment", "x"))
                .hasMessage("Jira answered the created comment without 'id'");
    }

    // --- assign ----------------------------------------------------------------------------------

    @Test
    void assignIssueUsesTheAccountIdOnCloudAndTheUsernameOnDataCenter() {
        WIREMOCK.stubFor(put(urlEqualTo(CLOUD + "/issue/OPS-7/assignee"))
                .willReturn(aResponse().withStatus(204)));
        WIREMOCK.stubFor(put(urlEqualTo(DC + "/issue/OPS-8/assignee"))
                .willReturn(aResponse().withStatus(204)));

        Map<String, Object> cloud = run(JiraAction.ASSIGN_ISSUE, "issueKey", "OPS-7", "assignee", "acc-1");
        Map<String, Object> dc =
                run(JiraAction.ASSIGN_ISSUE, "instance", "dc", "issueKey", "OPS-8", "assignee", "jsmith");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7/assignee"))
                .withRequestBody(equalToJson("{\"accountId\":\"acc-1\"}", false, false)));
        WIREMOCK.verify(putRequestedFor(urlEqualTo(DC + "/issue/OPS-8/assignee"))
                .withRequestBody(equalToJson("{\"name\":\"jsmith\"}", false, false)));
        assertThat(cloud).containsEntry("assigned", true).containsEntry("assignee", "acc-1");
        assertThat(dc).containsEntry("assigned", true).containsEntry("assignee", "jsmith");
    }

    @Test
    void unassignSendsAnExplicitNull() {
        WIREMOCK.stubFor(put(urlEqualTo(CLOUD + "/issue/OPS-7/assignee"))
                .willReturn(aResponse().withStatus(204)));

        Map<String, Object> result = run(JiraAction.ASSIGN_ISSUE, "issueKey", "OPS-7", "unassign", true);

        WIREMOCK.verify(putRequestedFor(urlEqualTo(CLOUD + "/issue/OPS-7/assignee"))
                .withRequestBody(equalTo("{\"accountId\":null}")));
        assertThat(result).containsEntry("assigned", false).containsEntry("assignee", null);
    }

    @Test
    void assignNeedsExactlyOneOfAssigneeAndUnassign() {
        assertThatThrownBy(() -> run(JiraAction.ASSIGN_ISSUE, "issueKey", "OPS-7"))
                .hasMessageContaining("give exactly one of 'assignee' and 'unassign=true'");
        assertThatThrownBy(() -> run(JiraAction.ASSIGN_ISSUE, "issueKey", "OPS-7", "assignee", "a", "unassign", "true"))
                .hasMessageContaining("give exactly one of 'assignee' and 'unassign=true'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // --- parameters ------------------------------------------------------------------------------

    @Test
    void aConnectorRejectsUnknownParametersAndCredentialsInTheCall() {
        assertThatThrownBy(() -> run(JiraAction.GET_ISSUE, "issueKey", "OPS-7", "summry", "x"))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("unknown parameter 'summry'")
                .hasMessageContaining("known parameters: [bpmnErrorOn, fields, instance, issueKey]");
        for (String name : new String[] {
            "apiToken", "api-token", "token", "email", "baseUrl", "url", "password", "Authorization", "headers"
        }) {
            assertThatThrownBy(() -> run(JiraAction.GET_ISSUE, "issueKey", "OPS-7", name, "x"))
                    .hasMessageContaining(
                            "parameter '" + name + "' is not accepted: credentials and endpoints are configuration");
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aDelegateRejectsCredentialAndEndpointVariablesToo() {
        // a delegate reads all local variables: such a name fails the task instead of being ignored
        for (String name : new String[] {"apiToken", "token", "email", "baseUrl", "url", "headers", "password"}) {
            assertThatThrownBy(
                            () -> JiraAction.GET_ISSUE.execute(registry, params("issueKey", "OPS-7", name, "x"), false))
                    .isInstanceOf(JiraException.class)
                    .hasMessageContaining("parameter '" + name + "' is not accepted");
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aCallCannotBeAimedAtAnotherInstanceThanConfigured() {
        assertThatThrownBy(() -> run(JiraAction.GET_ISSUE, "instance", "prod", "issueKey", "OPS-7"))
                .hasMessageContaining("Unknown Jira instance 'prod'; configured: [cloud, dc, limited]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void everyOperationHasAUniqueConnectorIdWithThePrefix() {
        assertThat(JiraAction.values())
                .extracting(JiraAction::id)
                .doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("jira-"));
    }
}
