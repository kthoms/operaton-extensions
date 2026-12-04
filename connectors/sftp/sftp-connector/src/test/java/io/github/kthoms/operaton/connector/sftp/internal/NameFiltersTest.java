/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorException;
import io.github.kthoms.operaton.connector.sftp.SftpResults.Entry;
import io.github.kthoms.operaton.connector.sftp.SftpResults.EntryType;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class NameFiltersTest {

    private static Entry entry(String relative) {
        return new Entry(
                relative.substring(relative.lastIndexOf('/') + 1),
                "/in/" + relative,
                relative,
                EntryType.FILE,
                1,
                null,
                "644");
    }

    @Test
    void globMatchesTheNameOrTheRelativePath() {
        Predicate<Entry> csv = NameFilters.of("orders-*.csv", null);
        assertThat(csv.test(entry("orders-1.csv"))).isTrue();
        assertThat(csv.test(entry("orders-1.csv.part"))).isFalse();
        assertThat(csv.test(entry("sub/orders-1.csv"))).isTrue();
        Predicate<Entry> path = NameFilters.of("sub/*.{csv,txt}", null);
        assertThat(path.test(entry("sub/a.txt"))).isTrue();
        assertThat(path.test(entry("other/a.txt"))).isFalse();
        assertThat(path.test(entry("sub/deep/a.txt"))).isFalse();
        assertThat(NameFiltersHolder.of("**/a?.[0-9]").test(entry("x/y/ab.5"))).isTrue();
        assertThat(NameFiltersHolder.of("**/a?.[!0-9]").test(entry("x/y/ab.5"))).isFalse();
    }

    @Test
    void regexMustMatchTheWholeNameAndCombinesWithGlob() {
        Predicate<Entry> both = NameFilters.of("*.csv", "order-\\d+\\.csv");
        assertThat(both.test(entry("order-12.csv"))).isTrue();
        assertThat(both.test(entry("xorder-12.csv"))).isFalse();
        assertThat(NameFilters.of(null, null).test(entry("anything"))).isTrue();
    }

    @Test
    void invalidPatternsFailLoudly() {
        assertThatThrownBy(() -> NameFilters.of("a{b", null)).isInstanceOf(SftpConnectorException.class);
        assertThatThrownBy(() -> NameFilters.of("a[b", null)).isInstanceOf(SftpConnectorException.class);
        assertThatThrownBy(() -> NameFilters.of(null, "(")).hasMessageContaining("not a valid regular expression");
    }

    private static final class NameFiltersHolder {
        static Predicate<Entry> of(String glob) {
            return NameFilters.of(glob, null);
        }
    }
}
