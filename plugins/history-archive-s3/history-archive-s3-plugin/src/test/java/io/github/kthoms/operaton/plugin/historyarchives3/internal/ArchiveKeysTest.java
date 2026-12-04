/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** An id becomes part of an S3 object key: nothing that changes the key's structure gets through. */
class ArchiveKeysTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", "a/b", "/a", "a/", "..", "../x", "a..b", "x/../y"})
    void refusesIdsThatAreBlankOrChangeTheKey(String id) {
        assertThatThrownBy(() -> ArchiveKeys.requireValid(id)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsEngineIds() {
        assertThat(ArchiveKeys.requireValid("1b2c3d4e-0000-11ee-9a8b-0242ac110002"))
                .isEqualTo("1b2c3d4e-0000-11ee-9a8b-0242ac110002");
        assertThat(ArchiveKeys.requireValid("a.b")).isEqualTo("a.b");
    }
}
