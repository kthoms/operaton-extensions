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
    void exceptionWithoutRegisteredSuperclassPassesThroughUnchanged() {
        IllegalStateException plain = new IllegalStateException("mine");

        assertThat(Exceptions.toForeign(plain)).isSameAs(plain);
        assertThat(Exceptions.toOperaton(plain)).isSameAs(plain);
    }

    @Test
    void userSubclassOfAnEngineExceptionIsWrappedInTheCounterpartBase() {
        class UserException extends OperatonEngineException {
            UserException() {
                super("user", null);
            }
        }
        UserException user = new UserException();

        RuntimeException mapped = Exceptions.toForeign(user);

        assertThat(mapped).isExactlyInstanceOf(ForeignEngineException.class).hasMessage("user");
        assertThat(mapped.getCause()).isSameAs(user);
        // and back: the user's own exception, identical
        assertThat(Exceptions.toOperaton(mapped)).isSameAs(user);
    }

    @Test
    void foreignSubclassRoundTripsThroughItsOperatonWrapper() {
        // the shape of bpm-data's GuardViolationException: an extension's own subclass of the engine base exception
        class ExtensionException extends ForeignEngineException {
            ExtensionException() {
                super("guard violated", null);
            }
        }
        ExtensionException original = new ExtensionException();

        RuntimeException wrapper = Exceptions.toOperaton(original);

        assertThat(wrapper).isExactlyInstanceOf(OperatonEngineException.class).hasMessage("guard violated");
        assertThat(wrapper.getCause()).isSameAs(original);
        assertThat(wrapper.getStackTrace()).isEqualTo(original.getStackTrace());
        assertThat(Exceptions.toForeign(wrapper)).isSameAs(original);
    }

    @Test
    void plainOperatonExceptionWithAForeignCauseIsNotUnwrapped() {
        ForeignEngineException foreignCause = new ForeignEngineException("cause", null);
        OperatonEngineException plain = new OperatonEngineException("plain", foreignCause);

        RuntimeException mapped = Exceptions.toForeign(plain);

        assertThat(mapped).isExactlyInstanceOf(ForeignEngineException.class).hasMessage("plain");
        assertThat(mapped).isNotSameAs(foreignCause);
        assertThat(mapped.getCause()).isSameAs(plain);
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
    void subclassOutsideTheEngineRootMapsToTheNearestRegisteredSuperclass() {
        class OutsideRoot extends OperatonNotAllowed {
            OutsideRoot() {
                super("outside", null);
            }
        }
        OutsideRoot outside = new OutsideRoot();

        RuntimeException mapped = Exceptions.toForeign(outside);

        assertThat(mapped).isExactlyInstanceOf(ForeignNotAllowed.class).hasMessage("outside");
        assertThat(mapped.getCause()).isSameAs(outside);
    }
}
