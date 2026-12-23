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
 * <p>The hand-written engine exceptions with an Operaton counterpart are registered with their state (see
 * {@code registerEngineExceptions}); the rest translate to the nearest registered superclass with their message.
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
        registerEngineExceptions();
        registerNotYetMapped();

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

    /**
     * The hand-written engine exceptions with an Operaton counterpart, keeping message, cause and state. Not registered:
     * {@code AuthenticationException} (Operaton's keeps no user id, so the message cannot be rebuilt) and
     * {@code BpmnParseException} (its {@code Element} is not converted yet); an Operaton one of those maps to the
     * nearest registered superclass, {@code ProcessEngineException}, with its message.
     */
    @SuppressWarnings("unchecked")
    private static void registerEngineExceptions() {
        Bridge.registerValue(
                org.cibseven.bpm.engine.authorization.MissingAuthorization.class,
                org.operaton.bpm.engine.authorization.MissingAuthorization.class,
                o -> {
                    var m = (org.operaton.bpm.engine.authorization.MissingAuthorization) o;
                    return new org.cibseven.bpm.engine.authorization.MissingAuthorization(
                            m.getViolatedPermissionName(), m.getResourceType(), m.getResourceId());
                },
                f -> {
                    var m = (org.cibseven.bpm.engine.authorization.MissingAuthorization) f;
                    return new org.operaton.bpm.engine.authorization.MissingAuthorization(
                            m.getViolatedPermissionName(), m.getResourceType(), m.getResourceId());
                });
        Exceptions.register(
                org.cibseven.bpm.engine.TaskAlreadyClaimedException.class,
                org.operaton.bpm.engine.TaskAlreadyClaimedException.class,
                (source, message, cause) -> withCause(
                        new org.cibseven.bpm.engine.TaskAlreadyClaimedException(
                                source.getTaskId(), source.getTaskAssignee()),
                        cause),
                (source, message, cause) -> withCause(
                        new org.operaton.bpm.engine.TaskAlreadyClaimedException(
                                source.getTaskId(), source.getTaskAssignee()),
                        cause));
        Exceptions.register(
                org.cibseven.bpm.engine.MismatchingMessageCorrelationException.class,
                org.operaton.bpm.engine.MismatchingMessageCorrelationException.class,
                (source, message, cause) ->
                        withCause(new org.cibseven.bpm.engine.MismatchingMessageCorrelationException(message), cause),
                (source, message, cause) ->
                        withCause(new org.operaton.bpm.engine.MismatchingMessageCorrelationException(message), cause));
        Exceptions.register(
                org.cibseven.bpm.engine.AuthorizationException.class,
                org.operaton.bpm.engine.AuthorizationException.class,
                (source, message, cause) -> withCause(foreignAuthorization(source, message), cause),
                (source, message, cause) -> withCause(operatonAuthorization(source, message), cause));
        Exceptions.register(
                org.cibseven.bpm.engine.ClassLoadingException.class,
                org.operaton.bpm.engine.ClassLoadingException.class,
                (source, message, cause) ->
                        new org.cibseven.bpm.engine.ClassLoadingException(message, source.getClassName(), cause),
                (source, message, cause) ->
                        new org.operaton.bpm.engine.ClassLoadingException(message, source.getClassName(), cause));
        Exceptions.register(
                org.cibseven.bpm.engine.WrongDbException.class,
                org.operaton.bpm.engine.WrongDbException.class,
                (source, message, cause) -> withCause(
                        new org.cibseven.bpm.engine.WrongDbException(
                                message, source.getLibraryVersion(), source.getDbVersion()),
                        cause),
                (source, message, cause) -> withCause(
                        new org.operaton.bpm.engine.WrongDbException(
                                message, source.getLibraryVersion(), source.getDbVersion()),
                        cause));
        Exceptions.register(
                org.cibseven.bpm.engine.ParseException.class,
                org.operaton.bpm.engine.ParseException.class,
                (source, message, cause) -> withCause(foreignParse(source, message), cause),
                (source, message, cause) -> withCause(operatonParse(source, message), cause));
        Exceptions.register(
                org.cibseven.bpm.engine.migration.MigratingProcessInstanceValidationException.class,
                org.operaton.bpm.engine.migration.MigratingProcessInstanceValidationException.class,
                (source, message, cause) -> withCause(
                        new org.cibseven.bpm.engine.migration.MigratingProcessInstanceValidationException(
                                message,
                                Bridge.toForeign(
                                        source.getValidationReport(),
                                        org.cibseven.bpm.engine.migration.MigratingProcessInstanceValidationReport
                                                .class)),
                        cause),
                (source, message, cause) -> withCause(
                        new org.operaton.bpm.engine.migration.MigratingProcessInstanceValidationException(
                                message,
                                Bridge.toOperaton(
                                        source.getValidationReport(),
                                        org.operaton.bpm.engine.migration.MigratingProcessInstanceValidationReport
                                                .class)),
                        cause));
        Exceptions.register(
                org.cibseven.bpm.engine.migration.MigrationPlanValidationException.class,
                org.operaton.bpm.engine.migration.MigrationPlanValidationException.class,
                (source, message, cause) -> withCause(
                        new org.cibseven.bpm.engine.migration.MigrationPlanValidationException(
                                message,
                                Bridge.toForeign(
                                        source.getValidationReport(),
                                        org.cibseven.bpm.engine.migration.MigrationPlanValidationReport.class)),
                        cause),
                (source, message, cause) -> withCause(
                        new org.operaton.bpm.engine.migration.MigrationPlanValidationException(
                                message,
                                Bridge.toOperaton(
                                        source.getValidationReport(),
                                        org.operaton.bpm.engine.migration.MigrationPlanValidationReport.class)),
                        cause));
    }

    /**
     * Hand-written foreign types that generated members convert to or from but that no task has mapped yet (later
     * tasks replace an entry here with the real mapping). Registered so that such a conversion, and an object of the
     * Operaton type passing an {@code Object} slot, fails with {@link NotImplemented} naming the type, instead of a
     * missing-mapping error or an Operaton object leaking to the foreign side unconverted.
     */
    static final java.util.List<Class<?>> NOT_YET_MAPPED = java.util.List.of(
            org.cibseven.bpm.engine.ProcessEngineConfiguration.class,
            org.cibseven.bpm.engine.identity.Picture.class,
            org.cibseven.bpm.engine.management.TableMetaData.class,
            org.cibseven.bpm.engine.management.TablePage.class,
            org.cibseven.bpm.engine.repository.DiagramLayout.class,
            org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class,
            org.cibseven.bpm.engine.impl.cmmn.model.CmmnActivity.class,
            org.cibseven.bpm.engine.impl.pvm.process.ActivityImpl.class,
            org.cibseven.bpm.engine.impl.pvm.process.ScopeImpl.class,
            org.cibseven.bpm.engine.impl.pvm.process.TransitionImpl.class,
            org.cibseven.bpm.engine.impl.util.xml.Element.class,
            org.cibseven.bpm.engine.impl.interceptor.CommandContext.class,
            org.cibseven.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class,
            org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class);

    private static void registerNotYetMapped() {
        for (Class<?> foreign : NOT_YET_MAPPED) {
            String operatonName = "org.operaton" + foreign.getName().substring("org.cibseven".length());
            Class<?> operaton;
            try {
                operaton = Class.forName(operatonName, false, HandwrittenRegistrations.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(
                        "no Operaton counterpart " + operatonName + " for " + foreign.getName(), e);
            }
            Bridge.register(
                    foreign,
                    operaton,
                    o -> {
                        throw NotImplemented.of(foreign, "<conversion from " + operaton.getName() + ">");
                    },
                    f -> {
                        throw NotImplemented.of(foreign, "<conversion to " + operaton.getName() + ">");
                    });
        }
    }

    /**
     * An AuthorizationException's message depends on the constructor (one missing authorization or a list): the one
     * whose message equals the source's is used, so message and state both survive; none matching fails loudly.
     */
    @SuppressWarnings("unchecked")
    private static org.cibseven.bpm.engine.AuthorizationException foreignAuthorization(
            org.operaton.bpm.engine.AuthorizationException source, String message) {
        if (source.getUserId() == null) {
            return new org.cibseven.bpm.engine.AuthorizationException(message);
        }
        java.util.List<org.cibseven.bpm.engine.authorization.MissingAuthorization> missing = Bridge.toForeign(
                new java.util.ArrayList<>(source.getMissingAuthorizations()),
                java.util.List.class,
                org.cibseven.bpm.engine.authorization.MissingAuthorization.class);
        java.util.List<org.cibseven.bpm.engine.AuthorizationException> candidates = new java.util.ArrayList<>();
        if (missing.size() == 1) {
            candidates.add(new org.cibseven.bpm.engine.AuthorizationException(source.getUserId(), missing.get(0)));
        }
        candidates.add(new org.cibseven.bpm.engine.AuthorizationException(source.getUserId(), missing));
        return matching(candidates, message);
    }

    @SuppressWarnings("unchecked")
    private static org.operaton.bpm.engine.AuthorizationException operatonAuthorization(
            org.cibseven.bpm.engine.AuthorizationException source, String message) {
        if (source.getUserId() == null) {
            return new org.operaton.bpm.engine.AuthorizationException(message);
        }
        java.util.List<org.operaton.bpm.engine.authorization.MissingAuthorization> missing = Bridge.toOperaton(
                new java.util.ArrayList<>(source.getMissingAuthorizations()),
                java.util.List.class,
                org.operaton.bpm.engine.authorization.MissingAuthorization.class);
        java.util.List<org.operaton.bpm.engine.AuthorizationException> candidates = new java.util.ArrayList<>();
        if (missing.size() == 1) {
            candidates.add(new org.operaton.bpm.engine.AuthorizationException(source.getUserId(), missing.get(0)));
        }
        candidates.add(new org.operaton.bpm.engine.AuthorizationException(source.getUserId(), missing));
        return matching(candidates, message);
    }

    private static <T extends RuntimeException> T matching(java.util.List<T> candidates, String message) {
        for (T candidate : candidates) {
            if (java.util.Objects.equals(candidate.getMessage(), message)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "cannot rebuild " + candidates.get(0).getClass().getName()
                        + " with its message and state: no constructor yields '" + message + "'");
    }

    /** A ParseException carries one resource report (its constructor builds it): rebuilt from that report. */
    @SuppressWarnings("unchecked")
    private static org.cibseven.bpm.engine.ParseException foreignParse(
            org.operaton.bpm.engine.ParseException source, String message) {
        org.operaton.bpm.engine.ResourceReport report = singleReport(source.getResourceReports());
        return new org.cibseven.bpm.engine.ParseException(
                message,
                report.getResourceName(),
                Bridge.toForeign(report.getErrors(), java.util.List.class, org.cibseven.bpm.engine.Problem.class),
                Bridge.toForeign(report.getWarnings(), java.util.List.class, org.cibseven.bpm.engine.Problem.class));
    }

    @SuppressWarnings("unchecked")
    private static org.operaton.bpm.engine.ParseException operatonParse(
            org.cibseven.bpm.engine.ParseException source, String message) {
        org.cibseven.bpm.engine.ResourceReport report = singleReport(source.getResorceReports());
        return new org.operaton.bpm.engine.ParseException(
                message,
                report.getResourceName(),
                Bridge.toOperaton(report.getErrors(), java.util.List.class, org.operaton.bpm.engine.Problem.class),
                Bridge.toOperaton(report.getWarnings(), java.util.List.class, org.operaton.bpm.engine.Problem.class));
    }

    private static <R> R singleReport(java.util.List<R> reports) {
        if (reports == null || reports.size() != 1) {
            throw new IllegalStateException("a ParseException carries exactly one resource report, found "
                    + (reports == null ? "none" : reports.size()));
        }
        return reports.get(0);
    }

    /** Sets the translated exception's cause (constructors without a cause parameter). */
    private static <T extends RuntimeException> T withCause(T exception, Throwable cause) {
        if (cause != null) {
            exception.initCause(cause);
        }
        return exception;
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
