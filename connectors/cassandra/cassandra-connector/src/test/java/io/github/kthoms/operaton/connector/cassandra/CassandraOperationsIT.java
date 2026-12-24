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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.datastax.oss.driver.api.core.CqlSession;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/** Every operation of the connector against a real Cassandra 5. */
class CassandraOperationsIT extends AbstractCassandraIT {

    private void createTypes() {
        ddl("CREATE TYPE IF NOT EXISTS address (street text, zip int)");
        ddl("CREATE TABLE IF NOT EXISTS types (id uuid PRIMARY KEY, tiny tinyint, small smallint, i int, big bigint,"
                + " vi varint, f float, d double, dec decimal, flag boolean, name text, ascii_name ascii, ts timestamp,"
                + " day date, at time, blobby blob, addr inet, dur duration, tags set<text>, scores list<bigint>,"
                + " attrs map<text, int>, pair tuple<int, text>, home frozen<address>)");
    }

    // ------------------------------------------------------------------ execute and select: types

    @Test
    @SuppressWarnings("unchecked")
    void everyColumnTypeRoundTripsThroughNamedParametersWithPlainJavaValues() {
        createTypes();
        UUID id = UUID.randomUUID();
        Map<String, Object> out = call(
                CassandraOperation.EXECUTE,
                in(
                        "statement",
                        "INSERT INTO types (id, tiny, small, i, big, vi, f, d, dec, flag, name, ascii_name, ts, day, at,"
                                + " blobby, addr, dur, tags, scores, attrs, pair, home) VALUES (:id, :tiny, :small, :i,"
                                + " :big, :vi, :f, :d, :dec, :flag, :name, :asciiName, :ts, :day, :at, :blobby, :addr,"
                                + " :dur, :tags, :scores, :attrs, :pair, :home)",
                        "id",
                        id.toString(),
                        "tiny",
                        7,
                        "small",
                        300L,
                        "i",
                        70000,
                        "big",
                        5,
                        "vi",
                        new BigInteger("123456789012345678901234567890"),
                        "f",
                        1.5d,
                        "d",
                        2.25f,
                        "dec",
                        new BigDecimal("12.3400"),
                        "flag",
                        "true",
                        "name",
                        "Zoë'; DROP TABLE types; --",
                        "asciiName",
                        "plain",
                        "ts",
                        "2026-12-24T10:15:30.123Z",
                        "day",
                        LocalDate.of(2026, 12, 24),
                        "at",
                        "10:15:30",
                        "blobby",
                        new byte[] {1, 2, 3},
                        "addr",
                        "192.0.2.7",
                        "dur",
                        "1h30m",
                        "tags",
                        List.of("b", "a", "b"),
                        "scores",
                        List.of(1, 2L, "3"),
                        "attrs",
                        Map.of("x", 1),
                        "pair",
                        List.of(4, "four"),
                        "home",
                        Map.of("street", "Main St", "zip", 12345)));

        assertThat(out).containsEntry("applied", true);
        Map<String, Object> row = (Map<String, Object>) call(
                        CassandraOperation.SELECT,
                        in("statement", "SELECT * FROM types WHERE id = :id", "id", id, "resultFormat", "SINGLE_ROW"))
                .get("result");
        assertThat(row)
                .containsEntry("id", id)
                .containsEntry("tiny", (byte) 7)
                .containsEntry("small", (short) 300)
                .containsEntry("i", 70000)
                .containsEntry("big", 5L)
                .containsEntry("vi", new BigInteger("123456789012345678901234567890"))
                .containsEntry("f", 1.5f)
                .containsEntry("d", 2.25d)
                .containsEntry("dec", new BigDecimal("12.3400"))
                .containsEntry("flag", true)
                .containsEntry("name", "Zoë'; DROP TABLE types; --")
                .containsEntry("ascii_name", "plain")
                .containsEntry("ts", Instant.parse("2026-12-24T10:15:30.123Z"))
                .containsEntry("day", LocalDate.of(2026, 12, 24))
                .containsEntry("at", LocalTime.of(10, 15, 30))
                .containsEntry("addr", "192.0.2.7")
                .containsEntry("dur", "1h30m")
                .containsEntry("tags", new LinkedHashSet<>(List.of("a", "b")))
                .containsEntry("scores", List.of(1L, 2L, 3L))
                .containsEntry("attrs", Map.of("x", 1))
                .containsEntry("pair", List.of(4, "four"))
                .containsEntry("home", Map.of("street", "Main St", "zip", 12345));
        assertThat((byte[]) row.get("blobby")).containsExactly(1, 2, 3);
        assertThat(row.get("tags")).isInstanceOf(Set.class);
        // the hostile text was data: the table is still there, with the row this test wrote
        assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".types WHERE id = " + id)
                        .one()
                        .getLong(0))
                .isEqualTo(1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aNullParameterWritesNullAndAMissingColumnReadsAsNull() {
        createTypes();
        UUID id = UUID.randomUUID();
        Map<String, Object> inputs = in("statement", "INSERT INTO types (id, name) VALUES (:id, :name)", "id", id);
        inputs.put("name", null);

        call(CassandraOperation.EXECUTE, inputs);

        Map<String, Object> out = call(
                CassandraOperation.SELECT,
                in("statement", "SELECT name, i FROM types WHERE id = :id", "id", id, "resultFormat", "SINGLE_ROW"));
        Map<String, Object> row = (Map<String, Object>) out.get("result");
        assertThat(row).containsEntry("name", null).containsEntry("i", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void positionalValuesAreBoundByTheirIndex() {
        ddl("CREATE TABLE IF NOT EXISTS positional (id int PRIMARY KEY, label text)");

        call(
                CassandraOperation.EXECUTE,
                in("statement", "INSERT INTO positional (id, label) VALUES (?, ?)", "values", list(1L, "one")));

        Map<String, Object> out = call(
                CassandraOperation.SELECT,
                in(
                        "statement",
                        "SELECT label FROM positional WHERE id = ?",
                        "values",
                        list(1),
                        "resultFormat",
                        "SINGLE_ROW"));
        assertThat((Map<String, Object>) out.get("result")).containsEntry("label", "one");
    }

    @Test
    void aStatementWithoutMarkersRunsAsItIsWhichAllowsDdl() {
        Map<String, Object> out = call(
                CassandraOperation.EXECUTE,
                in("statement", "CREATE TABLE IF NOT EXISTS plain_ddl (id int PRIMARY KEY)"));

        assertThat(out).containsEntry("applied", true);
        assertThat(admin.execute("SELECT table_name FROM system_schema.tables WHERE keyspace_name = '" + keyspace
                                + "' AND table_name = 'plain_ddl'")
                        .all())
                .hasSize(1);
    }

    // ------------------------------------------------------------------ parameter errors

    @Test
    void parameterMistakesFailBeforeTheCallAndNameTheParameter() {
        ddl("CREATE TABLE IF NOT EXISTS errs (id int PRIMARY KEY, label text)");
        String insert = "INSERT INTO errs (id, label) VALUES (:id, :label)";

        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in("statement", insert, "id", 1)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("Parameter 'label' (marker :label) has no value");
        assertThatThrownBy(() ->
                        call(CassandraOperation.EXECUTE, in("statement", insert, "id", 1, "label", "x", "labl", "y")))
                .hasMessageContaining("Parameters [labl] are given, but the statement has no such :name marker");
        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in("statement", insert, "id", "one", "label", "x")))
                .hasMessageContaining("'id' is not a number for the CQL type int");
        assertThatThrownBy(
                        () -> call(CassandraOperation.EXECUTE, in("statement", insert, "id", 1L << 40, "label", "x")))
                .hasMessageContaining("'id' is outside the range of the CQL type int");
        assertThatThrownBy(() -> call(
                        CassandraOperation.EXECUTE,
                        in("statement", "INSERT INTO errs (id, label) VALUES (?, ?)", "values", list(1))))
                .hasMessageContaining("The statement has 2 ? markers, but 'values' has 1 elements");
        assertThatThrownBy(() ->
                        call(CassandraOperation.EXECUTE, in("statement", "INSERT INTO errs (id, label) VALUES (?, ?)")))
                .hasMessageContaining("The statement has ? markers, but no 'values' list is given");
        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in("statement", insert, "values", list(1, "x"))))
                .hasMessageContaining("'values' is given, but the statement has no ? marker");
        assertThatThrownBy(() ->
                        call(CassandraOperation.EXECUTE, in("statement", "DELETE FROM errs WHERE id = 1", "id", 1)))
                .hasMessageContaining("Parameters [id] are given, but the statement has no :name marker");
        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in())).hasMessage("Input 'statement' is required");
        assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".errs")
                        .one()
                        .getLong(0))
                .isZero();
    }

    @Test
    void inputsThatTheOperationDoesNotReadAreRejected() {
        assertThatThrownBy(() -> call(
                        CassandraOperation.EXECUTE, in("statement", "SELECT now() FROM system.local", "maxRows", 5)))
                .hasMessage("Input 'maxRows' is not used by cassandra-execute");
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in("statement", "SELECT now() FROM system.local", "batchType", "LOGGED")))
                .hasMessage("Input 'batchType' is not used by cassandra-select");
    }

    @Test
    void anUnknownConnectionFails() {
        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in("statement", "SELECT 1", "connection", "other")))
                .hasMessage("No Cassandra connection named 'other'; configured: [default]");
    }

    @Test
    void aServerErrorNamesTheKindAndTheConnectionButNeverQuotesTheDriversText() {
        assertThatThrownBy(() ->
                        call(CassandraOperation.EXECUTE, in("statement", "INSERT INTO no_such_table (id) VALUES (1)")))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasNoCause()
                .hasMessageContaining("cassandra-execute on connection 'default' failed (InvalidQueryException)")
                .hasMessageContaining("debug log")
                .hasMessageNotContaining("no_such_table");
        assertThatThrownBy(() -> call(CassandraOperation.SELECT, in("statement", "SELEC nonsense")))
                .hasNoCause()
                .hasMessageContaining("cassandra-select on connection 'default' failed (SyntaxError)")
                .hasMessageNotContaining("nonsense");
    }

    @Test
    void executeRefusesAStatementThatReturnsRows() {
        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in("statement", "SELECT now() FROM system.local")))
                .hasMessageContaining("The statement returns rows; use cassandra-select");
    }

    // ------------------------------------------------------------------ select: limits, formats, paging

    private void fill(String table, int rows) {
        ddl("CREATE TABLE IF NOT EXISTS " + table + " (pk text, n int, PRIMARY KEY (pk, n))");
        for (int n = 1; n <= rows; n++) {
            call(
                    CassandraOperation.EXECUTE,
                    in("statement", "INSERT INTO " + table + " (pk, n) VALUES ('p', :n)", "n", n));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void selectReturnsAListOfMapsInClusteringOrderWithItsCount() {
        fill("ordered_rows", 3);

        Map<String, Object> out = call(
                CassandraOperation.SELECT, in("statement", "SELECT pk, n FROM ordered_rows WHERE pk = :pk", "pk", "p"));

        assertThat((List<Map<String, Object>>) out.get("result"))
                .containsExactly(Map.of("pk", "p", "n", 1), Map.of("pk", "p", "n", 2), Map.of("pk", "p", "n", 3));
        assertThat(out)
                .containsEntry("count", 3)
                .containsEntry("hasMore", false)
                .containsEntry("pagingState", null);
    }

    @Test
    void anEmptyResultIsAnEmptyList() {
        ddl("CREATE TABLE IF NOT EXISTS nothing (id int PRIMARY KEY)");

        Map<String, Object> out = call(CassandraOperation.SELECT, in("statement", "SELECT * FROM nothing"));

        assertThat(out).containsEntry("result", List.of()).containsEntry("count", 0);
    }

    @Test
    void moreRowsThanTheLimitFailUnlessPagedAtTheExactBoundary() {
        fill("limit_rows", 5);
        String select = "SELECT n FROM limit_rows WHERE pk = 'p'";

        // exactly the limit passes
        assertThat(call(CassandraOperation.SELECT, in("statement", select, "maxRows", 5)))
                .containsEntry("count", 5);
        // one more than the limit fails and says how to read on
        assertThatThrownBy(() -> call(CassandraOperation.SELECT, in("statement", select, "maxRows", 4)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("The statement returned more than 4 rows; raise maxRows, or set paged=true to read them"
                        + " page by page");
    }

    @Test
    void theDefaultRowLimitOfTheConnectionApplies() {
        fill("default_limit_rows", 3);
        CassandraConnectionProperties properties = TestCluster.properties();
        properties.setKeyspace(keyspace);
        properties.setDefaultMaxRows(2);
        try (CassandraSessionRegistry limited = new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
            CassandraOperations limitedOperations = new CassandraOperations(limited);

            assertThatThrownBy(() -> call(
                            limitedOperations,
                            CassandraOperation.SELECT,
                            in("statement", "SELECT n FROM default_limit_rows WHERE pk = 'p'")))
                    .hasMessageContaining("returned more than 2 rows");
            assertThat(call(
                            limitedOperations,
                            CassandraOperation.SELECT,
                            in("statement", "SELECT n FROM default_limit_rows WHERE pk = 'p'", "maxRows", 3)))
                    .containsEntry("count", 3);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void pagedSelectsReadPageByPageThroughThePagingState() {
        fill("paged_rows", 25);
        String select = "SELECT n FROM paged_rows WHERE pk = 'p'";
        List<Integer> seen = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();
        Object state = null;
        do {
            Map<String, Object> inputs = in("statement", select, "paged", true, "maxRows", 10);
            if (state != null) {
                inputs.put("pagingState", state);
            }
            Map<String, Object> out = call(CassandraOperation.SELECT, inputs);
            for (Map<String, Object> row : (List<Map<String, Object>>) out.get("result")) {
                seen.add((Integer) row.get("n"));
            }
            pageSizes.add((Integer) out.get("count"));
            state = out.get("pagingState");
            assertThat(out.get("hasMore")).isEqualTo(state != null);
        } while (state != null);

        assertThat(pageSizes).containsExactly(10, 10, 5);
        assertThat(seen)
                .containsExactlyElementsOf(
                        java.util.stream.IntStream.rangeClosed(1, 25).boxed().toList());
    }

    @Test
    void aPagingStateOfAnotherStatementIsRefused() {
        fill("state_a", 12);
        fill("state_b", 12);
        Map<String, Object> first = call(
                CassandraOperation.SELECT,
                in("statement", "SELECT n FROM state_a WHERE pk = 'p'", "paged", true, "maxRows", 5));
        Object state = first.get("pagingState");
        assertThat(state).isInstanceOf(byte[].class);

        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in(
                                "statement",
                                "SELECT n FROM state_b WHERE pk = 'p'",
                                "paged",
                                true,
                                "maxRows",
                                5,
                                "pagingState",
                                state)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("cassandra-select on connection 'default' rejected its input");
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in(
                                "statement",
                                "SELECT n FROM state_a WHERE pk = 'p'",
                                "paged",
                                true,
                                "pagingState",
                                new byte[] {1, 2})))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("Input 'pagingState' is not a valid paging state");
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in("statement", "SELECT n FROM state_a WHERE pk = 'p'", "pagingState", state)))
                .hasMessage("Input 'pagingState' needs paged=true");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSingleRowIsAMapAndEverythingElseIsAnErrorOrAnExplicitOptIn() {
        fill("single_rows", 2);
        String one = "SELECT n FROM single_rows WHERE pk = 'p' AND n = :n";

        assertThat((Map<String, Object>)
                        call(CassandraOperation.SELECT, in("statement", one, "n", 2, "resultFormat", "SINGLE_ROW"))
                                .get("result"))
                .containsEntry("n", 2);
        assertThatThrownBy(() ->
                        call(CassandraOperation.SELECT, in("statement", one, "n", 9, "resultFormat", "single-row")))
                .hasMessageContaining("returned no row, but a single row was expected; set allowEmpty=true");
        Map<String, Object> empty = call(
                CassandraOperation.SELECT,
                in("statement", one, "n", 9, "resultFormat", "SINGLE_ROW", "allowEmpty", true));
        assertThat(empty).containsEntry("result", null).containsEntry("count", 0);
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in("statement", "SELECT n FROM single_rows WHERE pk = 'p'", "resultFormat", "SINGLE_ROW")))
                .hasMessage("The statement returned more than one row, but a single row was expected");
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in("statement", one, "n", 1, "resultFormat", "SINGLE_ROW", "maxRows", 5)))
                .hasMessageContaining("apply to resultFormat LIST, not SINGLE_ROW");
        assertThatThrownBy(() -> call(CassandraOperation.SELECT, in("statement", one, "n", 1, "resultFormat", "TABLE")))
                .hasMessageContaining("Unknown resultFormat; supported: [LIST, SINGLE_ROW]");
    }

    @Test
    void anEmptyResultCanRaiseABpmnError() {
        ddl("CREATE TABLE IF NOT EXISTS bpmn_errors (id int PRIMARY KEY)");

        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in("statement", "SELECT * FROM bpmn_errors WHERE id = 1", "emptyResultErrorCode", "NOT_FOUND")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));
        call(CassandraOperation.EXECUTE, in("statement", "INSERT INTO bpmn_errors (id) VALUES (1)"));
        assertThat(call(
                                CassandraOperation.SELECT,
                                in(
                                        "statement",
                                        "SELECT * FROM bpmn_errors WHERE id = 1",
                                        "emptyResultErrorCode",
                                        "NOT_FOUND"))
                        .get("count"))
                .isEqualTo(1);
    }

    @Test
    void theRowLimitMustBePositive() {
        for (Object bad : new Object[] {0, -1}) {
            assertThatThrownBy(() -> call(
                            CassandraOperation.SELECT,
                            in("statement", "SELECT now() FROM system.local", "maxRows", bad)))
                    .hasMessageContaining("'maxRows' must be at least 1");
        }
    }

    // ------------------------------------------------------------------ lightweight transactions

    @Test
    @SuppressWarnings("unchecked")
    void insertIfNotExistsAppliesOnceAndReturnsTheExistingRowTheSecondTime() {
        ddl("CREATE TABLE IF NOT EXISTS guards (key text PRIMARY KEY, owner text, version int)");
        String insert = "INSERT INTO guards (key, owner, version) VALUES (:key, :owner, :version) IF NOT EXISTS";

        Map<String, Object> first =
                call(CassandraOperation.LWT, in("statement", insert, "key", "k1", "owner", "a", "version", 1));
        Map<String, Object> second =
                call(CassandraOperation.LWT, in("statement", insert, "key", "k1", "owner", "b", "version", 2));

        assertThat(first).containsEntry("applied", true).containsEntry("existing", null);
        assertThat(second).containsEntry("applied", false);
        assertThat((Map<String, Object>) second.get("existing"))
                .containsOnly(Map.entry("key", "k1"), Map.entry("owner", "a"), Map.entry("version", 1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void conditionalUpdatesReportTheCurrentValueWhenTheConditionFails() {
        ddl("CREATE TABLE IF NOT EXISTS counters_lwt (key text PRIMARY KEY, version int, note text)");
        call(
                CassandraOperation.EXECUTE,
                in("statement", "INSERT INTO counters_lwt (key, version, note) VALUES ('c', 1, 'x')"));
        String update = "UPDATE counters_lwt SET version = :next, note = :note WHERE key = 'c' IF version = :expected";

        Map<String, Object> stale =
                call(CassandraOperation.LWT, in("statement", update, "next", 3, "note", "n", "expected", 7));
        Map<String, Object> fresh =
                call(CassandraOperation.LWT, in("statement", update, "next", 2, "note", "n", "expected", 1));

        assertThat(stale).containsEntry("applied", false);
        assertThat((Map<String, Object>) stale.get("existing")).containsOnly(Map.entry("version", 1));
        assertThat(fresh).containsEntry("applied", true).containsEntry("existing", null);
    }

    @Test
    void ifExistsOnAMissingRowIsNotAppliedWithoutAnExistingRow() {
        ddl("CREATE TABLE IF NOT EXISTS gone (key text PRIMARY KEY, v int)");

        Map<String, Object> out =
                call(CassandraOperation.LWT, in("statement", "DELETE FROM gone WHERE key = 'missing' IF EXISTS"));

        assertThat(out).containsEntry("applied", false).containsEntry("existing", null);
    }

    @Test
    void executeReportsTheAppliedFlagOfAConditionalStatementAndTrueOtherwise() {
        ddl("CREATE TABLE IF NOT EXISTS exec_flags (key text PRIMARY KEY, v int)");
        String insert = "INSERT INTO exec_flags (key, v) VALUES ('k', 1) IF NOT EXISTS";

        assertThat(call(CassandraOperation.EXECUTE, in("statement", insert))).containsEntry("applied", true);
        assertThat(call(CassandraOperation.EXECUTE, in("statement", insert))).containsEntry("applied", false);
        assertThat(call(
                        CassandraOperation.EXECUTE,
                        in("statement", "INSERT INTO exec_flags (key, v) VALUES ('k2', 1)")))
                .containsEntry("applied", true);
    }

    @Test
    void aStatementWithoutAnIfClauseIsRefusedBeforeAnythingIsWritten() {
        ddl("CREATE TABLE IF NOT EXISTS not_lwt (key text PRIMARY KEY, v int)");

        // without markers, with named markers and with positional markers: all are checked before they are sent
        assertThatThrownBy(() ->
                        call(CassandraOperation.LWT, in("statement", "INSERT INTO not_lwt (key, v) VALUES ('k', 1)")))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("needs a conditional statement")
                .hasMessageContaining("was not executed");
        assertThatThrownBy(() -> call(
                        CassandraOperation.LWT,
                        in("statement", "INSERT INTO not_lwt (key, v) VALUES ('k', :v)", "v", 1)))
                .hasMessageContaining("needs a conditional statement");
        assertThatThrownBy(() -> call(
                        CassandraOperation.LWT,
                        in("statement", "UPDATE not_lwt SET v = ? WHERE key = ?", "values", list(1, "k"))))
                .hasMessageContaining("needs a conditional statement");

        assertThat(admin.execute("SELECT v FROM " + keyspace + ".not_lwt WHERE key = 'k'")
                        .all())
                .isEmpty();
        // the conditional forms still work, with and without markers
        assertThat(call(
                        CassandraOperation.LWT,
                        in("statement", "INSERT INTO not_lwt (key, v) VALUES ('k', 1) IF NOT EXISTS")))
                .containsEntry("applied", true);
        assertThat(call(
                        CassandraOperation.LWT,
                        in("statement", "UPDATE not_lwt SET v = :v WHERE key = 'k' IF v = 1", "v", 2)))
                .containsEntry("applied", true);
        assertThat(call(CassandraOperation.LWT, in("statement", "DELETE FROM not_lwt WHERE key = 'k' IF EXISTS")))
                .containsEntry("applied", true);
    }

    @Test
    void aBatchLargerThanTheLimitOfTheConnectionFailsBeforeAnythingIsSent() {
        ddl("CREATE TABLE IF NOT EXISTS batch_limit (id int PRIMARY KEY)");
        List<Map<String, Object>> statements = new java.util.ArrayList<>();
        for (int i = 0; i < CassandraConnectionProperties.DEFAULT_MAX_BATCH_STATEMENTS + 1; i++) {
            statements.add(Map.of("statement", "INSERT INTO batch_limit (id) VALUES (" + i + ")"));
        }

        assertThatThrownBy(() -> call(CassandraOperation.BATCH, in("statements", statements)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("101 entries, more than the limit of 100")
                .hasMessageContaining("max-batch-statements");
        assertThat(admin.execute("SELECT id FROM " + keyspace + ".batch_limit").all())
                .isEmpty();
    }

    @Test
    void theSerialConsistencyMustBeSerialOrLocalSerial() {
        ddl("CREATE TABLE IF NOT EXISTS serial_levels (key text PRIMARY KEY, v int)");
        String insert = "INSERT INTO serial_levels (key, v) VALUES (:key, 1) IF NOT EXISTS";

        assertThat(call(
                        CassandraOperation.LWT,
                        in("statement", insert, "key", "a", "serialConsistencyLevel", "LOCAL_SERIAL")))
                .containsEntry("applied", true);
        assertThat(call(
                        CassandraOperation.LWT,
                        in("statement", insert, "key", "b", "serialConsistencyLevel", "serial")))
                .containsEntry("applied", true);
        assertThatThrownBy(() -> call(
                        CassandraOperation.LWT,
                        in("statement", insert, "key", "c", "serialConsistencyLevel", "QUORUM")))
                .hasMessage("Input 'serialConsistencyLevel' must be SERIAL or LOCAL_SERIAL, but is QUORUM");
    }

    // ------------------------------------------------------------------ batches

    private Map<String, Object> entry(String statement, Map<String, Object> parameters) {
        return in("statement", statement, "parameters", parameters);
    }

    @Test
    void aLoggedBatchWritesToSeveralTablesAndReportsItsSize() {
        ddl("CREATE TABLE IF NOT EXISTS orders_by_id (id int PRIMARY KEY, customer text)");
        ddl("CREATE TABLE IF NOT EXISTS orders_by_customer (customer text, id int, PRIMARY KEY (customer, id))");

        Map<String, Object> out = call(
                CassandraOperation.BATCH,
                in(
                        "statements",
                        list(
                                entry(
                                        "INSERT INTO orders_by_id (id, customer) VALUES (:id, :customer)",
                                        in("id", 1, "customer", "ann")),
                                in(
                                        "statement",
                                        "INSERT INTO orders_by_customer (customer, id) VALUES (?, ?)",
                                        "values",
                                        list("ann", 1)),
                                in("statement", "DELETE FROM orders_by_id WHERE id = 99"))));

        assertThat(out).containsEntry("applied", true).containsEntry("statementCount", 3);
        assertThat(admin.execute("SELECT customer FROM " + keyspace + ".orders_by_id WHERE id = 1")
                        .one()
                        .getString(0))
                .isEqualTo("ann");
        assertThat(admin.execute("SELECT id FROM " + keyspace + ".orders_by_customer WHERE customer = 'ann'")
                        .one()
                        .getInt(0))
                .isEqualTo(1);
    }

    @Test
    void anUnloggedBatchAndABatchTypeInAnyCase() {
        ddl("CREATE TABLE IF NOT EXISTS unlogged_rows (pk text, n int, PRIMARY KEY (pk, n))");

        Map<String, Object> out = call(
                CassandraOperation.BATCH,
                in(
                        "batchType",
                        "unlogged",
                        "statements",
                        list(
                                entry("INSERT INTO unlogged_rows (pk, n) VALUES ('p', :n)", in("n", 1)),
                                entry("INSERT INTO unlogged_rows (pk, n) VALUES ('p', :n)", in("n", 2)))));

        assertThat(out).containsEntry("statementCount", 2);
        assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".unlogged_rows")
                        .one()
                        .getLong(0))
                .isEqualTo(2L);
    }

    @Test
    void aBatchOfConditionalStatementsInOnePartitionIsAppliedAllOrNothing() {
        ddl("CREATE TABLE IF NOT EXISTS lwt_batch (pk text, n int, v text, PRIMARY KEY (pk, n))");
        List<?> statements = list(
                entry("INSERT INTO lwt_batch (pk, n, v) VALUES ('p', 1, :v) IF NOT EXISTS", in("v", "a")),
                entry("INSERT INTO lwt_batch (pk, n, v) VALUES ('p', 2, :v) IF NOT EXISTS", in("v", "b")));

        Map<String, Object> first = call(CassandraOperation.BATCH, in("statements", statements));
        Map<String, Object> second = call(CassandraOperation.BATCH, in("statements", statements));

        assertThat(first).containsEntry("applied", true);
        assertThat(second).containsEntry("applied", false);
        assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".lwt_batch")
                        .one()
                        .getLong(0))
                .isEqualTo(2L);
    }

    @Test
    void aBatchMistakeFailsBeforeAnythingIsWritten() {
        ddl("CREATE TABLE IF NOT EXISTS batch_errors (id int PRIMARY KEY)");
        String insert = "INSERT INTO batch_errors (id) VALUES (:id)";

        assertThatThrownBy(() -> call(CassandraOperation.BATCH, in("statements", list())))
                .hasMessageContaining("Input 'statements' must be a non-empty list of maps");
        assertThatThrownBy(() -> call(CassandraOperation.BATCH, in()))
                .hasMessageContaining("Input 'statements' must be a non-empty list of maps");
        assertThatThrownBy(() -> call(CassandraOperation.BATCH, in("statements", list("INSERT"))))
                .hasMessageContaining("'statements[0]' must be a map");
        assertThatThrownBy(() -> call(
                        CassandraOperation.BATCH, in("statements", list(in("statement", insert, "params", Map.of())))))
                .hasMessageContaining("'statements[0]' has unknown keys [params]");
        assertThatThrownBy(() -> call(
                        CassandraOperation.BATCH,
                        in("statements", list(entry(insert, in("id", 1)), entry(insert, in("other", 2))))))
                .hasMessageContaining("Parameters [other] are given");
        assertThatThrownBy(() ->
                        call(CassandraOperation.BATCH, in("statements", list(entry(insert, in("id", 1))), "id", 5)))
                .hasMessageContaining("cassandra-batch takes the parameters of each statement inside the entries");
        assertThatThrownBy(() -> call(
                        CassandraOperation.BATCH,
                        in("statements", list(entry(insert, in("id", 1))), "batchType", "SOME")))
                .hasMessageContaining("Unknown batchType; supported: [LOGGED, UNLOGGED, COUNTER]");
        assertThatThrownBy(() -> call(
                        CassandraOperation.BATCH,
                        in("statements", list(in("statement", "SELECT 1")), "values", list())))
                .hasMessage("Input 'values' is not used by cassandra-batch");
        assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".batch_errors")
                        .one()
                        .getLong(0))
                .isZero();
    }

    // ------------------------------------------------------------------ consistency level

    @Test
    void theConsistencyLevelOfACallIsSentToTheServer() {
        // one node, replication factor 3: ONE can be served, QUORUM (2 replicas) cannot
        try (CqlSession session = TestCluster.admin()) {
            String ks = TestCluster.newKeyspace(session, 3);
            try {
                session.execute("CREATE TABLE " + ks + ".levels (id int PRIMARY KEY)");
                CassandraConnectionProperties properties = TestCluster.properties();
                properties.setKeyspace(ks);
                try (CassandraSessionRegistry replicated =
                        new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
                    CassandraOperations replicatedOperations = new CassandraOperations(replicated);
                    String insert = "INSERT INTO levels (id) VALUES (:id)";

                    call(
                            replicatedOperations,
                            CassandraOperation.EXECUTE,
                            in("statement", insert, "id", 1, "consistencyLevel", "ONE"));
                    call(
                            replicatedOperations,
                            CassandraOperation.EXECUTE,
                            in("statement", insert, "id", 2, "consistencyLevel", "local-one"));
                    assertThatThrownBy(() -> call(
                                    replicatedOperations,
                                    CassandraOperation.EXECUTE,
                                    in("statement", insert, "id", 3, "consistencyLevel", "QUORUM")))
                            .isExactlyInstanceOf(CassandraConnectorException.class)
                            .hasMessageContaining(
                                    "UnavailableException: Not enough replicas available for query at consistency")
                            .hasMessageContaining(
                                    "cassandra-execute on connection 'default' failed (AllNodesFailedException)");
                    assertThatThrownBy(() -> call(
                                    replicatedOperations,
                                    CassandraOperation.BATCH,
                                    in(
                                            "consistencyLevel",
                                            "ALL",
                                            "statements",
                                            list(in("statement", "INSERT INTO levels (id) VALUES (4)")))))
                            .hasMessageContaining(
                                    "UnavailableException: Not enough replicas available for query at consistency");
                    assertThatThrownBy(() -> call(
                                    replicatedOperations,
                                    CassandraOperation.SELECT,
                                    in("statement", "SELECT id FROM levels", "consistencyLevel", "QUORUM")))
                            .hasMessageContaining(
                                    "UnavailableException: Not enough replicas available for query at consistency");
                    assertThat(session.execute("SELECT count(*) FROM " + ks + ".levels")
                                    .one()
                                    .getLong(0))
                            .isEqualTo(2L);
                }
            } finally {
                session.execute("DROP KEYSPACE " + ks);
            }
        }
    }

    @Test
    void theDefaultConsistencyLevelOfTheConnectionAppliesUnlessTheCallSetsOne() {
        try (CqlSession session = TestCluster.admin()) {
            String ks = TestCluster.newKeyspace(session, 3);
            try {
                session.execute("CREATE TABLE " + ks + ".default_levels (id int PRIMARY KEY)");
                CassandraConnectionProperties properties = TestCluster.properties();
                properties.setKeyspace(ks);
                properties.setDefaultConsistencyLevel("QUORUM");
                try (CassandraSessionRegistry replicated =
                        new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
                    CassandraOperations replicatedOperations = new CassandraOperations(replicated);
                    String insert = "INSERT INTO default_levels (id) VALUES (:id)";

                    assertThatThrownBy(() -> call(
                                    replicatedOperations, CassandraOperation.EXECUTE, in("statement", insert, "id", 1)))
                            .hasMessageContaining(
                                    "UnavailableException: Not enough replicas available for query at consistency");
                    assertThat(call(
                                    replicatedOperations,
                                    CassandraOperation.EXECUTE,
                                    in("statement", insert, "id", 2, "consistencyLevel", "ONE")))
                            .containsEntry("applied", true);
                }
            } finally {
                session.execute("DROP KEYSPACE " + ks);
            }
        }
    }

    @Test
    void anUnknownConsistencyLevelNamesTheInput() {
        assertThatThrownBy(
                        () -> call(CassandraOperation.EXECUTE, in("statement", "SELECT 1", "consistencyLevel", "MOST")))
                .hasMessageContaining("Input 'consistencyLevel': unknown consistency level; supported");
    }

    // ------------------------------------------------------------------ timeouts and keyspaces

    @Test
    void theTimeoutOfACallMustBePositive() {
        assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, in("statement", "SELECT 1", "timeout", 0)))
                .hasMessageContaining("'timeout' must be at least 1");
        assertThat(call(CassandraOperation.SELECT, in("statement", "SELECT now() FROM system.local", "timeout", 5)))
                .containsEntry("count", 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void statementsMayQualifyTheirTableWithAnotherKeyspace() {
        Map<String, Object> out = call(
                CassandraOperation.SELECT,
                in(
                        "statement",
                        "SELECT keyspace_name FROM system_schema.keyspaces WHERE keyspace_name = :ks",
                        "ks",
                        keyspace,
                        "resultFormat",
                        "SINGLE_ROW"));

        assertThat((Map<String, Object>) out.get("result")).containsEntry("keyspace_name", keyspace);
    }

    @Test
    void aCallCannotAskForMoreRowsThanTheCeilingOfTheConnection() {
        assertThat(new CassandraConnectionProperties().getMaxRowsLimit()).isEqualTo(10_000);
        ddl("CREATE TABLE IF NOT EXISTS ceiling_rows (id int PRIMARY KEY)");
        for (int i = 0; i < 8; i++) {
            ddl("INSERT INTO ceiling_rows (id) VALUES (" + i + ")");
        }
        CassandraConnectionProperties properties = TestCluster.properties();
        properties.setKeyspace(keyspace);
        properties.setDefaultMaxRows(3);
        properties.setMaxRowsLimit(5);
        try (CassandraSessionRegistry limited = new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
            CassandraOperations limitedOperations = new CassandraOperations(limited);
            String select = "SELECT id FROM ceiling_rows";

            assertThatThrownBy(() ->
                            call(limitedOperations, CassandraOperation.SELECT, in("statement", select, "maxRows", 6)))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessageContaining("Input 'maxRows' is above the limit of 5")
                    .hasMessageContaining("max-rows-limit")
                    .hasMessageContaining("paged=true");
            assertThatThrownBy(() -> call(
                            limitedOperations,
                            CassandraOperation.SELECT,
                            in("statement", select, "maxRows", Integer.MAX_VALUE)))
                    .hasMessageContaining("is above the limit of 5");
            // at the ceiling it works, and 8 rows are more than 5: paging is the way past it
            Map<String, Object> page = call(
                    limitedOperations, CassandraOperation.SELECT, in("statement", select, "maxRows", 5, "paged", true));
            assertThat(page).containsEntry("count", 5).containsEntry("hasMore", true);
            // the default applies when the call sets none
            assertThatThrownBy(() -> call(limitedOperations, CassandraOperation.SELECT, in("statement", select)))
                    .hasMessageContaining("returned more than 3 rows");
        }
    }

    @Test
    void aPluginGivenReadySessionsServesCallsFromThemAndLeavesThemOpen() {
        CassandraConnectorPlugin plugin = new CassandraConnectorPlugin();
        plugin.setSessions(Map.of("default", admin));
        org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration configuration =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("plugin-sessions-it");
        plugin.postInit(configuration);
        org.operaton.bpm.engine.impl.context.Context.setProcessEngineConfiguration(configuration);
        try {
            Map<String, Object> out = CassandraOperations.current()
                    .execute(
                            CassandraOperation.SELECT,
                            in("statement", "SELECT release_version FROM system.local", "resultFormat", "SINGLE_ROW"),
                            CassandraParameters.Lookup.of(Map.of()));

            assertThat(out).containsEntry("count", 1);
        } finally {
            org.operaton.bpm.engine.impl.context.Context.removeProcessEngineConfiguration();
            plugin.close();
        }
        // borrowed: the plugin never closes what it was given
        assertThat(admin.isClosed()).isFalse();
    }

    @Test
    void theRegistryClosesOnlyTheSessionsItBuilt() {
        CassandraConnectionProperties properties = TestCluster.properties();
        CassandraSessionRegistry owning = new CassandraSessionRegistry(Map.of("a", properties), Map.of());
        CqlSession built = owning.connection("a").session();
        CassandraSessionRegistry borrowing = new CassandraSessionRegistry(Map.of(), Map.of("b", admin));

        borrowing.close();
        assertThat(admin.isClosed()).isFalse();
        assertThat(built.isClosed()).isFalse();
        owning.close();
        owning.close();
        assertThat(built.isClosed()).isTrue();
        assertThat(borrowing.connection("b").session()).isSameAs(admin);
    }

    @Test
    void aBorrowedSessionRejectsSettingsThatWouldConfigureIt() {
        CassandraConnectionProperties properties = new CassandraConnectionProperties();
        properties.setLocalDatacenter("dc1");
        properties.setUsername("app");
        properties.setTls(true);

        assertThatThrownBy(() -> new CassandraSessionRegistry(Map.of("default", properties), Map.of("default", admin)))
                .hasMessageContaining("uses a CqlSession that is configured elsewhere")
                .hasMessageContaining("[local-datacenter, username, tls]");
        assertThatThrownBy(() -> {
                    CassandraConnectionProperties both = TestCluster.properties();
                    new CassandraSessionRegistry(Map.of("default", both), Map.of("default", admin));
                })
                .hasMessage("Connection 'default': give either contact points or a session, not both");
    }

    @Test
    void ddlIsRefusedByLwtEvenWithAnIfClauseAndNothingIsCreated() {
        assertThatThrownBy(() -> call(
                        CassandraOperation.LWT,
                        in("statement", "-- comment\n  CREATE TABLE IF NOT EXISTS lwt_ddl (id int PRIMARY KEY)")))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessageContaining("needs a conditional statement")
                .hasMessageContaining("was not executed");

        assertThat(admin.getMetadata().getKeyspace(keyspace).orElseThrow().getTable("lwt_ddl"))
                .isEmpty();
    }

    @Test
    void aPreparedStatementIsPreparedOncePerSessionWhateverTheTimeLimitOfTheCall() {
        ddl("CREATE TABLE IF NOT EXISTS prep_cache (id int PRIMARY KEY, label text)");
        java.net.InetSocketAddress address = TestCluster.container().getContactPoint();
        try (CqlSession own = CqlSession.builder()
                .addContactPoint(address)
                .withLocalDatacenter(TestCluster.container().getLocalDatacenter())
                .withKeyspace(keyspace)
                .withConfigLoader(com.datastax.oss.driver.api.core.config.DriverConfigLoader.programmaticBuilder()
                        .withStringList(
                                com.datastax.oss.driver.api.core.config.DefaultDriverOption.METRICS_SESSION_ENABLED,
                                java.util.List.of("cql-prepared-cache-size"))
                        .build())
                .build()) {
            CassandraSessionRegistry own1 = new CassandraSessionRegistry(Map.of(), Map.of("default", own));
            CassandraOperations ops = new CassandraOperations(own1);
            String insert = "INSERT INTO prep_cache (id, label) VALUES (:id, :label)";
            int sessionLimit = (int) own.getContext()
                    .getConfig()
                    .getDefaultProfile()
                    .getDuration(com.datastax.oss.driver.api.core.config.DefaultDriverOption.REQUEST_TIMEOUT)
                    .toSeconds();

            // the driver's prepared statement cache is keyed on statement text and settings: its size counts how often
            // the same text was prepared with settings that did not match an earlier preparation
            java.util.function.LongSupplier cached = () -> ((Number) ((com.codahale.metrics.Gauge<?>) own.getMetrics()
                                    .orElseThrow()
                                    .getSessionMetric(
                                            com.datastax.oss.driver.api.core.metrics.DefaultSessionMetric
                                                    .CQL_PREPARED_CACHE_SIZE)
                                    .orElseThrow())
                            .getValue())
                    .longValue();

            // the call's limit is the session's own: plain session.prepare, cached
            for (int i = 0; i < 3; i++) {
                call(
                        ops,
                        CassandraOperation.EXECUTE,
                        in("statement", insert, "id", i, "label", "a", "timeout", sessionLimit));
            }
            assertThat(cached.getAsLong()).as("session time limit").isEqualTo(1);

            // other limits, and the remainder of a call's limit differs on every call: still the one cache entry
            for (int i = 10; i < 14; i++) {
                call(ops, CassandraOperation.EXECUTE, in("statement", insert, "id", i, "label", "b", "timeout", 7 + i));
            }
            assertThat(cached.getAsLong()).as("other time limits").isEqualTo(1);
            assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".prep_cache")
                            .one()
                            .getLong(0))
                    .isEqualTo(7L);
        }
    }

    // ------------------------------------------------------------------ review round 1

    @Test
    void theValuesOfAResultAreBoundedByMaxResponseBytesEvenOnABorrowedSession() {
        ddl("CREATE TABLE IF NOT EXISTS big_values (id int PRIMARY KEY, b blob)");
        int cap = 64 * 1024;
        call(
                CassandraOperation.EXECUTE,
                in("statement", "INSERT INTO big_values (id, b) VALUES (1, :b)", "b", new byte[cap]));
        call(
                CassandraOperation.EXECUTE,
                in("statement", "INSERT INTO big_values (id, b) VALUES (2, :b)", "b", new byte[cap + 1]));
        call(
                CassandraOperation.EXECUTE,
                in("statement", "INSERT INTO big_values (id, b) VALUES (3, :b)", "b", new byte[cap / 2]));
        CassandraConnectionProperties limits = new CassandraConnectionProperties();
        limits.setMaxResponseBytes(cap);
        // the test's own session: the driver's frame limit is not ours, only the operations' count bounds it
        try (CassandraSessionRegistry borrowed =
                new CassandraSessionRegistry(Map.of("default", limits), Map.of("default", admin))) {
            CassandraOperations bounded = new CassandraOperations(borrowed);
            String one = "SELECT b FROM " + keyspace + ".big_values WHERE id = :id";

            // exactly the limit passes
            assertThat(call(bounded, CassandraOperation.SELECT, in("statement", one, "id", 1)))
                    .containsEntry("count", 1);
            // one byte over fails and names the limit
            assertThatThrownBy(() -> call(bounded, CassandraOperation.SELECT, in("statement", one, "id", 2)))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessage("The result of the statement holds more than 65536 bytes of values"
                            + " (max-response-bytes of connection 'default'); select fewer columns or rows, or read"
                            + " page by page with a smaller maxRows");
            // the sum over rows counts, not a single row: 65536 + 32768
            assertThatThrownBy(() -> call(
                            bounded,
                            CassandraOperation.SELECT,
                            in("statement", "SELECT b FROM " + keyspace + ".big_values WHERE id IN (1, 3)")))
                    .hasMessageStartingWith("The result of the statement holds more than 65536 bytes of values");
            // and a paged read the same
            assertThatThrownBy(() ->
                            call(bounded, CassandraOperation.SELECT, in("statement", one, "id", 2, "paged", true)))
                    .hasMessageStartingWith("The result of the statement holds more than 65536 bytes of values");
        }
        assertThat(admin.isClosed()).isFalse();
    }

    @Test
    void aPagedSelectRaisesTheEmptyResultErrorOnlyForTheFirstPage() {
        fill("empty_last_page", 10);
        String select = "SELECT n FROM empty_last_page WHERE pk = 'p'";
        List<Integer> counts = new ArrayList<>();
        Object state = null;
        int calls = 0;
        do {
            Map<String, Object> inputs =
                    in("statement", select, "paged", true, "maxRows", 5, "emptyResultErrorCode", "NOT_FOUND");
            if (state != null) {
                inputs.put("pagingState", state);
            }
            Map<String, Object> out = call(CassandraOperation.SELECT, inputs);
            counts.add((Integer) out.get("count"));
            state = out.get("pagingState");
            calls++;
        } while (state != null && calls < 5);

        assertThat(state).isNull();
        assertThat(counts.stream().mapToInt(Integer::intValue).sum()).isEqualTo(10);
        assertThat(counts.subList(0, 2)).containsExactly(5, 5);
        // whether the server knows after the 2nd page that nothing follows is its choice: a 3rd, empty page is legal
        // and must not raise the error
        assertThat(counts.size()).isBetween(2, 3);
        if (counts.size() == 3) {
            assertThat(counts.get(2)).isZero();
        }
        // a first read that finds nothing still raises it
        ddl("CREATE TABLE IF NOT EXISTS empty_first_page (pk text, n int, PRIMARY KEY (pk, n))");
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT,
                        in(
                                "statement",
                                "SELECT n FROM empty_first_page WHERE pk = 'p'",
                                "paged",
                                true,
                                "maxRows",
                                5,
                                "emptyResultErrorCode",
                                "NOT_FOUND")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void anLwtWhoseCurrentRowCannotBeReadFailsAndNamesTheCause() {
        ddl("CREATE TYPE IF NOT EXISTS lwt_note (text_value text)");
        ddl("CREATE TABLE IF NOT EXISTS lwt_unreadable (k int PRIMARY KEY, note frozen<lwt_note>, b blob)");
        admin.execute("INSERT INTO " + keyspace + ".lwt_unreadable (k, note) VALUES (1, {text_value: 'n'})");
        String claim = "INSERT INTO " + keyspace + ".lwt_unreadable (k) VALUES (:k) IF NOT EXISTS";
        // an application's codec on its own session that cannot decode the column, the driver's path of a row that
        // cannot be converted; the session is the test's, so the codec reaches no other test
        java.net.InetSocketAddress address = TestCluster.container().getContactPoint();
        try (CqlSession own = CqlSession.builder()
                        .addContactPoint(address)
                        .withLocalDatacenter(TestCluster.container().getLocalDatacenter())
                        .build();
                CassandraSessionRegistry borrowed = new CassandraSessionRegistry(Map.of(), Map.of("default", own))) {
            com.datastax.oss.driver.api.core.type.UserDefinedType note = own.getMetadata()
                    .getKeyspace(keyspace)
                    .orElseThrow()
                    .getUserDefinedType("lwt_note")
                    .orElseThrow();
            ((com.datastax.oss.driver.api.core.type.codec.registry.MutableCodecRegistry)
                            own.getContext().getCodecRegistry())
                    .register(new UndecodableCodec(note));

            assertThatThrownBy(() -> call(
                            new CassandraOperations(borrowed), CassandraOperation.LWT, in("statement", claim, "k", 1)))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessageStartingWith(
                            "cassandra-lwt on connection 'default': the condition failed and the current"
                                    + " row could not be read (IllegalStateException); nothing was written")
                    .hasNoCause();
        }

        // a current row above max-response-bytes is not read either
        admin.execute(com.datastax.oss.driver.api.core.cql.SimpleStatement.newInstance(
                "INSERT INTO " + keyspace + ".lwt_unreadable (k, b) VALUES (2, ?)",
                java.nio.ByteBuffer.wrap(new byte[64 * 1024 + 1])));
        CassandraConnectionProperties limits = new CassandraConnectionProperties();
        limits.setMaxResponseBytes(64 * 1024);
        try (CassandraSessionRegistry bounded =
                new CassandraSessionRegistry(Map.of("default", limits), Map.of("default", admin))) {
            assertThatThrownBy(() -> call(
                            new CassandraOperations(bounded), CassandraOperation.LWT, in("statement", claim, "k", 2)))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessageStartingWith(
                            "cassandra-lwt on connection 'default': the condition failed and the current"
                                    + " row could not be read (more than 65536 bytes of values, max-response-bytes); nothing"
                                    + " was written");
        }
        assertThat(admin.execute("SELECT count(*) FROM " + keyspace + ".lwt_unreadable")
                        .one()
                        .getLong(0))
                .isEqualTo(2L);
    }

    /** A codec for a user defined type that cannot decode it, as a broken application codec would. */
    private static final class UndecodableCodec
            implements com.datastax.oss.driver.api.core.type.codec.TypeCodec<String> {

        private final com.datastax.oss.driver.api.core.type.DataType type;

        UndecodableCodec(com.datastax.oss.driver.api.core.type.DataType type) {
            this.type = type;
        }

        @Override
        public com.datastax.oss.driver.api.core.type.reflect.GenericType<String> getJavaType() {
            return com.datastax.oss.driver.api.core.type.reflect.GenericType.STRING;
        }

        @Override
        public com.datastax.oss.driver.api.core.type.DataType getCqlType() {
            return type;
        }

        @Override
        public java.nio.ByteBuffer encode(
                String value, com.datastax.oss.driver.api.core.ProtocolVersion protocolVersion) {
            throw new UnsupportedOperationException("not implemented: the test only reads");
        }

        @Override
        public String decode(
                java.nio.ByteBuffer bytes, com.datastax.oss.driver.api.core.ProtocolVersion protocolVersion) {
            throw new IllegalStateException("cannot decode");
        }

        @Override
        public String format(String value) {
            throw new UnsupportedOperationException("not implemented: the test only reads");
        }

        @Override
        public String parse(String value) {
            throw new UnsupportedOperationException("not implemented: the test only reads");
        }
    }

    @Test
    void anEmptyConnectionOrConsistencyInputFailsInsteadOfTakingTheDefault() {
        String select = "SELECT now() FROM system.local";
        for (String input : List.of("connection", "consistencyLevel", "serialConsistencyLevel")) {
            for (Object empty : new Object[] {null, "", "  "}) {
                Map<String, Object> inputs = in("statement", "INSERT INTO empty_inputs (k) VALUES (1)");
                inputs.put(input, empty);
                assertThatThrownBy(() -> call(CassandraOperation.EXECUTE, inputs))
                        .as(input + "=" + empty)
                        .isExactlyInstanceOf(CassandraConnectorException.class)
                        .hasMessageStartingWith("Input '" + input + "' is empty; leave it out");
            }
        }
        // absent: the defaults
        assertThat(call(CassandraOperation.SELECT, in("statement", select))).containsEntry("count", 1);
    }

    @Test
    void aSessionWithoutTlsOnLoopbackConnectsWithoutTheInsecureTransportOptIn() {
        CassandraConnectionProperties properties = TestCluster.properties();
        properties.setAllowInsecureTransport(false);
        properties.setContactPoints(
                List.of("127.0.0.1:" + TestCluster.container().getContactPoint().getPort()));
        try (CassandraSessionRegistry loopback =
                new CassandraSessionRegistry(Map.of("default", properties), Map.of())) {
            // the node the driver found is the loopback contact point: the evaluator leaves it to the policy
            assertThat(call(
                            new CassandraOperations(loopback),
                            CassandraOperation.SELECT,
                            in("statement", "SELECT release_version FROM system.local", "resultFormat", "SINGLE_ROW")))
                    .containsEntry("count", 1);
        }
    }

    @Test
    void aTimeoutAboveOneHourIsRefused() {
        assertThatThrownBy(() -> call(
                        CassandraOperation.SELECT, in("statement", "SELECT now() FROM system.local", "timeout", 3601)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'timeout' must be at most 3600 seconds (one hour)");
    }

    // ------------------------------------------------------------------ review round 2

    @Test
    void aNullPositionalValueFromAnArrayStoresCqlNull() {
        ddl("CREATE TABLE IF NOT EXISTS null_positional (k text PRIMARY KEY, v text)");

        call(
                CassandraOperation.EXECUTE,
                in("statement", "INSERT INTO null_positional (k, v) VALUES (?, ?)", "values", new Object[] {"k", null
                }));

        var row = admin.execute("SELECT k, v FROM " + keyspace + ".null_positional WHERE k = 'k'")
                .one();
        assertThat(row).isNotNull();
        assertThat(row.isNull("v")).isTrue();
    }

    @Test
    void aNullInACollectionParameterFailsWithItsPositionBeforeAnythingIsWritten() {
        ddl("CREATE TABLE IF NOT EXISTS null_elements (k text PRIMARY KEY, l list<int>, m map<text, int>)");

        assertThatThrownBy(() -> call(
                        CassandraOperation.EXECUTE,
                        in(
                                "statement",
                                "INSERT INTO null_elements (k, l) VALUES ('a', :l)",
                                "l",
                                java.util.Arrays.asList(1, null))))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'l[1]' is null; CQL collections cannot hold null");
        Map<String, Object> nullValue = new java.util.HashMap<>();
        nullValue.put("x", null);
        assertThatThrownBy(() -> call(
                        CassandraOperation.EXECUTE,
                        in("statement", "INSERT INTO null_elements (k, m) VALUES ('a', :m)", "m", nullValue)))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("'m{entry 0} value' is null; CQL collections cannot hold null");
        assertThat(admin.execute("SELECT k FROM " + keyspace + ".null_elements").all())
                .isEmpty();
    }

    @Test
    void anLwtUpdateAfterAnLwtInsertOfTheSameRowIsSeenRightAfter() {
        // both writes are lightweight transactions: their Paxos timestamps are ordered, whatever the clocks of client
        // and server (a plain UPDATE after the LWT INSERT could lose to it, see "Write semantics")
        ddl("CREATE TABLE IF NOT EXISTS lwt_status (id text PRIMARY KEY, status text)");
        String claim = "INSERT INTO lwt_status (id, status) VALUES (:id, 'RECEIVED') IF NOT EXISTS";
        String mark = "UPDATE lwt_status SET status = 'STORED' WHERE id = :id IF status = 'RECEIVED'";

        assertThat(call(
                        CassandraOperation.LWT,
                        in("statement", claim, "id", "e1", "serialConsistencyLevel", "LOCAL_SERIAL")))
                .containsEntry("applied", true);
        assertThat(call(
                        CassandraOperation.LWT,
                        in("statement", mark, "id", "e1", "serialConsistencyLevel", "LOCAL_SERIAL")))
                .containsEntry("applied", true);
        assertThat(admin.execute("SELECT status FROM " + keyspace + ".lwt_status WHERE id = 'e1'")
                        .one()
                        .getString(0))
                .isEqualTo("STORED");
        // marking again is not applied and reports the current status: the status only moves forward
        Map<String, Object> again = call(
                CassandraOperation.LWT, in("statement", mark, "id", "e1", "serialConsistencyLevel", "LOCAL_SERIAL"));
        assertThat(again).containsEntry("applied", false);
        assertThat(again.get("existing")).isEqualTo(Map.of("status", "STORED"));
    }
}
