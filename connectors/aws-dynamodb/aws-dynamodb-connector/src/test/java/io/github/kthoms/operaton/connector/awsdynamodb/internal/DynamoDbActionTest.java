/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DynamoDbActionTest {

    @ParameterizedTest
    @EnumSource(DynamoDbAction.class)
    void everyActionIsFoundByItsIdAndAcceptsTableAndConnection(DynamoDbAction action) {
        assertThat(DynamoDbAction.byId(action.id())).isSameAs(action);
        assertThat(action.id()).startsWith("aws-dynamodb-");
        assertThat(action.parameterNames()).contains("connection", "table");
    }

    @Test
    void onlyPutUpdateAndDeleteChangeDynamoDb() {
        assertThat(List.of(DynamoDbAction.values()).stream().filter(DynamoDbAction::changesDynamoDb))
                .containsExactly(DynamoDbAction.PUT, DynamoDbAction.UPDATE, DynamoDbAction.DELETE);
    }

    @Test
    void anUnknownIdFails() {
        assertThatThrownBy(() -> DynamoDbAction.byId("aws-dynamodb-scan"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown DynamoDB connector id 'aws-dynamodb-scan'");
    }

    @Test
    void paramsRejectUnknownNamesAndMalformedValues() {
        Set<String> allowed = Set.of("key", "flag", "count", "names");

        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("bogus", 1), allowed))
                .hasMessage("op: unknown parameter 'bogus'; accepted: [count, flag, key, names]");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("flag", "maybe"), allowed).bool("flag", false))
                .hasMessageContaining("parameter 'flag' must be a boolean, was 'maybe'");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("count", "x"), allowed).intValue("count"))
                .hasMessageContaining("parameter 'count' must be a whole number");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("count", 1.5), allowed).intValue("count"))
                .hasMessageContaining("parameter 'count' must be a whole number");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("key", 5), allowed).map("key"))
                .hasMessageContaining("parameter 'key' must be a map or the JSON text of an object, was 'a Integer'");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("key", "[1]"), allowed).map("key"))
                .hasMessageContaining("must be a map or the JSON text of an object");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("names", Map.of("#a", 1)), allowed).stringMap("names"))
                .hasMessageContaining("must map names to text, but '#a' is Integer");
        assertThatThrownBy(() -> new DynamoDbParams("op", Map.of("key", "{}"), allowed).requiredMap("key"))
                .hasMessageContaining("parameter 'key' is required and must not be empty");
    }

    @Test
    void paramsReadValuesInTheirAcceptedForms() {
        Set<String> allowed = Set.of("key", "flag", "count", "names");
        DynamoDbParams p = new DynamoDbParams(
                "op",
                Map.of(
                        "key",
                        "{\"id\":\"a\",\"n\":2}",
                        "flag",
                        " TRUE ",
                        "count",
                        "7",
                        "names",
                        Map.of("#s", "status")),
                allowed);

        assertThat(p.requiredMap("key")).hasSize(2).containsEntry("id", "a");
        assertThat(p.bool("flag", false)).isTrue();
        assertThat(p.intValue("count")).isEqualTo(7);
        assertThat(p.stringMap("names")).isEqualTo(Map.of("#s", "status"));
        assertThat(p.bool("absent", true)).isTrue();
        assertThat(p.string("absent")).isNull();
    }
}
