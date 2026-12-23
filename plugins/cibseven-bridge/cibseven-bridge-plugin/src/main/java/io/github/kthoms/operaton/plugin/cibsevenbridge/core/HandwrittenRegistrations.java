/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import org.cibseven.bpm.engine.ProcessEngineException;
import org.cibseven.bpm.engine.authorization.Permissions;
import org.cibseven.bpm.engine.authorization.Resources;
import org.cibseven.bpm.engine.delegate.BpmnError;

/**
 * The mappings of the hand-written types, called at the end of the generated {@code Registrations.registerAll()}.
 *
 * <ul>
 *   <li>typed values, variable maps and value types ({@link Values}), BPMN, CMMN and DMN models ({@link Models});
 *   <li>the engine's base exception and {@code BpmnError} (error code and error message kept), and the error code of
 *       every engine exception pair ({@link Exceptions#addStateCopier});
 *   <li>the enums {@code Permissions} and {@code Resources}, by constant name.
 * </ul>
 *
 * <p>The other hand-written exceptions of the public API ({@code AuthorizationException}, {@code ParseException}, ...)
 * are declarations only (no extension references their members) and are not registered: an Operaton one translates
 * to the nearest registered superclass ({@code ProcessEngineException}, or {@code BadUserRequestException} for
 * {@code MigrationPlanValidationException}) with its message.
 */
public final class HandwrittenRegistrations {

    private HandwrittenRegistrations() {}

    public static void registerAll() {
        Values.registerAll();
        Models.registerAll();

        Exceptions.register(
                ProcessEngineException.class,
                org.operaton.bpm.engine.ProcessEngineException.class,
                (source, message, cause) -> new ProcessEngineException(message, cause),
                (source, message, cause) -> new org.operaton.bpm.engine.ProcessEngineException(message, cause));
        Exceptions.register(
                BpmnError.class,
                org.operaton.bpm.engine.delegate.BpmnError.class,
                (source, message, cause) -> message == null
                        ? new BpmnError(source.getErrorCode(), cause)
                        : new BpmnError(source.getErrorCode(), message, cause),
                (source, message, cause) -> message == null
                        ? new org.operaton.bpm.engine.delegate.BpmnError(source.getErrorCode(), cause)
                        : new org.operaton.bpm.engine.delegate.BpmnError(source.getErrorCode(), message, cause));
        Exceptions.addStateCopier(HandwrittenRegistrations::copyCode);

        Bridge.register(
                Permissions.class,
                org.operaton.bpm.engine.authorization.Permissions.class,
                o -> Permissions.valueOf(((Enum<?>) o).name()),
                f -> org.operaton.bpm.engine.authorization.Permissions.valueOf(((Enum<?>) f).name()));
        Bridge.register(
                Resources.class,
                org.operaton.bpm.engine.authorization.Resources.class,
                o -> Resources.valueOf(((Enum<?>) o).name()),
                f -> org.operaton.bpm.engine.authorization.Resources.valueOf(((Enum<?>) f).name()));
    }

    /** Copies the error code between the engines' base exceptions (generated pairs build without it). */
    private static void copyCode(RuntimeException source, RuntimeException result) {
        if (source instanceof org.operaton.bpm.engine.ProcessEngineException operaton
                && result instanceof ProcessEngineException foreign) {
            foreign.setCode(operaton.getCode());
        } else if (source instanceof ProcessEngineException foreign
                && result instanceof org.operaton.bpm.engine.ProcessEngineException operaton) {
            operaton.setCode(foreign.getCode());
        }
    }
}
