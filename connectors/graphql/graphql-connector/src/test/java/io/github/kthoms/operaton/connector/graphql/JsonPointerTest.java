/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** JSON Pointer (RFC 6901): the examples of section 5, and the failures that must be loud. */
class JsonPointerTest {

    private static final Object DOCUMENT =
            Json.read("{\"foo\":[\"bar\",\"baz\"],\"\":0,\"a/b\":1,\"c%d\":2,\"e^f\":3,\"g|h\":4,\"i\\\\j\":5,"
                    + "\"k\\\"l\":6,\" \":7,\"m~n\":8,\"nothing\":null}");

    private static Object resolve(String pointer) {
        return JsonPointer.parse(pointer, "test").resolve(DOCUMENT, "test");
    }

    @Test
    void theEmptyPointerIsTheWholeDocument() {
        assertThat(resolve("")).isSameAs(DOCUMENT);
    }

    @Test
    void rfc6901Section5Examples() {
        assertThat(resolve("/foo")).isEqualTo(List.of("bar", "baz"));
        assertThat(resolve("/foo/0")).isEqualTo("bar");
        assertThat(resolve("/foo/1")).isEqualTo("baz");
        assertThat(resolve("/")).isEqualTo(0L);
        assertThat(resolve("/a~1b")).isEqualTo(1L);
        assertThat(resolve("/c%d")).isEqualTo(2L);
        assertThat(resolve("/e^f")).isEqualTo(3L);
        assertThat(resolve("/g|h")).isEqualTo(4L);
        assertThat(resolve("/i\\j")).isEqualTo(5L);
        assertThat(resolve("/k\"l")).isEqualTo(6L);
        assertThat(resolve("/ ")).isEqualTo(7L);
        assertThat(resolve("/m~0n")).isEqualTo(8L);
    }

    @Test
    void aMemberWithTheValueNullIsNullNotAnError() {
        assertThat(resolve("/nothing")).isNull();
    }

    @Test
    void tildeEscapesAreDecodedInTheRightOrder() {
        // ~01 is ~ followed by 1, not /
        Object document = Json.read("{\"~1\":\"tilde-one\",\"/\":\"slash\"}");
        assertThat(JsonPointer.parse("/~01", "test").resolve(document, "test")).isEqualTo("tilde-one");
        assertThat(JsonPointer.parse("/~1", "test").resolve(document, "test")).isEqualTo("slash");
    }

    @ParameterizedTest
    @ValueSource(strings = {"foo", "foo/bar", "/a~2", "/a~", "/~", "#/foo"})
    void aTextThatIsNoPointerIsRefused(String pointer) {
        assertThatThrownBy(() -> JsonPointer.parse(pointer, "graphql: 'resultPointer'"))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("graphql: 'resultPointer'")
                .hasMessageContaining("not a JSON pointer");
    }

    @ParameterizedTest
    @CsvSource({
        "/missing, no such member",
        "/foo/2, array index out of range",
        "/foo/01, not an array index",
        "/foo/-, not an array index",
        "/foo/x, not an array index",
        "/foo/0/deeper, neither an object nor an array",
        "/nothing/deeper, neither an object nor an array"
    })
    void aPointerThatDoesNotResolveIsAnErrorNamingThePointer(String pointer, String reason) {
        assertThatThrownBy(() -> resolve(pointer))
                .isInstanceOf(GraphqlException.class)
                .hasMessageContaining("'" + pointer + "'")
                .hasMessageContaining(reason);
    }

    @Test
    void aFailureNeverQuotesAValueOfTheDocument() {
        Object document = Map.of("secret", "TOP-SECRET-VALUE");
        assertThatThrownBy(() -> JsonPointer.parse("/secret/x", "test").resolve(document, "test"))
                .hasMessageNotContaining("TOP-SECRET-VALUE");
    }
}
