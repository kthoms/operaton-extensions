/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import static io.github.kthoms.operaton.connector.airtable.Fixture.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Type checks, list and map coercion and the refused credential-like names of the call parameters. */
class ParamsTest {

    private static Params of(Object... keysAndValues) {
        return new Params(params(keysAndValues), "airtable test");
    }

    @Test
    void textIsTrimmedAndBlankIsAbsent() {
        Params params = of("a", "  x  ", "b", "   ", "n", 42);

        assertThat(params.string("a")).isEqualTo("x");
        assertThat(params.string("b")).isNull();
        assertThat(params.string("missing")).isNull();
        assertThat(params.string("n")).isEqualTo("42");
        assertThatThrownBy(() -> params.required("b")).hasMessage("airtable test: parameter 'b' is required");
    }

    @Test
    void textRefusesMapsListsAndBytesWithoutTheValue() {
        assertThatThrownBy(() -> of("a", Map.of("secret", "MARKER")).string("a"))
                .hasMessageContaining("parameter 'a' must be text")
                .hasMessageNotContaining("MARKER");
        assertThatThrownBy(() -> of("a", List.of("MARKER")).string("a")).hasMessageContaining("must be text");
        assertThatThrownBy(() -> of("a", new byte[] {1}).string("a")).hasMessageContaining("must be text");
    }

    @Test
    void integersAcceptNumbersAndDigitsWithinBounds() {
        assertThat(of("n", 5).integer("n", 1, 1, 10)).isEqualTo(5);
        assertThat(of("n", 5L).integer("n", 1, 1, 10)).isEqualTo(5);
        assertThat(of("n", new BigDecimal("1e1")).integer("n", 1, 1, 10)).isEqualTo(10);
        assertThat(of("n", " 7 ").integer("n", 1, 1, 10)).isEqualTo(7);
        assertThat(of("n", " ").integer("n", 3, 1, 10)).isEqualTo(3);
        assertThat(of().integer("n", 3, 1, 10)).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.5", "ten", "1e1", "0x5"})
    void integersRefuseNonWholeText(String value) {
        assertThatThrownBy(() -> of("n", value).integer("n", 1, 1, 10))
                .hasMessage("airtable test: parameter 'n' must be a whole number");
    }

    @Test
    void integersRefuseFractionsBooleansAndOutOfRangeValues() {
        assertThatThrownBy(() -> of("n", 2.5d).integer("n", 1, 1, 10)).hasMessageContaining("whole number");
        assertThatThrownBy(() -> of("n", true).integer("n", 1, 1, 10)).hasMessageContaining("whole number");
        assertThatThrownBy(() -> of("n", 0).integer("n", 1, 1, 10)).hasMessageContaining("between 1 and 10");
        assertThatThrownBy(() -> of("n", "11").integer("n", 1, 1, 10)).hasMessageContaining("between 1 and 10");
        // 4294967301 is 5 as a truncated int: it is out of range, not "not a whole number"
        assertThatThrownBy(() -> of("n", 4_294_967_301L).integer("n", 1, 1, 10))
                .hasMessageContaining("between 1 and 10");
        assertThatThrownBy(() -> of("n", Double.NaN).integer("n", 1, 1, 10)).hasMessageContaining("whole number");
    }

    @Test
    void mapsComeAsMapsOrJsonObjectText() {
        assertThat(of("m", Map.of("Name", "Ada")).map("m")).isEqualTo(Map.of("Name", "Ada"));
        assertThat(of("m", "{\"Name\":\"Ada\",\"Amount\":1.10}").map("m"))
                .containsEntry("Name", "Ada")
                .containsEntry("Amount", new BigDecimal("1.10"));
        assertThat(of("m", " ").map("m")).isNull();
        assertThat(of().map("m")).isNull();
    }

    @Test
    void mapsRefuseOtherShapesWithoutEchoingTheText() {
        assertThatThrownBy(() -> of("m", "[\"MARKER\"]").map("m"))
                .hasMessage("airtable test: parameter 'm' must be a map or a JSON object text");
        assertThatThrownBy(() -> of("m", "{\"a\": MARKER}").map("m"))
                .hasMessage("airtable test: parameter 'm' must be a map or a JSON object text");
        assertThatThrownBy(() -> of("m", List.of(1)).map("m")).hasMessageContaining("was ");
        assertThatThrownBy(() -> of("m", Map.of(1, "x")).map("m")).hasMessageContaining("text keys");
    }

    @Test
    void listsComeAsListsJsonArraysOrCommaSeparatedText() {
        assertThat(of("l", List.of(" Id ", "Name", "")).strings("l")).containsExactly("Id", "Name");
        assertThat(of("l", "[\"Id\", \"Name\"]").strings("l")).containsExactly("Id", "Name");
        assertThat(of("l", "Id, Name,,Email").strings("l")).containsExactly("Id", "Name", "Email");
        assertThat(of("l", 7).strings("l")).containsExactly("7");
        assertThat(of().strings("l")).isEmpty();
    }

    @Test
    void listsRefuseNestedOrMalformedEntries() {
        assertThatThrownBy(() -> of("l", "[\"Id\",").strings("l")).hasMessageContaining("not a valid JSON array");
        assertThatThrownBy(() -> of("l", "[[\"Id\"]]").strings("l")).hasMessageContaining("only text entries");
        assertThatThrownBy(() -> of("l", java.util.Arrays.asList("Id", null)).strings("l"))
                .hasMessageContaining("only text entries");
        assertThatThrownBy(() -> of("l", Map.of("a", 1)).strings("l")).hasMessageContaining("must be a list");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "token",
                "access_token",
                "AccessToken",
                "client_secret",
                "ClientSecret",
                "privateKey",
                "password",
                "url",
                "baseUrl",
                "baseId",
                "base_id",
                "personal_access_token",
                "headers",
                "Authorization"
            })
    void credentialAndEndpointNamesAreRefusedEvenWhenKnown(String name) {
        Params params = of(name, "MARKER-value");

        assertThatThrownBy(() -> params.requireKnown(Set.of(name)))
                .hasMessageContaining("parameter '" + name + "' is not accepted")
                .hasMessageContaining("configuration")
                .hasMessageNotContaining("MARKER");
    }

    @Test
    void flagsAcceptBooleansAndTrueOrFalseTextAndAbsentIsFalse() {
        assertThat(of("typecast", true).flag("typecast")).isTrue();
        assertThat(of("typecast", " TRUE ").flag("typecast")).isTrue();
        assertThat(of("typecast", "false").flag("typecast")).isFalse();
        assertThat(of("typecast", " ").flag("typecast")).isFalse();
        assertThat(of("other", "x").flag("typecast")).isFalse();
        assertThatThrownBy(() -> of("typecast", "yes").flag("typecast"))
                .hasMessage("airtable test: parameter 'typecast' must be true or false");
        assertThatThrownBy(() -> of("typecast", java.util.List.of(true)).flag("typecast"))
                .hasMessage("airtable test: parameter 'typecast' must be true or false");
    }

    @Test
    void unknownNamesAreRefusedWithTheKnownOnes() {
        assertThatThrownBy(() -> of("objecttype", "contacts").requireKnown(Set.of("objectType", "operation")))
                .hasMessage("airtable test: unknown parameter 'objecttype'; known parameters: [objectType, operation]");
        of("objectType", "contacts").requireKnown(Set.of("objectType"));
    }
}
