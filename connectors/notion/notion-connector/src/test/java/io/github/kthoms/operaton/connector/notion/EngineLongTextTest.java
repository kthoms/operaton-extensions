/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.notion.Fixture.DATABASE;
import static io.github.kthoms.operaton.connector.notion.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;

/**
 * A query result whose JSON is longer than the string-variable-limit (default 2000, the NVARCHAR2(2000) of
 * Oracle; at most 4000) of a string variable, stored and read back from the database of an embedded engine
 * with Spin JSON, through the delegate. A user task after the query makes the engine flush the variables
 * before the test reads them.
 */
class EngineLongTextTest extends AbstractEngineTest {

    private static final int PAGES = 20;

    @BeforeEach
    void deployAndStub() {
        deploy("notion-long");
        String[] pages = new String[PAGES];
        for (int i = 0; i < PAGES; i++) {
            pages[i] = Fixture.page(String.format("%08x-0000-4000-8000-000000000000", i), "Task " + i, "Open", i);
        }
        WIREMOCK.stubFor(post(urlPathEqualTo("/v1/databases/" + DATABASE + "/query"))
                .willReturn(json(200, Fixture.list(false, null, pages))));
    }

    private String expected() {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < PAGES; i++) {
            json.append(i > 0 ? "," : "")
                    .append(Fixture.page(String.format("%08x-0000-4000-8000-000000000000", i), "Task " + i, "Open", i));
        }
        return json.append("]").toString();
    }

    @Test
    void aResultOverTheLimitIsStoredAsAJsonObjectValueAndReadsBackAsTheSameString() {
        ProcessInstance instance = start("notion-long", Map.of("ws", "team"));

        ObjectValue value = engine.getRuntimeService().getVariableTyped(instance.getId(), "qResultsJson");
        assertThat(value.getSerializationDataFormat()).isEqualTo("application/json");
        // the stub answer is compact JSON, so the client's compact re-serialisation equals it
        assertThat(value.getValue()).isEqualTo(expected());
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "qResultCount"))
                .isEqualTo(PAGES);
    }

    @Test
    void aWorkspaceWithTheLimitRaisedTo4000StillStoresWhatFitsAsAPlainString() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/v1/databases/" + DATABASE + "/query"))
                .willReturn(json(200, Fixture.list(false, null, Fixture.page(Fixture.PAGE, "One", "Open", 1)))));

        ProcessInstance instance = start("notion-long", Map.of("ws", "wide"));

        Object value = engine.getRuntimeService().getVariable(instance.getId(), "qResultsJson");
        assertThat(value).isInstanceOf(String.class);
        assertThat((String) value).contains("\"Name\"");
    }
}
