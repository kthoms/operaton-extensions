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
        registerEngineFacades();
        registerCommandFacades();
        registerJobFacades();
        // last: a type mapped above (or by the generated registrations) and still listed fails here, naming the entry
        registerNotYetMapped();
    }

    /**
     * The hand-written engine classes with a bridge facade: the configuration ({@code ProcessEngineConfigurationImpl},
     * which also serves a {@code ProcessEngineConfiguration} slot holding an Operaton {@code ProcessEngineConfigurationImpl},
     * being the more specific mapping) and the engine ({@code ProcessEngineImpl}, likewise for a {@code ProcessEngine}
     * slot). A CIB seven object of these classes that is not a facade cannot be built (their constructors throw
     * {@link NotImplemented}), so the reverse direction only unwraps facades, which {@link Bridge} does before the
     * function is reached.
     */
    private static void registerEngineFacades() {
        Bridge.register(
                org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class,
                org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class,
                o -> new org.cibseven.bpm.engine.impl.cfg.bridge.ProcessEngineConfigurationImplFacade(
                        (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ProcessEngineConfigurationImpl: only the bridge facade converts");
                });
        Bridge.register(
                org.cibseven.bpm.engine.impl.ProcessEngineImpl.class,
                org.operaton.bpm.engine.impl.ProcessEngineImpl.class,
                o -> new org.cibseven.bpm.engine.impl.bridge.ProcessEngineImplFacade(
                        (org.operaton.bpm.engine.impl.ProcessEngineImpl) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ProcessEngineImpl: only the bridge facade converts");
                });
    }

    /**
     * The job entities: a test library asks a job what its handler is ({@code JobEntity#getJobHandlerType}) and casts
     * a timer job to {@code TimerEntity}. Operaton's {@code TimerEntity} maps to the timer facade, any other job
     * ({@code MessageEntity}, {@code EverLivingJobEntity}) to the job facade, both being {@code Job}s. A CIB seven job
     * entity that is not a facade cannot be built (the constructors throw {@link NotImplemented}), so the reverse
     * direction only unwraps facades, which {@link Bridge} does before the function is reached.
     */
    private static void registerJobFacades() {
        Bridge.register(
                org.cibseven.bpm.engine.impl.persistence.entity.JobEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.JobEntity.class,
                o -> new org.cibseven.bpm.engine.impl.persistence.entity.bridge.JobEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.JobEntity) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton JobEntity: only the bridge facade converts");
                });
        Bridge.register(
                org.cibseven.bpm.engine.impl.persistence.entity.TimerEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.TimerEntity.class,
                o -> new org.cibseven.bpm.engine.impl.persistence.entity.bridge.TimerEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.TimerEntity) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton TimerEntity: only the bridge facade converts");
                });
    }

    /**
     * The command-level facades a CIB seven extension reaches from a command: the command context
     * ({@code Context.getCommandContext()}, the argument of a CIB seven command or query), its authorization manager,
     * and the command executor ({@code getCommandExecutorTxRequired()}, which runs CIB seven commands as Operaton
     * commands). CIB seven objects of the two classes cannot be built (their constructors throw
     * {@link NotImplemented}) and a CIB seven command executor of an extension's own has no Operaton counterpart, so
     * the reverse direction only unwraps facades, which {@link Bridge} does before the function is reached.
     */
    private static void registerCommandFacades() {
        Bridge.register(
                org.cibseven.bpm.engine.impl.interceptor.CommandContext.class,
                org.operaton.bpm.engine.impl.interceptor.CommandContext.class,
                o -> new org.cibseven.bpm.engine.impl.interceptor.bridge.CommandContextFacade(
                        (org.operaton.bpm.engine.impl.interceptor.CommandContext) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton CommandContext: only the bridge facade converts");
                });
        Bridge.register(
                org.cibseven.bpm.engine.impl.persistence.entity.AuthorizationManager.class,
                org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager.class,
                o -> new org.cibseven.bpm.engine.impl.persistence.entity.bridge.AuthorizationManagerFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton AuthorizationManager: only the bridge facade converts");
                });
        Bridge.register(
                org.cibseven.bpm.engine.impl.interceptor.CommandExecutor.class,
                org.operaton.bpm.engine.impl.interceptor.CommandExecutor.class,
                o -> new org.cibseven.bpm.engine.impl.interceptor.bridge.CommandExecutorFacade(
                        (org.operaton.bpm.engine.impl.interceptor.CommandExecutor) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from a CIB seven command executor of its own ("
                            + f.getClass().getName() + ") to an Operaton CommandExecutor: only the bridge facade"
                            + " converts");
                });
        Exceptions.register(
                org.cibseven.bpm.engine.impl.identity.IdentityProviderException.class,
                org.operaton.bpm.engine.impl.identity.IdentityProviderException.class,
                (source, message, cause) ->
                        new org.cibseven.bpm.engine.impl.identity.IdentityProviderException(message, cause),
                (source, message, cause) ->
                        new org.operaton.bpm.engine.impl.identity.IdentityProviderException(message, cause));
    }

    /**
     * The hand-written engine exceptions with an Operaton counterpart, keeping message, cause and state. Not registered:
     * {@code BpmnParseException} (its {@code Element} is not converted until Task 9); an Operaton one maps to the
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
                org.cibseven.bpm.engine.AuthenticationException.class,
                org.operaton.bpm.engine.AuthenticationException.class,
                (source, message, cause) -> withCause(
                        authentication(
                                message,
                                org.cibseven.bpm.engine.AuthenticationException::new,
                                org.cibseven.bpm.engine.AuthenticationException::new,
                                org.cibseven.bpm.engine.AuthenticationException::new),
                        cause),
                (source, message, cause) -> withCause(
                        authentication(
                                message,
                                org.operaton.bpm.engine.AuthenticationException::new,
                                org.operaton.bpm.engine.AuthenticationException::new,
                                org.operaton.bpm.engine.AuthenticationException::new),
                        cause));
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
     * missing-mapping error or an Operaton object leaking to the foreign side unconverted. Registered last: an entry
     * whose type got mapped meanwhile fails with "stale NOT_YET_MAPPED entry".
     *
     * <p>{@code BpmnParseException} is not translated with its state either (it is an exception, not a Bridge
     * mapping): it stays unregistered until Task 9 maps {@code Element}, and maps to {@code ProcessEngineException}.
     */
    static final java.util.List<Class<?>> NOT_YET_MAPPED = java.util.List.of(
            org.cibseven.bpm.engine.ProcessEngineConfiguration.class,
            org.cibseven.bpm.engine.identity.Picture.class,
            org.cibseven.bpm.engine.management.TableMetaData.class,
            org.cibseven.bpm.engine.management.TablePage.class,
            org.cibseven.bpm.engine.repository.DiagramLayout.class,
            org.cibseven.bpm.engine.impl.cmmn.model.CmmnActivity.class,
            org.cibseven.bpm.engine.impl.pvm.process.ActivityImpl.class,
            org.cibseven.bpm.engine.impl.pvm.process.ScopeImpl.class,
            org.cibseven.bpm.engine.impl.pvm.process.TransitionImpl.class,
            org.cibseven.bpm.engine.impl.util.xml.Element.class,
            org.cibseven.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class,
            org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class);

    private static void registerNotYetMapped() {
        for (Class<?> foreign : NOT_YET_MAPPED) {
            registerPlaceholder(foreign);
        }
    }

    /** Registers one NOT_YET_MAPPED placeholder; fails, naming the stale entry, when the type is mapped already. */
    static void registerPlaceholder(Class<?> foreign) {
        if (Bridge.isRegistered(foreign)) {
            throw new IllegalStateException("stale NOT_YET_MAPPED entry " + foreign.getName()
                    + ": the type is mapped now, remove it from HandwrittenRegistrations.NOT_YET_MAPPED");
        }
        String operatonName = "org.operaton" + foreign.getName().substring("org.cibseven".length());
        Class<?> operaton;
        try {
            operaton = Class.forName(operatonName, false, HandwrittenRegistrations.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("no Operaton counterpart " + operatonName + " for " + foreign.getName(), e);
        }
        Bridge.registerPlaceholder(
                foreign,
                operaton,
                o -> {
                    throw NotImplemented.of(foreign, "<conversion from " + operaton.getName() + ">");
                },
                f -> {
                    throw NotImplemented.of(foreign, "<conversion to " + operaton.getName() + ">");
                });
    }

    private static final java.util.regex.Pattern LOCKED_PERMANENTLY = java.util.regex.Pattern.compile(
            "The user with id '(.*)' is permanently locked\\. Please contact your admin to unlock the account\\.",
            java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern LOCKED_UNTIL = java.util.regex.Pattern.compile(
            "The user with id '(.*)' is locked\\. The lock will expire at (.*)", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern LOGIN_FAILED = java.util.regex.Pattern.compile(
            "The user with id '(.*)' tries to login without success\\. (.*)", java.util.regex.Pattern.DOTALL);

    /**
     * An AuthenticationException has no message-taking constructor and no getters on either side: each constructor
     * builds the message from the user id (Operaton's texts; the CIB seven constructors call Operaton's). The arguments
     * are recovered from the message (the lock expiry as {@link java.util.Date#toString()} prints it) and the
     * exception is rebuilt with them; a rebuilt message that is not the source's verbatim fails loudly.
     */
    private static <T extends RuntimeException> T authentication(
            String message,
            java.util.function.Function<String, T> byUser,
            java.util.function.BiFunction<String, java.util.Date, T> byLockExpiry,
            java.util.function.BiFunction<String, String, T> byText) {
        T rebuilt = null;
        if (message != null) {
            java.util.regex.Matcher m = LOCKED_PERMANENTLY.matcher(message);
            if (m.matches()) {
                rebuilt = byUser.apply(m.group(1));
            } else if ((m = LOCKED_UNTIL.matcher(message)).matches()) {
                rebuilt = byLockExpiry.apply(m.group(1), parseDateToString(m.group(2), message));
            } else if ((m = LOGIN_FAILED.matcher(message)).matches()) {
                rebuilt = byText.apply(m.group(1), m.group(2));
            }
        }
        if (rebuilt == null || !message.equals(rebuilt.getMessage())) {
            throw new IllegalStateException("cannot rebuild an AuthenticationException with its message verbatim: '"
                    + message + "'" + (rebuilt == null ? "" : " became '" + rebuilt.getMessage() + "'"));
        }
        return rebuilt;
    }

    private static java.util.Date parseDateToString(String text, String message) {
        try {
            return new java.text.SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", java.util.Locale.US).parse(text);
        } catch (java.text.ParseException e) {
            throw new IllegalStateException(
                    "cannot read the lock expiry of the AuthenticationException '" + message + "'", e);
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
