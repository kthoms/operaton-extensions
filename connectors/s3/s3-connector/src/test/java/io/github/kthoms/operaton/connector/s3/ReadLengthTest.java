/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The read length of a size-limited download never overflows: the limit plus one, or a loud refusal. */
class ReadLengthTest {

    @Test
    void limitPlusOneWithinTheCeilingElseRefused() {
        long ceiling = S3StoreConfig.MAX_DOWNLOAD_BYTES_CEILING;
        assertThat(S3Store.readLength(1)).isEqualTo(2);
        assertThat(S3Store.readLength(1024)).isEqualTo(1025);
        assertThat(S3Store.readLength(ceiling)).isEqualTo((int) ceiling + 1).isPositive();
        for (long tooLarge : new long[] {ceiling + 1, Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, Long.MAX_VALUE}) {
            assertThatThrownBy(() -> S3Store.readLength(tooLarge))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(Long.toString(tooLarge));
        }
        for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
            assertThatThrownBy(() -> S3Store.readLength(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
