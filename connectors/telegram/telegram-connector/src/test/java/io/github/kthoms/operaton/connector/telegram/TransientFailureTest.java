/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.telegram.inbound.UpdateDispatcher;
import java.io.IOException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;

/** Which failures count as temporary. */
class TransientFailureTest {

    @Test
    void optimisticLockingAndTransientDatabaseFailuresAreTemporaryAnywhereInTheCauseChain() {
        assertThat(UpdateDispatcher.isTransient(new OptimisticLockingException("x")))
                .isTrue();
        assertThat(UpdateDispatcher.isTransient(new ProcessEngineException("wrapped", new SQLTransientException("t"))))
                .isTrue();
        assertThat(UpdateDispatcher.isTransient(
                        new RuntimeException("a", new IllegalStateException("b", new SQLRecoverableException("r")))))
                .isTrue();
    }

    @Test
    void otherFailuresAreNot() {
        assertThat(UpdateDispatcher.isTransient(new ProcessEngineException("no such process")))
                .isFalse();
        assertThat(UpdateDispatcher.isTransient(new RuntimeException(new IOException("x"))))
                .isFalse();
    }

    @Test
    void aCauseCycleDoesNotLoopForever() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);

        assertThat(UpdateDispatcher.isTransient(a)).isFalse();
    }
}
