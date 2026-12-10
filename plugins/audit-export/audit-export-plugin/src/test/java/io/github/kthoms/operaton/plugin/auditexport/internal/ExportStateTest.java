/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.auditexport.AuditExportException;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class ExportStateTest {

    @Test
    void roundTripsWindowAndHorizonCountsIncludingUnknownEntries() {
        ExportState state = new ExportState(
                1_765_000_000_000L,
                6_000,
                Map.of(294_166_646L, 3L, 294_166_648L, 0L),
                450_000,
                Map.of(3_922_221L, 12L, 3_922_222L, ExportState.UNKNOWN, 3_922_223L, 0L));

        String text = state.serialize();

        assertThat(text).isEqualTo("3|1765000000000|6000|294166646|3,,0|450000|3922221|c,,0");
        assertThat(ExportState.parse(text)).isEqualTo(state);
    }

    @Test
    void readsTheEarlierFormsWithoutAHorizon() {
        ExportState v2 = ExportState.parse("2|1765000000000|6000|294166646|3,,0");
        assertThat(v2.horizonSliceMillis()).isZero();
        assertThat(v2.horizon()).isEmpty();
        assertThat(v2.count(294_166_646L)).isEqualTo(3);

        ExportState cursor = ExportState.parse("1765000000000|some-id");
        assertThat(cursor.watermark()).isEqualTo(1_765_000_000_000L);
        assertThat(cursor.horizon()).isEmpty();
    }

    @Test
    void anEmptyStateRoundTrips() {
        ExportState empty = new ExportState(0, 1, Map.of());
        assertThat(empty.serialize()).isEqualTo("3|0|1|||0||");
        assertThat(ExportState.parse(empty.serialize())).isEqualTo(empty);
    }

    @Test
    void theLargestRealisticStateFitsThePropertyColumn() {
        // 1 ms re-check slices (overlap of 10 ms) give the longest slice numbers; 21 re-check and 9 horizon slices of
        // up to 2 billion rows each (6 base-36 digits), a watermark in the year 2100
        long watermark = 4_102_444_800_000L;
        TreeMap<Long, Long> counts = new TreeMap<>();
        for (long s = watermark - 20; s <= watermark; s++) {
            counts.put(s, 2_000_000_000L);
        }
        TreeMap<Long, Long> horizon = new TreeMap<>();
        long size = 10_800_000;
        for (long j = 0; j < 9; j++) {
            horizon.put(watermark / size - 9 + j, 2_000_000_000L);
        }
        String text = new ExportState(watermark, 1, counts, size, horizon).serialize();
        assertThat(text).hasSizeLessThanOrEqualTo(ExportState.MAX_TEXT);
    }

    @Test
    void addToHorizonLeavesUnknownAndUntrackedSlicesAlone() {
        ExportState state = new ExportState(0, 1, Map.of(), 10, Map.of(1L, 5L, 2L, ExportState.UNKNOWN));
        ExportState next = state.addToHorizon(1, 2).addToHorizon(2, 2).addToHorizon(7, 2);
        assertThat(next.horizon()).containsExactlyInAnyOrderEntriesOf(Map.of(1L, 7L, 2L, ExportState.UNKNOWN));
    }

    @Test
    void alignHorizonDropsOldSlicesAndFillsNewOnes() {
        ExportState state = new ExportState(0, 1, Map.of(), 10, Map.of(1L, 5L, 2L, 6L));
        assertThat(state.alignHorizon(2, 4, 0).horizon())
                .containsExactlyEntriesOf(new TreeMap<>(Map.of(2L, 6L, 3L, 0L, 4L, 0L)));
        assertThat(state.alignHorizon(2, 3, ExportState.UNKNOWN).horizon().get(3L))
                .isEqualTo(ExportState.UNKNOWN);
    }

    @Test
    void aCorruptStateFailsLoudly() {
        assertThatThrownBy(() -> ExportState.parse("3|x|1|||0||")).isInstanceOf(AuditExportException.class);
        assertThatThrownBy(() -> ExportState.parse("9|1|1|||0||")).isInstanceOf(AuditExportException.class);
        assertThatThrownBy(() -> ExportState.parse(null)).isInstanceOf(AuditExportException.class);
    }
}
