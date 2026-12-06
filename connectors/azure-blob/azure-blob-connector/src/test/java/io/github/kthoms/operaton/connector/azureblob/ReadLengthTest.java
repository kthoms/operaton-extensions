/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The read length of a size-limited download never overflows: the limit plus one, or a loud refusal. */
class ReadLengthTest {

    @Test
    void limitPlusOneWithinTheCeilingElseRefused() {
        long ceiling = AzureBlobStoreConfig.MAX_DOWNLOAD_BYTES_CEILING;
        assertThat(AzureBlobStore.readLength(1)).isEqualTo(2);
        assertThat(AzureBlobStore.readLength(1024)).isEqualTo(1025);
        assertThat(AzureBlobStore.readLength(ceiling))
                .isEqualTo((int) ceiling + 1)
                .isPositive();
        for (long tooLarge : new long[] {ceiling + 1, Integer.MAX_VALUE, Integer.MAX_VALUE + 1L, Long.MAX_VALUE}) {
            assertThatThrownBy(() -> AzureBlobStore.readLength(tooLarge))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(Long.toString(tooLarge));
        }
        for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
            assertThatThrownBy(() -> AzureBlobStore.readLength(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
