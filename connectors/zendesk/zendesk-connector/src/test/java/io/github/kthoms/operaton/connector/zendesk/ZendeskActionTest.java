/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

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
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.WireMock;
import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Every operation against WireMock with the exact requests Zendesk receives, for the instance with API token
 * authentication (base URL at the server root) and for the one with an OAuth access token (base URL with a path
 * prefix).
 */
class ZendeskActionTest extends WireMockSupport {

    private static final String API = "/api/v2";
    private static final String PROXY_API = "/proxy/api/v2";

    private final ZendeskInstanceRegistry registry = new ZendeskInstanceRegistry(TestInstances.all(), "token");

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            parameters.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return parameters;
    }

    private Map<String, Object> run(ZendeskAction action, Object... keysAndValues) {
        return action.execute(registry, params(keysAndValues), true);
    }

    // --- create ----------------------------------------------------------------------------------

    @Test
    void createTicketSendsTheTicketWithBasicTokenAuthentication() {
        WIREMOCK.stubFor(post(API + "/tickets.json")
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                                "{\"ticket\":{\"id\":35436,\"status\":\"new\",\"created_at\":\"2026-12-05T08:00:00Z\","
                                        + "\"subject\":\"Complaint\"},\"audit\":{}}")));

        Map<String, Object> result = run(
                ZendeskAction.CREATE_TICKET,
                "subject",
                "Complaint about order 4711",
                "comment",
                "The parcel arrived damaged.\nPlease advise.",
                "requesterEmail",
                "customer@example.test",
                "requesterName",
                "Casey Customer",
                "priority",
                "High",
                "type",
                "incident",
                "status",
                "open",
                "tags",
                List.of("complaint", "order-4711"),
                "customFields",
                Map.of("360001234", "4711"),
                "assigneeId",
                "1001",
                "groupId",
                2002,
                "externalId",
                "case-4711");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(API + "/tickets.json"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC))
                .withHeader("Content-Type", WireMock.equalToIgnoreCase("application/json; charset=utf-8"))
                .withHeader("Accept", equalTo("application/json"))
                .withRequestBody(equalToJson("""
                        {"ticket":{
                          "subject":"Complaint about order 4711",
                          "comment":{"body":"The parcel arrived damaged.\\nPlease advise.","public":true},
                          "requester":{"email":"customer@example.test","name":"Casey Customer"},
                          "status":"open",
                          "priority":"high",
                          "type":"incident",
                          "assignee_id":1001,
                          "group_id":2002,
                          "custom_fields":[{"id":360001234,"value":"4711"}],
                          "tags":["complaint","order-4711"],
                          "external_id":"case-4711"}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("ticketId", 35436L)
                .containsEntry("ticketUrl", TestInstances.base() + "/agent/tickets/35436")
                .containsEntry("status", "new")
                .containsEntry("createdAt", "2026-12-05T08:00:00Z");
    }

    @Test
    void createTicketWithOnlyTheRequiredParametersSendsSubjectAndAPublicComment() {
        WIREMOCK.stubFor(post(PROXY_API + "/tickets.json")
                .willReturn(okJson("{\"ticket\":{\"id\":9,\"status\":\"new\"}}").withStatus(201)));

        run(ZendeskAction.CREATE_TICKET, "instance", "oauth", "subject", "S", "comment", "C");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(PROXY_API + "/tickets.json"))
                .withHeader("Authorization", equalTo("Bearer " + TestInstances.OAUTH))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"subject\":\"S\",\"comment\":{\"body\":\"C\",\"public\":true}}}",
                        false,
                        false)));
    }

    @Test
    void createTicketAcceptsAnInternalFirstComment() {
        WIREMOCK.stubFor(post(API + "/tickets.json")
                .willReturn(okJson("{\"ticket\":{\"id\":9}}").withStatus(201)));

        run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "public", "false");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(API + "/tickets.json"))
                .withRequestBody(
                        equalToJson("{\"ticket\":{\"comment\":{\"body\":\"C\",\"public\":false}}}", false, true)));
    }

    @Test
    void createTicketThatZendeskAcceptedButAnsweredWithoutAnIdDoesNotFailAndSetsNoResult() {
        WIREMOCK.stubFor(post(API + "/tickets.json")
                .willReturn(okJson("{\"unexpected\":true}").withStatus(201)));

        Map<String, Object> result = run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C");

        assertThat(result).isEmpty();
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo(API + "/tickets.json")));
    }

    @Test
    void createTicketRefusesWrongParametersBeforeAnyRequest() {
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "comment", "C"))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("zendesk-create-ticket: parameter 'subject' is required");
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "subject", "S"))
                .hasMessage("zendesk-create-ticket: parameter 'comment' is required");
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "priority", "huge"))
                .hasMessage("zendesk-create-ticket: parameter 'priority' must be one of [high, low, normal, urgent]");
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "status", "closed"))
                .hasMessageContaining("parameter 'status' must be one of [hold, new, open, pending, solved]");
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "requesterName", "N"))
                .hasMessage("zendesk-create-ticket: parameter 'requesterName' needs 'requesterEmail'");
        assertThatThrownBy(() -> run(
                        ZendeskAction.CREATE_TICKET,
                        "subject",
                        "S",
                        "comment",
                        "C",
                        "customFields",
                        Map.of("priority_x", "1")))
                .hasMessage("zendesk-create-ticket: the keys of 'customFields' must be numeric ticket field ids");
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "assigneeId", "-3"))
                .hasMessage("zendesk-create-ticket: parameter 'assigneeId' must be a positive numeric id");
        assertThatThrownBy(() -> run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "public", "maybe"))
                .hasMessageContaining("parameter 'public' must be a boolean");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void customFieldsMayBeJsonText() {
        WIREMOCK.stubFor(post(API + "/tickets.json")
                .willReturn(okJson("{\"ticket\":{\"id\":9}}").withStatus(201)));

        run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C", "customFields", "{\"42\":true}");

        WIREMOCK.verify(postRequestedFor(urlEqualTo(API + "/tickets.json"))
                .withRequestBody(
                        equalToJson("{\"ticket\":{\"custom_fields\":[{\"id\":42,\"value\":true}]}}", false, true)));
    }

    // --- get -------------------------------------------------------------------------------------

    @Test
    void getTicketReturnsTheDocumentedResultAndNullForWhatTheTicketDoesNotHave() {
        WIREMOCK.stubFor(get(API + "/tickets/35436.json").willReturn(okJson("""
                        {"ticket":{"id":35436,"subject":"Complaint","description":"The parcel arrived damaged.",
                         "status":"open","priority":null,"type":"incident","requester_id":20978392,
                         "assignee_id":null,"group_id":98738,"organization_id":null,"external_id":"case-4711",
                         "tags":["complaint","order-4711"],"created_at":"2026-12-05T08:00:00Z",
                         "updated_at":"2026-12-05T09:00:00Z","custom_fields":[{"id":360001234,"value":"4711"}]}}
                        """)));

        Map<String, Object> result = run(ZendeskAction.GET_TICKET, "ticketId", 35436);

        assertThat(result)
                .containsEntry("ticketId", 35436L)
                .containsEntry("ticketUrl", TestInstances.base() + "/agent/tickets/35436")
                .containsEntry("subject", "Complaint")
                .containsEntry("description", "The parcel arrived damaged.")
                .containsEntry("status", "open")
                .containsEntry("priority", null)
                .containsEntry("type", "incident")
                .containsEntry("requesterId", 20978392L)
                .containsEntry("assigneeId", null)
                .containsEntry("groupId", 98738L)
                .containsEntry("organizationId", null)
                .containsEntry("externalId", "case-4711")
                .containsEntry("tags", List.of("complaint", "order-4711"))
                .containsEntry("tagsJson", "[\"complaint\",\"order-4711\"]")
                .containsEntry("createdAt", "2026-12-05T08:00:00Z")
                .containsEntry("updatedAt", "2026-12-05T09:00:00Z")
                .containsEntry("customFieldsJson", "[{\"id\":360001234,\"value\":\"4711\"}]");
        WIREMOCK.verify(getRequestedFor(urlEqualTo(API + "/tickets/35436.json"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC)));
    }

    @Test
    void getTicketFailsLoudlyOnAnAnswerWithoutATicket() {
        WIREMOCK.stubFor(get(API + "/tickets/7.json").willReturn(okJson("{\"other\":1}")));

        assertThatThrownBy(() -> run(ZendeskAction.GET_TICKET, "ticketId", "7"))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("Zendesk answered ticket 7 without a 'ticket' object");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "7/../8", "7?x=1", "-7", "1234567890123456789", "7.5", "0x10"})
    void aTicketIdThatIsNotDigitsIsRefusedBeforeAnyRequest(String id) {
        assertThatThrownBy(() -> run(ZendeskAction.GET_TICKET, "ticketId", id))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("zendesk-get-ticket: parameter 'ticketId' is not a ticket id (1 to 18 digits)");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aMissingTicketIdIsRequired() {
        assertThatThrownBy(() -> run(ZendeskAction.GET_TICKET))
                .hasMessage("zendesk-get-ticket: parameter 'ticketId' is required");
    }

    // --- update ----------------------------------------------------------------------------------

    @Test
    void updateTicketSendsStatusAssigneeAndTheReplacingTags() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json")
                .willReturn(
                        okJson("{\"ticket\":{\"id\":7,\"status\":\"solved\",\"updated_at\":\"2026-12-05T10:00:00Z\"},"
                                + "\"audit\":{}}")));

        Map<String, Object> result = run(
                ZendeskAction.UPDATE_TICKET,
                "ticketId",
                "7",
                "subject",
                "New subject",
                "status",
                "Solved",
                "priority",
                "low",
                "type",
                "question",
                "assigneeId",
                1001,
                "groupId",
                "2002",
                "tags",
                "a, b",
                "customFields",
                Map.of("5", "x"));

        WIREMOCK.verify(putRequestedFor(urlEqualTo(API + "/tickets/7.json"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC))
                .withRequestBody(equalToJson("""
                        {"ticket":{"subject":"New subject","status":"solved","priority":"low","type":"question",
                          "assignee_id":1001,"group_id":2002,"tags":["a","b"],
                          "custom_fields":[{"id":5,"value":"x"}]}}
                        """, false, false)));
        assertThat(result)
                .containsEntry("ticketId", 7L)
                .containsEntry("updated", true)
                .containsEntry("status", "solved")
                .containsEntry("updatedAt", "2026-12-05T10:00:00Z");
    }

    @Test
    void updateTicketCanAddAndRemoveTagsWithoutReplacingThem() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json").willReturn(okJson("{\"ticket\":{\"id\":7}}")));

        run(ZendeskAction.UPDATE_TICKET, "ticketId", "7", "addTags", List.of("x"), "removeTags", "y");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(API + "/tickets/7.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"additional_tags\":[\"x\"],\"remove_tags\":[\"y\"]}}", false, false)));
    }

    @Test
    void updateTicketRefusesAnEmptyChangeAndConflictingTagFormsBeforeAnyRequest() {
        assertThatThrownBy(() -> run(ZendeskAction.UPDATE_TICKET, "ticketId", "7"))
                .hasMessageContaining("zendesk-update-ticket: no field to change");
        assertThatThrownBy(() -> run(ZendeskAction.UPDATE_TICKET, "ticketId", "7", "tags", "a", "addTags", "b"))
                .hasMessageContaining("'tags' replaces all tags and cannot be combined with 'addTags' or 'removeTags'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void updateTicketThatZendeskAppliedButAnsweredWithoutATicketDoesNotFailAndLeavesTheDetailsUnset() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json").willReturn(okJson("{}")));

        Map<String, Object> result = run(ZendeskAction.UPDATE_TICKET, "ticketId", "7", "status", "open");

        assertThat(result).containsEntry("updated", true).doesNotContainKeys("status", "updatedAt");
    }

    // --- comment ---------------------------------------------------------------------------------

    @Test
    void addCommentSendsAPublicCommentByDefaultAndReturnsTheCommentId() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json")
                .willReturn(okJson("{\"ticket\":{\"id\":7},\"audit\":{\"id\":1,\"created_at\":\"2026-12-05T08:00:00Z\","
                        + "\"events\":[{\"id\":5,\"type\":\"Notification\"},{\"id\":900,\"type\":\"Comment\","
                        + "\"public\":true}]}}")));

        Map<String, Object> result = run(ZendeskAction.ADD_COMMENT, "ticketId", 7, "comment", "Your solution is ready");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(API + "/tickets/7.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"comment\":{\"body\":\"Your solution is ready\",\"public\":true}}}",
                        false,
                        false)));
        assertThat(result)
                .containsEntry("ticketId", 7L)
                .containsEntry("commentId", 900L)
                .containsEntry("public", true)
                .containsEntry("createdAt", "2026-12-05T08:00:00Z");
    }

    @Test
    void addCommentCanBeInternalAndCarryAnAuthor() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json")
                .willReturn(
                        okJson("{\"ticket\":{\"id\":7},\"audit\":{\"events\":[{\"id\":901,\"type\":\"Comment\"}]}}")));

        Map<String, Object> result =
                run(ZendeskAction.ADD_COMMENT, "ticketId", "7", "comment", "Note", "public", false, "authorId", "55");

        WIREMOCK.verify(putRequestedFor(urlEqualTo(API + "/tickets/7.json"))
                .withRequestBody(equalToJson(
                        "{\"ticket\":{\"comment\":{\"body\":\"Note\",\"public\":false,\"author_id\":55}}}",
                        false,
                        false)));
        assertThat(result).containsEntry("public", false).containsEntry("commentId", 901L);
    }

    @Test
    void addCommentThatZendeskAcceptedButAnsweredWithoutACommentEventDoesNotFail() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json").willReturn(okJson("{\"ticket\":{\"id\":7},\"audit\":{}}")));

        Map<String, Object> result = run(ZendeskAction.ADD_COMMENT, "ticketId", "7", "comment", "Note");

        assertThat(result).doesNotContainKey("commentId").containsEntry("public", true);
    }

    @Test
    void addCommentRequiresTheText() {
        assertThatThrownBy(() -> run(ZendeskAction.ADD_COMMENT, "ticketId", "7", "comment", "  "))
                .hasMessage("zendesk-add-comment: parameter 'comment' is required");
    }

    // --- search ----------------------------------------------------------------------------------

    private static String results(int from, int to) {
        StringBuilder out = new StringBuilder();
        for (int i = from; i <= to; i++) {
            out.append(i > from ? "," : "")
                    .append("{\"id\":")
                    .append(i)
                    .append(",\"subject\":\"S")
                    .append(i)
                    .append("\",\"status\":\"open\",\"priority\":\"high\",\"assignee_id\":5,\"requester_id\":6,")
                    .append("\"updated_at\":\"2026-12-05T08:00:00Z\",\"result_type\":\"ticket\"}");
        }
        return out.toString();
    }

    private static void stubPage(int page, int perPage, int from, int to, long count, boolean next) {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .withQueryParam("per_page", equalTo(String.valueOf(perPage)))
                .willReturn(okJson("{\"results\":[" + results(from, to) + "],\"count\":" + count + ",\"next_page\":"
                        + (next ? "\"http://x/next\"" : "null") + "}")));
    }

    private static void verifyPage(int page, int perPage) {
        WIREMOCK.verify(
                1,
                getRequestedFor(urlPathEqualTo(API + "/search.json"))
                        .withQueryParam("page", equalTo(String.valueOf(page)))
                        .withQueryParam("per_page", equalTo(String.valueOf(perPage)))
                        .withQueryParam("query", equalTo("type:ticket status:open")));
    }

    @Test
    void searchTicketsRestrictsTheQueryToTicketsAndReturnsTheBriefTickets() {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[" + results(1, 2) + "],\"count\":2,\"next_page\":null}")));

        Map<String, Object> result = run(
                ZendeskAction.SEARCH_TICKETS,
                "query",
                "status:open tags:order-4711",
                "sortBy",
                "updated_at",
                "sortOrder",
                "DESC");

        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(API + "/search.json")));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(API + "/search.json"))
                .withQueryParam("query", equalTo("type:ticket status:open tags:order-4711"))
                .withQueryParam("per_page", equalTo("25"))
                .withQueryParam("page", equalTo("1"))
                .withQueryParam("sort_by", equalTo("updated_at"))
                .withQueryParam("sort_order", equalTo("desc"))
                .withHeader("Authorization", equalTo(TestInstances.BASIC)));
        assertThat(result)
                .containsEntry("count", 2)
                .containsEntry("total", 2L)
                .containsEntry("truncated", false)
                .containsEntry("ids", List.of(1L, 2L))
                .containsEntry("idsJson", "[1,2]");
        assertThat(result.get("tickets"))
                .asList()
                .hasSize(2)
                .first()
                .isEqualTo(Map.of(
                        "id",
                        1L,
                        "subject",
                        "S1",
                        "status",
                        "open",
                        "priority",
                        "high",
                        "assigneeId",
                        5L,
                        "requesterId",
                        6L,
                        "updatedAt",
                        "2026-12-05T08:00:00Z"));
        assertThat((String) result.get("ticketsJson")).startsWith("[{").contains("\"subject\":\"S2\"");
    }

    @Test
    void searchTicketsEncodesTheQueryAsAParameterSoItCannotAddParameters() {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[],\"count\":0,\"next_page\":null}")));

        Map<String, Object> result = run(ZendeskAction.SEARCH_TICKETS, "query", "a&per_page=1000#x y+z");

        WIREMOCK.verify(
                1,
                getRequestedFor(urlPathEqualTo(API + "/search.json"))
                        .withQueryParam("query", equalTo("type:ticket a&per_page=1000#x y+z"))
                        .withQueryParam("per_page", equalTo("25")));
        assertThat(result).containsEntry("count", 0).containsEntry("total", 0L).containsEntry("truncated", false);
    }

    @Test
    void searchTicketsBindsFilterValuesAsQuotedPhrases() {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[],\"count\":0,\"next_page\":null}")));
        Map<String, Object> filter = new java.util.LinkedHashMap<>();
        filter.put("tags", "complaint-c-1");
        filter.put("requester", "casey@example.test");
        filter.put("external_id", 4711);

        run(ZendeskAction.SEARCH_TICKETS, "query", "status<solved", "filter", filter);

        WIREMOCK.verify(
                1,
                getRequestedFor(urlPathEqualTo(API + "/search.json"))
                        .withQueryParam(
                                "query",
                                equalTo(
                                        "type:ticket status<solved tags:\"complaint-c-1\" requester:\"casey@example.test\""
                                                + " external_id:\"4711\"")));
    }

    @Test
    void aFilterAloneIsEnoughAndFilterMayBeJsonText() {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[],\"count\":0,\"next_page\":null}")));

        run(ZendeskAction.SEARCH_TICKETS, "filter", "{\"tags\":\"a b\"}");

        WIREMOCK.verify(
                1,
                getRequestedFor(urlPathEqualTo(API + "/search.json"))
                        .withQueryParam("query", equalTo("type:ticket tags:\"a b\"")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x\" type:user", "a\\\" OR b", "x\"", "back\\slash", "line\nbreak", "tab\there", "   "})
    void aHostileFilterValueIsRefusedBeforeAnyRequest(String value) {
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "filter", Map.of("tags", value)))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("zendesk-search-tickets: the value of filter 'tags' must not be blank and must not contain"
                        + " a quote, a backslash or a control character");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"type", "TYPE", "tags:x type", "a b", "", "-tags", "tags\"", "1st"})
    void aFilterFieldThatIsNotAPlainFieldNameOrIsTypeIsRefused(String field) {
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "filter", Map.of(field, "v")))
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("a key of 'filter' is not a usable search field name");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aFilterValueThatIsNotScalarIsRefused() {
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "filter", Map.of("tags", List.of("a"))))
                .hasMessage("zendesk-search-tickets: the value of filter 'tags' must be text, a number or a boolean");
    }

    @Test
    void searchTicketsPagesWithOnePerPageAndTrimsTheLastPage() {
        stubPage(1, 100, 1, 100, 400, true);
        stubPage(2, 100, 101, 200, 400, true);

        Map<String, Object> result = run(ZendeskAction.SEARCH_TICKETS, "query", "status:open", "maxResults", "150");

        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(API + "/search.json")));
        verifyPage(1, 100);
        verifyPage(2, 100);
        assertThat(result)
                .containsEntry("count", 150)
                .containsEntry("total", 400L)
                .containsEntry("truncated", true);
        assertThat(result.get("ids"))
                .asList()
                .hasSize(150)
                .doesNotHaveDuplicates()
                .startsWith(1L, 2L)
                .endsWith(149L, 150L);
        assertThat((String) result.get("ticketsJson")).contains("\"id\":150,").doesNotContain("\"id\":151,");
    }

    @Test
    void searchTicketsWithAMaxResultsThatIsNotAMultipleOfThePageSizeReturnsDistinctOrderedIds() {
        stubPage(1, 100, 1, 100, 900, true);
        stubPage(2, 100, 101, 200, 900, true);
        stubPage(3, 100, 201, 300, 900, true);

        Map<String, Object> result = run(ZendeskAction.SEARCH_TICKETS, "query", "status:open", "maxResults", 250);

        WIREMOCK.verify(3, getRequestedFor(urlPathEqualTo(API + "/search.json")));
        verifyPage(3, 100);
        List<Long> expected =
                java.util.stream.LongStream.rangeClosed(1, 250).boxed().toList();
        assertThat(result.get("ids")).isEqualTo(expected);
        assertThat(result).containsEntry("count", 250).containsEntry("truncated", true);
    }

    @Test
    void searchTicketsBelowThePageSizeAsksForExactlyThatManyOnOnePage() {
        stubPage(1, 40, 1, 40, 500, true);

        Map<String, Object> result = run(ZendeskAction.SEARCH_TICKETS, "query", "status:open", "maxResults", 40);

        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo(API + "/search.json")));
        verifyPage(1, 40);
        assertThat(result).containsEntry("count", 40).containsEntry("truncated", true);
    }

    @Test
    void searchTicketsStopsWhenTheLastPageIsReached() {
        stubPage(1, 100, 1, 100, 130, true);
        stubPage(2, 100, 101, 130, 130, false);

        Map<String, Object> result = run(ZendeskAction.SEARCH_TICKETS, "query", "status:open", "maxResults", 1000);

        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(API + "/search.json")));
        assertThat(result).containsEntry("count", 130).containsEntry("truncated", false);
    }

    @Test
    void searchTicketsBoundsMaxResultsAtTheBoundaries() {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[],\"count\":0,\"next_page\":null}")));

        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "maxResults", 0))
                .hasMessage("zendesk-search-tickets: parameter 'maxResults' must be between 1 and 1000, was 0");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "maxResults", -5))
                .hasMessageContaining("was -5");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "maxResults", 1001))
                .hasMessageContaining("was 1001");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "maxResults", "many"))
                .hasMessageContaining("must be a whole number");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();

        run(ZendeskAction.SEARCH_TICKETS, "query", "x", "maxResults", 1);
        run(ZendeskAction.SEARCH_TICKETS, "query", "x", "maxResults", 1000);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(API + "/search.json")).withQueryParam("per_page", equalTo("1")));
        WIREMOCK.verify(
                getRequestedFor(urlPathEqualTo(API + "/search.json")).withQueryParam("per_page", equalTo("100")));
    }

    @Test
    void searchTicketsRefusesBadSortParametersAndAMissingQuery() {
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "sortBy", "subject"))
                .hasMessageContaining(
                        "parameter 'sortBy' must be one of [created_at, priority, status, ticket_type, updated_at]");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "sortOrder", "asc"))
                .hasMessage("zendesk-search-tickets: parameter 'sortOrder' needs 'sortBy'");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x", "sortBy", "status", "sortOrder", "up"))
                .hasMessageContaining("parameter 'sortOrder' must be one of [asc, desc]");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS))
                .hasMessage("zendesk-search-tickets: give 'query', 'filter' or both");
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", " "))
                .hasMessage("zendesk-search-tickets: give 'query', 'filter' or both");
    }

    @Test
    void searchTicketsFailsLoudlyOnAnAnswerWithoutResultsOrCountOrWithEntriesThatAreNotTickets() {
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json")).willReturn(okJson("{\"count\":1}")));
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x"))
                .hasMessage("Zendesk answered the search without a 'results' list");

        WIREMOCK.resetAll();
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json")).willReturn(okJson("{\"results\":[]}")));
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x"))
                .hasMessage("Zendesk answered the search without a 'count'");

        WIREMOCK.resetAll();
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[{\"id\":5,\"result_type\":\"ticket\"},{\"id\":6,"
                        + "\"result_type\":\"user\",\"name\":\"Casey\"}],\"count\":2}")));
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "type:user"))
                .hasMessage("Zendesk answered the search with an entry that is not a ticket (result_type)");

        WIREMOCK.resetAll();
        WIREMOCK.stubFor(get(urlPathEqualTo(API + "/search.json"))
                .willReturn(okJson("{\"results\":[{\"subject\":\"no id\",\"result_type\":\"ticket\"}],\"count\":1}")));
        assertThatThrownBy(() -> run(ZendeskAction.SEARCH_TICKETS, "query", "x"))
                .hasMessage("Zendesk answered a ticket without a numeric 'id'");
    }

    // --- ERR-9: a confirmed change never fails the job ------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>proxy</html>", "[1,2]", "not json"})
    void aConfirmedCreateWithAnEmptyOrNonJsonAnswerCompletesWithoutResult(String body) {
        WIREMOCK.stubFor(post(API + "/tickets.json")
                .willReturn(aResponse().withStatus(201).withBody(body)));

        Map<String, Object> result = run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C");

        assertThat(result).isEmpty();
        WIREMOCK.verify(1, postRequestedFor(urlEqualTo(API + "/tickets.json")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>proxy</html>", "[1,2]", "not json"})
    void aConfirmedUpdateWithAnEmptyOrNonJsonAnswerCompletesWithOnlyTheKnownResult(String body) {
        WIREMOCK.stubFor(put(API + "/tickets/7.json")
                .willReturn(aResponse().withStatus(200).withBody(body)));

        Map<String, Object> result = run(ZendeskAction.UPDATE_TICKET, "ticketId", "7", "status", "open");

        assertThat(result).containsOnlyKeys("ticketId", "updated");
        WIREMOCK.verify(1, putRequestedFor(urlEqualTo(API + "/tickets/7.json")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>proxy</html>", "[1,2]", "not json"})
    void aConfirmedCommentWithAnEmptyOrNonJsonAnswerCompletesWithOnlyTheKnownResult(String body) {
        WIREMOCK.stubFor(put(API + "/tickets/7.json")
                .willReturn(aResponse().withStatus(200).withBody(body)));

        Map<String, Object> result = run(ZendeskAction.ADD_COMMENT, "ticketId", "7", "comment", "C");

        assertThat(result).containsOnlyKeys("ticketId", "public");
        WIREMOCK.verify(1, putRequestedFor(urlEqualTo(API + "/tickets/7.json")));
    }

    @Test
    void membersTheAnswerLacksAreLeftUnsetNotSetToNull() {
        WIREMOCK.stubFor(put(API + "/tickets/7.json")
                .willReturn(
                        okJson("{\"ticket\":{\"id\":7},\"audit\":{\"events\":[{\"id\":3,\"type\":\"Comment\"}]}}")));

        assertThat(run(ZendeskAction.UPDATE_TICKET, "ticketId", "7", "status", "open"))
                .containsOnlyKeys("ticketId", "updated");
        assertThat(run(ZendeskAction.ADD_COMMENT, "ticketId", "7", "comment", "C"))
                .containsOnlyKeys("ticketId", "public", "commentId");

        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(API + "/tickets.json")
                .willReturn(okJson("{\"ticket\":{\"id\":9}}").withStatus(201)));
        assertThat(run(ZendeskAction.CREATE_TICKET, "subject", "S", "comment", "C"))
                .containsOnlyKeys("ticketId", "ticketUrl");
    }

    // --- parameters in general -------------------------------------------------------------------

    @Test
    void aConnectorRefusesUnknownParametersAndCredentialsAsCallInput() {
        assertThatThrownBy(() -> run(ZendeskAction.GET_TICKET, "ticketId", "7", "subjct", "x"))
                .hasMessageContaining("zendesk-get-ticket: unknown parameter 'subjct'; known parameters: [");
        for (String name :
                new String[] {"apiToken", "API-TOKEN", "email", "oauthAccessToken", "baseUrl", "subdomain"}) {
            assertThatThrownBy(() -> run(ZendeskAction.GET_TICKET, "ticketId", "7", name, "x"))
                    .hasMessageContaining("parameter '" + name + "' is not accepted: credentials and endpoints are"
                            + " configuration");
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aDelegateStyleCallIgnoresUnknownVariablesButStillRefusesCredentialNames() {
        WIREMOCK.stubFor(get(API + "/tickets/7.json").willReturn(okJson("{\"ticket\":{\"id\":7}}")));

        Map<String, Object> result =
                ZendeskAction.GET_TICKET.execute(registry, params("ticketId", "7", "someProcessVariable", "x"), false);

        assertThat(result).containsEntry("ticketId", 7L);
        assertThatThrownBy(() ->
                        ZendeskAction.GET_TICKET.execute(registry, params("ticketId", "7", "password", "x"), false))
                .hasMessageContaining("parameter 'password' is not accepted");
    }

    @Test
    void anInstanceParameterThatIsNotConfiguredFailsAndListsTheConfiguredOnes() {
        assertThatThrownBy(() -> run(ZendeskAction.GET_TICKET, "ticketId", "7", "instance", "nope"))
                .isInstanceOf(ZendeskException.class)
                .hasMessage("Unknown Zendesk instance 'nope'; configured: [token, oauth, limited]");
    }
}
