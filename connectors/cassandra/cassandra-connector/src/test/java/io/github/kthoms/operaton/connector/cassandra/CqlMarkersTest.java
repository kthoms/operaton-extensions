/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.cassandra.internal.CqlMarkers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CqlMarkersTest {

    @Test
    void findsNamedMarkersInOrderOfAppearanceOnce() {
        CqlMarkers.Markers markers =
                CqlMarkers.scan("INSERT INTO t (a, b, c) VALUES (:a, :customerId, :a) USING TTL :ttl");

        assertThat(markers.positional()).isFalse();
        assertThat(markers.named()).containsExactly("a", "customerId", "ttl");
    }

    @Test
    void findsQuotedNamedMarkersWithTheirQuotes() {
        assertThat(CqlMarkers.scan("SELECT * FROM t WHERE a = :\"Mixed Case\"").named())
                .containsExactly("\"Mixed Case\"");
    }

    @Test
    void findsPositionalMarkers() {
        CqlMarkers.Markers markers = CqlMarkers.scan("SELECT * FROM t WHERE a = ? AND b = ?");

        assertThat(markers.positional()).isTrue();
        assertThat(markers.named()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            SELECT 'what? :not a marker' FROM t                | string literal
            SELECT 'it''s ? :still literal' FROM t             | escaped quote in a literal
            SELECT "col?umn:name" FROM t                       | quoted identifier
            SELECT $$ ? :x $$ FROM t                           | dollar quoted literal
            SELECT a FROM t -- ? :x                            | line comment
            SELECT a FROM t // ? :x                            | slash comment
            SELECT a /* ? :x */ FROM t                         | block comment
            INSERT INTO t (m) VALUES ({'a': 1, 'b': 2})        | map literal with a space after the colon
            CREATE TABLE t (id int PRIMARY KEY)                | no marker at all
            """)
    void ignoresWhatIsNoMarker(String cql, String why) {
        CqlMarkers.Markers markers = CqlMarkers.scan(cql);

        assertThat(markers.positional()).as(why).isFalse();
        assertThat(markers.named()).as(why).isEmpty();
    }

    @Test
    void markersAfterAnUnterminatedLiteralAreNotSeen() {
        assertThat(CqlMarkers.scan("SELECT 'open :x").named()).isEmpty();
    }
}
