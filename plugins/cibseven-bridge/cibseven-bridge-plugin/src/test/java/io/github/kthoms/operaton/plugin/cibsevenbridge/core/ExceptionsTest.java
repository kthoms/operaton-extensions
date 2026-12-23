/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.ForeignEngineException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.ForeignSpecialException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.ForeignSuspended;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.foreign.exception.ForeignNotAllowed;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.OperatonEngineException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.OperatonSpecialException;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.OperatonSuspended;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.operaton.exception.OperatonNotAllowed;
import java.io.IOException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

class ExceptionsTest {

    @BeforeAll
    static void register() {
        String base = "io.github.kthoms.operaton.plugin.cibsevenbridge.core.fixture.";
        Exceptions.setEngineRoots(base + "foreign", base + "operaton");
        Exceptions.register(
                ForeignNotAllowed.class,
                OperatonNotAllowed.class,
                (source, message, cause) -> new ForeignNotAllowed(message, cause),
                (source, message, cause) -> new OperatonNotAllowed(message, cause));
        Exceptions.register(
                ForeignEngineException.class,
                OperatonEngineException.class,
                (source, message, cause) -> new ForeignEngineException(message, cause),
                (source, message, cause) -> new OperatonEngineException(message, cause));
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
    void uncheckedOverloadReturnsAnUncheckedException() {
        ForeignEngineException foreign = new ForeignEngineException("boom", null);
        RuntimeException mapped = Exceptions.toOperaton(foreign);
        RuntimeException plain = new IllegalStateException("plain");

        assertThat(mapped).isExactlyInstanceOf(OperatonEngineException.class).hasCause(foreign);
        assertThat(Exceptions.toOperaton(plain)).isSameAs(plain);
    }

    @Test
    void checkedExceptionPassesThroughUnchanged() {
        IOException checked = new IOException("io");

        assertThat(Exceptions.toOperaton(checked)).isSameAs(checked);
    }

    /** The real pair, registered by {@code HandwrittenRegistrations} through the generated registrations. */
    @Test
    void foreignBpmnErrorMapsToOperatonBpmnErrorWithCodeAndMessage() {
        org.cibseven.bpm.engine.delegate.BpmnError foreign =
                new org.cibseven.bpm.engine.delegate.BpmnError("E42", "no stock");

        Exception mapped = Exceptions.toOperaton(foreign);

        assertThat(mapped).isExactlyInstanceOf(BpmnError.class);
        assertThat(((BpmnError) mapped).getErrorCode()).isEqualTo("E42");
        assertThat(mapped).hasMessage("no stock");
        assertThat(mapped.getCause()).isSameAs(foreign);

        RuntimeException back = Exceptions.toForeign((BpmnError) mapped);
        assertThat(back).isExactlyInstanceOf(org.cibseven.bpm.engine.delegate.BpmnError.class);
        assertThat(((org.cibseven.bpm.engine.delegate.BpmnError) back).getErrorCode())
                .isEqualTo("E42");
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

    @Test
    void engineSubclassInParentPackageOfRegisteredSuperclassMaps() {
        // shape of SuspendedEntityInteractionException extends exception.NotAllowedException
        OperatonSuspended suspended = new OperatonSuspended("suspended");

        RuntimeException mapped = Exceptions.toForeign(suspended);

        assertThat(mapped).isExactlyInstanceOf(ForeignNotAllowed.class).hasMessage("suspended");
        assertThat(mapped.getCause()).isSameAs(suspended);
        assertThat(Exceptions.toOperaton(new ForeignSuspended("fs")))
                .isExactlyInstanceOf(OperatonNotAllowed.class)
                .hasMessage("fs");
    }

    @Test
    void subclassOutsideTheEngineRootPassesThrough() {
        class OutsideRoot extends OperatonNotAllowed {
            OutsideRoot() {
                super("outside", null);
            }
        }
        OutsideRoot outside = new OutsideRoot();

        assertThat(Exceptions.toForeign(outside)).isSameAs(outside);
    }
}
