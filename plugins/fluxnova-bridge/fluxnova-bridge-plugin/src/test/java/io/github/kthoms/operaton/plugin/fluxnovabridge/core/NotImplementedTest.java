/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NotImplementedTest {

    interface RuntimeService {}

    @Test
    void messageFormat() {
        UnsupportedOperationException e = NotImplemented.of(RuntimeService.class, "foo");

        assertThat(e).hasMessage("not implemented in the Fluxnova 7 bridge: RuntimeService#foo");
    }
}
