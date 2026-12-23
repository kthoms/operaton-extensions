/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.ForeignBpmnError;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.ForeignEngineException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.ForeignSpecialException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.OperatonEngineException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.OperatonSpecialException;
import java.io.IOException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

class ExceptionsTest {

    @BeforeAll
    static void register() {
        Exceptions.register(
                ForeignEngineException.class,
                OperatonEngineException.class,
                (source, message, cause) -> new ForeignEngineException(message, cause),
                (source, message, cause) -> new OperatonEngineException(message, cause));
        Exceptions.register(
                ForeignBpmnError.class,
                BpmnError.class,
                (source, message, cause) -> new ForeignBpmnError(source.getErrorCode(), message, cause),
                (source, message, cause) -> new BpmnError(source.getErrorCode(), message, cause));
    }

    @Test
    void engineExceptionMapsKeepingMessageCauseAndStackTrace() {
        OperatonEngineException original = new OperatonEngineException("boom", null);

        RuntimeException mapped = Exceptions.toForeign(original);

        assertThat(mapped).isExactlyInstanceOf(ForeignEngineException.class);
        assertThat(mapped).hasMessage("boom");
        assertThat(mapped.getCause()).isSameAs(original);
        assertThat(mapped.getStackTrace()).isEqualTo(original.getStackTrace());

        ForeignEngineException foreign = new ForeignEngineException("back", null);
        Exception back = Exceptions.toOperaton(foreign);
        assertThat(back).isExactlyInstanceOf(OperatonEngineException.class).hasMessage("back");
        assertThat(back.getCause()).isSameAs(foreign);
        assertThat(back.getStackTrace()).isEqualTo(foreign.getStackTrace());
    }

    @Test
    void unmappedEngineSubclassMapsToNearestSuperclass() {
        OperatonSpecialException special = new OperatonSpecialException("special");

        RuntimeException mapped = Exceptions.toForeign(special);

        assertThat(mapped).isExactlyInstanceOf(ForeignEngineException.class).hasMessage("special");
        assertThat(mapped.getCause()).isSameAs(special);

        Exception back = Exceptions.toOperaton(new ForeignSpecialException("fspecial"));
        assertThat(back).isExactlyInstanceOf(OperatonEngineException.class).hasMessage("fspecial");
    }

    @Test
    void userExceptionPassesThroughUnchanged() {
        IllegalStateException plain = new IllegalStateException("mine");
        class UserException extends OperatonEngineException {
            UserException() {
                super("user", null);
            }
        }
        UserException user = new UserException();

        assertThat(Exceptions.toForeign(plain)).isSameAs(plain);
        assertThat(Exceptions.toOperaton(plain)).isSameAs(plain);
        // declared outside the engine package of the mapped superclass: a user's own type
        assertThat(Exceptions.toForeign(user)).isSameAs(user);
    }

    @Test
    void checkedExceptionPassesThroughUnchanged() {
        IOException checked = new IOException("io");

        assertThat(Exceptions.toOperaton(checked)).isSameAs(checked);
    }

    @Test
    void foreignBpmnErrorMapsToOperatonBpmnErrorWithCodeAndMessage() {
        ForeignBpmnError foreign = new ForeignBpmnError("E42", "no stock");

        Exception mapped = Exceptions.toOperaton(foreign);

        assertThat(mapped).isExactlyInstanceOf(BpmnError.class);
        assertThat(((BpmnError) mapped).getErrorCode()).isEqualTo("E42");
        assertThat(mapped).hasMessage("no stock");
        assertThat(mapped.getCause()).isSameAs(foreign);

        RuntimeException back = Exceptions.toForeign((BpmnError) mapped);
        assertThat(back).isExactlyInstanceOf(ForeignBpmnError.class);
        assertThat(((ForeignBpmnError) back).getErrorCode()).isEqualTo("E42");
    }

    @Test
    void registeringAnExceptionPairTwiceFails() {
        assertThatThrownBy(() -> Exceptions.register(
                        ForeignEngineException.class,
                        OperatonEngineException.class,
                        (source, message, cause) -> new ForeignEngineException(message, cause),
                        (source, message, cause) -> new OperatonEngineException(message, cause)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("exception mapping registered twice for " + ForeignEngineException.class.getName());
    }
}
