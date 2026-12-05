/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A success without the data the operation promises (empty body, no id) is an error, never a null result. */
class GraphEmptyBodyTest {

    private GraphAccountRegistry registry;

    @BeforeEach
    void setUp() {
        GraphStub.reset();
        registry = new GraphAccountRegistry(Map.of("app", GraphStub.app(), "user", GraphStub.delegated()), "app");
    }

    private Map<String, Object> run(GraphAction action, Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return action.execute(registry, parameters);
    }

    private record Create(GraphAction action, MappingBuilder stub, Object[] params) {}

    private Create[] creates() {
        return new Create[] {
            new Create(
                    GraphAction.DRIVE_UPLOAD,
                    put(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root:/a.txt:/content")),
                    new Object[] {"path", "a.txt", "content", "x"}),
            new Create(
                    GraphAction.TEAMS_POST_MESSAGE,
                    post(urlPathEqualTo("/v1.0/teams/t/channels/c/messages")),
                    new Object[] {"account", "user", "teamId", "t", "channelId", "c", "content", "hi"}),
            new Create(GraphAction.PLANNER_CREATE_TASK, post(urlPathEqualTo("/v1.0/planner/tasks")), new Object[] {
                "planId", "p", "title", "t"
            }),
            new Create(
                    GraphAction.TODO_CREATE_TASK,
                    post(urlPathEqualTo("/v1.0/users/robot@contoso.com/todo/lists/l/tasks")),
                    new Object[] {"account", "user", "listId", "l", "title", "t"}),
        };
    }

    @Test
    void anEmptyBodyOfACreateOrUploadIsAnError() {
        for (Create create : creates()) {
            GraphStub.reset();
            GraphStub.SERVER.stubFor(create.stub().willReturn(aResponse().withStatus(201)));
            assertThatThrownBy(() -> run(create.action(), create.params()))
                    .as(create.action().id())
                    .isInstanceOf(GraphException.class)
                    .hasMessageContaining(create.action().id())
                    .hasMessageContaining("Graph answered HTTP 201 without a body");
        }
    }

    @Test
    void aBodyWithoutAnIdOfACreateOrUploadIsAnError() {
        for (Create create : creates()) {
            GraphStub.reset();
            GraphStub.SERVER.stubFor(
                    create.stub().willReturn(aResponse().withStatus(201).withBody("{}")));
            assertThatThrownBy(() -> run(create.action(), create.params()))
                    .as(create.action().id())
                    .isInstanceOf(GraphException.class)
                    .hasMessageContaining(create.action().id())
                    .hasMessageContaining("has no 'id'");
        }
    }

    @Test
    void aDownloadWithoutMetadataBodyNamesTheMetadata() {
        GraphStub.SERVER.stubFor(get(urlPathEqualTo("/v1.0/drives/d1/items/i1")).willReturn(aResponse()));
        assertThatThrownBy(() -> run(GraphAction.DRIVE_DOWNLOAD, "driveId", "d1", "itemId", "i1"))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining(
                        "msgraph-drive-download: the item metadata: Graph answered HTTP 200 without a body");
        GraphStub.SERVER.verify(0, getRequestedFor(urlPathEqualTo("/v1.0/drives/d1/items/i1/content")));
    }

    @Test
    void aListPageWithoutBodyIsAnErrorNotAnEmptyList() {
        GraphStub.SERVER.stubFor(
                get(urlPathEqualTo("/v1.0/drives/b!defaultDrive/root/children")).willReturn(aResponse()));
        assertThatThrownBy(() -> run(GraphAction.DRIVE_LIST))
                .isInstanceOf(GraphException.class)
                .hasMessageContaining("a page of the folder listing: Graph answered HTTP 200 without a body");
    }

    @Test
    void sendMailStillAcceptsTheDocumented202WithoutABody() {
        GraphStub.SERVER.stubFor(post(urlPathEqualTo("/v1.0/users/robot@contoso.com/sendMail"))
                .willReturn(aResponse().withStatus(202)));
        assertThat(run(GraphAction.MAIL_SEND, "to", "a@contoso.com", "subject", "s", "body", "b"))
                .containsEntry("accepted", true);
    }
}
