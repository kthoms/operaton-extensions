/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.odata.Fixture.ROOT_PATH;
import static io.github.kthoms.operaton.connector.odata.Fixture.json;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The exact edge of the {@code string-variable-limit} on a real embedded engine: a result text of
 * exactly the limit is a string variable, one character more a JSON object value. Default limit 2000
 * (service {@code erp}) and the maximum 4000 (service {@code wide}).
 */
class StringLimitBoundaryTest extends AbstractEngineTest {

    /** {@code [{"Id":"C","Notes":"<n x>"}]} is 23 + n characters long. */
    private static String entitiesJsonOfLength(int length) {
        return "[{\"Id\":\"C\",\"Notes\":\"" + "x".repeat(length - 23) + "\"}]";
    }

    private static void stub(int length) {
        WIREMOCK.stubFor(get(urlPathEqualTo(ROOT_PATH + "/Customers"))
                .willReturn(json(200, "{\"value\":" + entitiesJsonOfLength(length) + "}")));
    }

    private ProcessInstance run(String process, int length) {
        deploy("odata-long");
        stub(length);
        return start(process, Map.of());
    }

    private TypedValue stored(ProcessInstance instance) {
        return engine.getRuntimeService().getVariableTyped(instance.getId(), "customersEntitiesJson");
    }

    @Test
    void theDefaultLimitOf2000KeepsExactly2000CharactersAStringAndStores2001AsAJsonObjectValue() {
        TypedValue atLimit = stored(run("odata-long-delegate", 2000));
        assertThat(atLimit).isNotInstanceOf(ObjectValue.class);
        assertThat(atLimit.getType().getName()).isEqualTo("string");
        assertThat(atLimit.getValue()).isEqualTo(entitiesJsonOfLength(2000));

        TypedValue over = stored(run("odata-long-delegate", 2001));
        assertThat(over).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) over).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(over.getValue()).isEqualTo(entitiesJsonOfLength(2001));
    }

    @Test
    void theMaximumLimitOf4000KeepsExactly4000CharactersAStringAndStores4001AsAJsonObjectValue() {
        TypedValue atLimit = stored(run("odata-long-delegate-wide", 4000));
        assertThat(atLimit).isNotInstanceOf(ObjectValue.class);
        assertThat(atLimit.getType().getName()).isEqualTo("string");
        assertThat(atLimit.getValue()).isEqualTo(entitiesJsonOfLength(4000));

        TypedValue over = stored(run("odata-long-delegate-wide", 4001));
        assertThat(over).isInstanceOf(ObjectValue.class);
        assertThat(over.getValue()).isEqualTo(entitiesJsonOfLength(4001));
    }
}
