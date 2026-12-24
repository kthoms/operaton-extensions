/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.registrations.OkRegistrations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RegistrationsLoadingTest {

    private static final String PKG = "io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.registrations.";

    @BeforeEach
    @AfterEach
    void reset() {
        Bridge.resetRegistrationsForTests();
    }

    @Test
    void absentRegistrationsClassIsTolerated() {
        assertThatCode(() -> Bridge.ensureRegistered(PKG + "DoesNotExist")).doesNotThrowAnyException();
        assertThatCode(Bridge::ensureRegistered).doesNotThrowAnyException();
    }

    @Test
    void registerAllRunsOnceAndReentrantConversionDoesNotRunItAgain() {
        int before = OkRegistrations.CALLS.get();

        Bridge.ensureRegistered(PKG + "OkRegistrations");
        Bridge.ensureRegistered(PKG + "OkRegistrations");

        assertThat(OkRegistrations.CALLS.get()).isEqualTo(before + 1);
    }

    @Test
    void registerAllFailurePropagatesWithCauseAndIsRecorded() {
        assertThatThrownBy(() -> Bridge.ensureRegistered(PKG + "ThrowingRegistrations"))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("registration boom");

        // later calls, through any entry point, fail the same way
        assertThatThrownBy(Bridge::ensureRegistered)
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Bridge.toOperaton("x", Integer.class))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("registration boom");
    }

    @Test
    void failingStaticInitializerIsWrappedAndRecorded() {
        assertThatThrownBy(() -> Bridge.ensureRegistered(PKG + "BadInitRegistrations"))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(LinkageError.class)
                .hasRootCauseMessage("static init boom");

        assertThatThrownBy(Bridge::ensureRegistered)
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(LinkageError.class);
    }
}
