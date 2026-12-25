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
            INSERT INTO t (m) VALUES ({'a':true, 'b':FALSE})   | boolean constants after a colon
            INSERT INTO t (m) VALUES ({'a':null})              | null after a colon
            INSERT INTO t (m) VALUES ({'a':NaN, 'b':Infinity}) | floating point constants after a colon
            CREATE TABLE t (id int PRIMARY KEY)                | no marker at all
            """)
    void ignoresWhatIsNoMarker(String cql, String why) {
        CqlMarkers.Markers markers = CqlMarkers.scan(cql);

        assertThat(markers.positional()).as(why).isFalse();
        assertThat(markers.named()).as(why).isEmpty();
    }

    @Test
    void splitsStatementsAtSemicolonsOutsideLiteralsAndComments() {
        assertThat(CqlMarkers.split("""
                INSERT INTO a (x) VALUES ('1;2');  -- first; one
                INSERT INTO "b;c" (x) VALUES ($$;$$) /* ; */ ;
                DELETE FROM d WHERE x = :x;
                """))
                .containsExactly(
                        "INSERT INTO a (x) VALUES ('1;2')",
                        "-- first; one\nINSERT INTO \"b;c\" (x) VALUES ($$;$$) /* ; */",
                        "DELETE FROM d WHERE x = :x");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            INSERT INTO t (a) VALUES (1) IF NOT EXISTS         | true
            update t set v = 2 where k = 1 if v = 1            | true
            DELETE FROM t WHERE k = 1 IF EXISTS                | true
            INSERT INTO t (a) VALUES (1)                       | false
            INSERT INTO t (a) VALUES ('IF NOT EXISTS')         | false
            INSERT INTO t ("if", b) VALUES (1, 2)              | false
            INSERT INTO t (a) VALUES (:if)                     | false
            INSERT INTO t (a) VALUES (1) -- IF NOT EXISTS      | false
            INSERT INTO t (a) VALUES (1) /* IF EXISTS */       | false
            INSERT INTO t (a) VALUES ($$ IF $$)                | false
            INSERT INTO t (iffy, a_if, ifx) VALUES (1, 2, 3)   | false
            """)
    void findsAConditionOnlyAsTheKeywordOutsideLiteralsAndComments(String cql, boolean expected) {
        assertThat(CqlMarkers.hasConditionClause(cql)).as(cql).isEqualTo(expected);
    }

    @Test
    void aTextWithoutSemicolonIsOneStatementAndABlankOneIsNone() {
        assertThat(CqlMarkers.split(" SELECT 1 ")).containsExactly("SELECT 1");
        assertThat(CqlMarkers.split(" ; ;; ")).isEmpty();
        assertThat(CqlMarkers.split("")).isEmpty();
    }

    @Test
    void aConstantIsNoMarkerButANameThatStartsLikeOneIs() {
        assertThat(CqlMarkers.scan("INSERT INTO t (m, a) VALUES ({'k':true}, :trueValue)")
                        .named())
                .containsExactly("trueValue");
        assertThat(CqlMarkers.scan("UPDATE t SET a = :\"null\" WHERE k = :nullable")
                        .named())
                .containsExactly("\"null\"", "nullable");
    }

    @Test
    void aFragmentOfOnlyCommentsIsNoStatement() {
        assertThat(CqlMarkers.split("""
                INSERT INTO a (x) VALUES (1);
                -- the last statement is done
                """)).containsExactly("INSERT INTO a (x) VALUES (1)");
        assertThat(CqlMarkers.split("DELETE FROM a WHERE x = 1; /* trailing */ // and more\n ;"))
                .containsExactly("DELETE FROM a WHERE x = 1");
        assertThat(CqlMarkers.split("-- only a comment")).isEmpty();
        // a literal is code, not a comment
        assertThat(CqlMarkers.split("SELECT 1; '-- x'")).containsExactly("SELECT 1", "'-- x'");
    }

    @Test
    void theVariableOfAMarkerIsItsNameWithoutQuotes() {
        assertThat(CqlMarkers.variableName("deviceId")).isEqualTo("deviceId");
        assertThat(CqlMarkers.variableName("\"Device Id\"")).isEqualTo("Device Id");
        assertThat(CqlMarkers.variableName("\"say \"\"hi\"\"\"")).isEqualTo("say \"hi\"");
    }

    @Test
    void markersAfterAnUnterminatedLiteralAreNotSeen() {
        assertThat(CqlMarkers.scan("SELECT 'open :x").named()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            INSERT INTO t (a) VALUES (1) IF NOT EXISTS              | true
            ~  -- c~                                               | false
            /* c */ update t set v = 2 where k = 1 if v = 1         | true
            BEGIN BATCH UPDATE t SET v = 1 WHERE k = 1 IF v = 0 APPLY BATCH | true
            CREATE TABLE IF NOT EXISTS t (a int PRIMARY KEY)        | false
            DROP TABLE IF EXISTS t                                  | false
            ALTER TABLE t ADD IF NOT EXISTS b int                   | false
            INSERT INTO t (a) VALUES (1)                            | false
            """)
    void aLightweightTransactionIsAConditionalInsertUpdateDeleteOrBatch(String cql, boolean expected) {
        assertThat(CqlMarkers.isConditionalWrite(cql == null ? "" : cql))
                .as(cql)
                .isEqualTo(expected);
    }
}
