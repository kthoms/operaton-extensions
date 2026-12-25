/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The annotated CSV of {@code /api/v2/query}, as InfluxDB 2.7 writes it. */
class FluxCsvTest {

    private static final String TWO_TABLES = "#datatype,string,long,dateTime:RFC3339,double,string\r\n"
            + ",result,table,_time,_value,host\r\n"
            + ",_result,0,2026-01-31T12:00:00.123456789Z,1.5,a\r\n"
            + ",_result,0,2026-01-31T12:00:01Z,,a\r\n"
            + "\r\n"
            + "#datatype,string,long,string,boolean,unsignedLong,long\r\n"
            + ",result,table,name,flag,big,n\r\n"
            + ",_result,1,\"he said \"\"hi\"\"\r\nthere, ok\",true,18446744073709551615,-7\r\n"
            + "\r\n";

    @Test
    void readsEveryTableWithTypedValues() {
        FluxCsv.Rows rows = FluxCsv.parse(TWO_TABLES, 100, false);

        assertThat(rows.truncated()).isFalse();
        assertThat(rows.rows()).hasSize(3);
        assertThat(rows.rows().get(0))
                .containsEntry("result", "_result")
                .containsEntry("table", 0L)
                .containsEntry("_time", Instant.parse("2026-01-31T12:00:00.123456789Z"))
                .containsEntry("_value", 1.5)
                .containsEntry("host", "a");
        assertThat(rows.rows().get(1)).containsEntry("_value", null);
        assertThat(rows.rows().get(2))
                .containsEntry("name", "he said \"hi\"\nthere, ok")
                .containsEntry("flag", true)
                .containsEntry("big", new BigInteger("18446744073709551615"))
                .containsEntry("n", -7L);
    }

    @Test
    void anEmptyAnswerHasNoRows() {
        assertThat(FluxCsv.parse("", 10, false).rows()).isEmpty();
        assertThat(FluxCsv.parse("\r\n", 10, false).rows()).isEmpty();
    }

    @Test
    void theRowLimitFailsOrTruncatesAtTheBoundary() {
        assertThat(FluxCsv.parse(TWO_TABLES, 3, false).rows()).hasSize(3);
        assertThatThrownBy(() -> FluxCsv.parse(TWO_TABLES, 2, false))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("more than 2 rows");
        FluxCsv.Rows cut = FluxCsv.parse(TWO_TABLES, 2, true);
        assertThat(cut.rows()).hasSize(2);
        assertThat(cut.truncated()).isTrue();
        assertThat(FluxCsv.parse(TWO_TABLES, 1, true).rows()).hasSize(1);
    }

    @Test
    void anErrorInsideTheStreamFailsTheCallWithoutItsText() {
        String error = "#datatype,string,string\r\n,error,reference\r\n,runtime error: secretDetail,897\r\n";
        assertThatThrownBy(() -> FluxCsv.parse(error, 10, false))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("reported an error")
                .hasMessageNotContaining("secretDetail");
    }

    @Test
    void malformedAnswersFailLoudlyWithoutTheirValues() {
        String badNumber = "#datatype,string,long\r\n,result,n\r\n,_result,notANumber\r\n";
        assertThatThrownBy(() -> FluxCsv.parse(badNumber, 10, false))
                .isInstanceOf(InfluxdbException.class)
                .hasMessageContaining("column type long")
                .hasMessageNotContaining("notANumber");
        String shortRow = "#datatype,string,long\r\n,result,n\r\n,_result\r\n";
        assertThatThrownBy(() -> FluxCsv.parse(shortRow, 10, false)).hasMessageContaining("cells");
        assertThatThrownBy(() -> FluxCsv.parse(",a\r\n,\"unclosed\r\n", 10, false))
                .hasMessageContaining("not closed");
        String badBool = "#datatype,string,boolean\r\n,result,b\r\n,_result,yes\r\n";
        assertThatThrownBy(() -> FluxCsv.parse(badBool, 10, false)).hasMessageContaining("boolean");
        String badTime = "#datatype,string,dateTime:RFC3339\r\n,result,t\r\n,_result,yesterday\r\n";
        assertThatThrownBy(() -> FluxCsv.parse(badTime, 10, false)).hasMessageContaining("dateTime");
    }

    @Test
    void specialDoublesAndUnknownTypesAreRead() {
        String csv = "#datatype,string,double,double,double,duration\n,result,a,b,c,d\n,_result,+Inf,-Inf,NaN,1h\n";
        assertThat(FluxCsv.parse(csv, 10, false).rows().get(0))
                .containsEntry("a", Double.POSITIVE_INFINITY)
                .containsEntry("b", Double.NEGATIVE_INFINITY)
                .containsEntry("d", "1h");
        assertThat((Double) FluxCsv.parse(csv, 10, false).rows().get(0).get("c"))
                .isNaN();
    }
}
