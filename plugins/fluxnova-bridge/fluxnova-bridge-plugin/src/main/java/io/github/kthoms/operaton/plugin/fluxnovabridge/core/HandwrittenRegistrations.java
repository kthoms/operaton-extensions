/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import org.finos.fluxnova.bpm.engine.ProcessEngineException;
import org.finos.fluxnova.bpm.engine.authorization.Permissions;
import org.finos.fluxnova.bpm.engine.authorization.Resources;
import org.finos.fluxnova.bpm.engine.delegate.BpmnError;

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
        registerParseObjectFacades();
        registerEntityFacades();
        registerBatchFacades();
        registerOptionalModules();
        // last: a type mapped above (or by the generated registrations) and still listed fails here, naming the entry
        registerNotYetMapped();
    }

    /**
     * The hand-written engine classes with a bridge facade: the configuration ({@code ProcessEngineConfigurationImpl},
     * which also serves a {@code ProcessEngineConfiguration} slot holding an Operaton {@code ProcessEngineConfigurationImpl},
     * being the more specific mapping) and the engine ({@code ProcessEngineImpl}, likewise for a {@code ProcessEngine}
     * slot). A Fluxnova 7 object of these classes that is not a facade cannot be built (their constructors throw
     * {@link NotImplemented}), so the reverse direction only unwraps facades, which {@link Bridge} does before the
     * function is reached.
     */
    private static void registerEngineFacades() {
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class,
                org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cfg.bridge.ProcessEngineConfigurationImplFacade(
                        (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl) o),
                // a hosted configuration (StandaloneInMemProcessEngineConfiguration, ...) converts to its host; one
                // with no Operaton configuration behind it fails
                f -> org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.operatonOf(
                        (org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl) f));
        // the history level: a value on both sides (the four built-in levels are Operaton's), converted by facade; a
        // level an extension implements itself has no Operaton counterpart and fails naming its class
        Bridge.registerValue(
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.class,
                org.operaton.bpm.engine.impl.history.HistoryLevel.class,
                o -> builtInLevelOrFacade((org.operaton.bpm.engine.impl.history.HistoryLevel) o),
                f -> {
                    if (f instanceof Adapter<?> adapter) {
                        return adapter.unwrap();
                    }
                    throw new IllegalArgumentException(
                            "a history level implemented by an extension ("
                                    + f.getClass().getName()
                                    + ") has no Operaton counterpart: use one of HistoryLevel.HISTORY_LEVEL_NONE, _ACTIVITY, _AUDIT, _FULL");
                });
        // the expression manager: an Operaton one converts to a facade; a Fluxnova 7 one that is an Adapter (the
        // bridge's
        // SpringExpressionManager) unwraps; one an extension implements itself has no Operaton counterpart
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.el.ExpressionManager.class,
                org.operaton.bpm.engine.impl.el.ExpressionManager.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.el.bridge.ExpressionManagerFacade(
                        (org.operaton.bpm.engine.impl.el.ExpressionManager) o),
                f -> {
                    throw new IllegalArgumentException("an expression manager implemented by an extension ("
                            + f.getClass().getName() + ") has no Operaton counterpart: only the bridge's"
                            + " SpringExpressionManager and the engine's own convert");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.ProcessEngineImpl.class,
                org.operaton.bpm.engine.impl.ProcessEngineImpl.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.bridge.ProcessEngineImplFacade(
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
     * ({@code MessageEntity}, {@code EverLivingJobEntity}) to the job facade, both being {@code Job}s. A Fluxnova 7 job
     * entity that is not a facade cannot be built (the constructors throw {@link NotImplemented}), so the reverse
     * direction only unwraps facades, which {@link Bridge} does before the function is reached.
     */
    private static void registerJobFacades() {
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.JobEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.JobEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.JobEntity) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton JobEntity: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.TimerEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.TimerEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.TimerEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.TimerEntity) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton TimerEntity: only the bridge facade converts");
                });
    }

    /**
     * The batch types a Fluxnova 7 batch handler (the custom-batch extension) builds and reads: the batch, its byte
     * array and job definitions, the message job a batch job declaration creates, the entity and job managers of the
     * command context, and the batch job configuration. The entities map to their facades, each serving a request for
     * its own type only (a {@code Batch} or {@code JobDefinition} slot keeps its full facade); a Fluxnova 7 object of
     * these classes is an {@link Adapter} over its Operaton object ({@code new BatchEntity()} included), so the reverse
     * direction is {@link Bridge}'s unwrap and the function is never reached. The batch job configuration is a plain
     * value on both sides and converts by its byte array id.
     */
    private static void registerBatchFacades() {
        Bridge.registerOwnTypeOnly(
                org.finos.fluxnova.bpm.engine.impl.batch.BatchEntity.class,
                org.operaton.bpm.engine.impl.batch.BatchEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.batch.bridge.BatchEntityFacade(
                        (org.operaton.bpm.engine.impl.batch.BatchEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton BatchEntity: only an object that holds one converts");
                });
        Bridge.registerOwnTypeOnly(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ByteArrayEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ByteArrayEntity: only an object that holds one converts");
                });
        Bridge.registerOwnTypeOnly(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.JobDefinitionEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.JobDefinitionEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.JobDefinitionEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton JobDefinitionEntity: only an object that holds one converts");
                });
        Bridge.registerOwnTypeOnly(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.MessageEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.MessageEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.MessageEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.MessageEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton MessageEntity: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayManager.class,
                org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ByteArrayManagerFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.ByteArrayManager) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ByteArrayManager: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.BatchManager.class,
                org.operaton.bpm.engine.impl.persistence.entity.BatchManager.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.BatchManagerFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.BatchManager) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton BatchManager: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobManager.class,
                org.operaton.bpm.engine.impl.persistence.entity.JobManager.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.JobManagerFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.JobManager) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton JobManager: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.db.entitymanager.DbEntityManager.class,
                org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.db.entitymanager.bridge.DbEntityManagerFacade(
                        (org.operaton.bpm.engine.impl.db.entitymanager.DbEntityManager) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton DbEntityManager: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.jobexecutor.JobDeclaration.class,
                org.operaton.bpm.engine.impl.jobexecutor.JobDeclaration.class,
                o -> {
                    if (o instanceof org.operaton.bpm.engine.impl.batch.BatchJobDeclaration batchDeclaration) {
                        return new org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration(
                                FacadeConstruction.INSTANCE, batchDeclaration);
                    }
                    throw NotImplemented.of(
                            org.finos.fluxnova.bpm.engine.impl.jobexecutor.JobDeclaration.class,
                            "a job declaration of " + o.getClass().getName());
                },
                f -> {
                    if (f instanceof Adapter<?> adapter
                            && adapter.unwrap()
                                    instanceof org.operaton.bpm.engine.impl.jobexecutor.JobDeclaration<?, ?> d) {
                        return d;
                    }
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton JobDeclaration: only the bridge's BatchJobDeclaration converts");
                });
        Bridge.registerValue(
                org.finos.fluxnova.bpm.engine.impl.batch.BatchJobConfiguration.class,
                org.operaton.bpm.engine.impl.batch.BatchJobConfiguration.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.batch.BatchJobConfiguration(
                        ((org.operaton.bpm.engine.impl.batch.BatchJobConfiguration) o).getConfigurationByteArrayId()),
                f -> new org.operaton.bpm.engine.impl.batch.BatchJobConfiguration(
                        ((org.finos.fluxnova.bpm.engine.impl.batch.BatchJobConfiguration) f)
                                .getConfigurationByteArrayId()));
    }

    /**
     * The parse objects a Fluxnova 7 BPMN parse listener or CMMN transform listener receives (the activity, its
     * process definition, a sequence flow, the parsed XML element, an input/output mapping, a property declaration,
     * a case plan item, a sentry declaration), what it reaches from them (an
     * activity's behaviour, a user or human task's task definition), and the bridge plugin as Fluxnova 7 code sees it
     * in the engine's plugin list (a {@code CompositeProcessEnginePlugin} of the Fluxnova 7 plugins), as is an Operaton
     * composite plugin (Operaton's Spring Boot starter runs the plugin beans as one). Each Operaton
     * object maps to its facade: the more specific mapping wins, so a user task's behaviour maps to the user task
     * facade and any other behaviour to the generic one, an Operaton process definition entity in a
     * {@code ProcessDefinition} slot to the entity facade, and the bridge plugin in a {@code ProcessEnginePlugin}
     * slot to the composite. A Fluxnova 7 object of these classes that is not a facade has no Operaton counterpart
     * (the parse objects' constructors throw {@link NotImplemented}), so the reverse direction only unwraps facades,
     * which {@link Bridge} does before the function is reached.
     */
    private static void registerParseObjectFacades() {
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.pvm.process.ActivityImpl.class,
                org.operaton.bpm.engine.impl.pvm.process.ActivityImpl.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.pvm.process.bridge.ActivityImplFacade(
                        (org.operaton.bpm.engine.impl.pvm.process.ActivityImpl) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton ActivityImpl: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.pvm.process.TransitionImpl.class,
                org.operaton.bpm.engine.impl.pvm.process.TransitionImpl.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.pvm.process.bridge.TransitionImplFacade(
                        (org.operaton.bpm.engine.impl.pvm.process.TransitionImpl) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton TransitionImpl: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ProcessDefinitionEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ProcessDefinitionEntity: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cmmn.model.CmmnActivity.class,
                org.operaton.bpm.engine.impl.cmmn.model.CmmnActivity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cmmn.model.bridge.CmmnActivityFacade(
                        (org.operaton.bpm.engine.impl.cmmn.model.CmmnActivity) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton CmmnActivity: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cmmn.model.CmmnCaseDefinition.class,
                org.operaton.bpm.engine.impl.cmmn.model.CmmnCaseDefinition.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cmmn.model.bridge.CmmnCaseDefinitionFacade(
                        (org.operaton.bpm.engine.impl.cmmn.model.CmmnCaseDefinition) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton CmmnCaseDefinition: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.variable.VariableDeclaration.class,
                org.operaton.bpm.engine.impl.variable.VariableDeclaration.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.variable.bridge.VariableDeclarationFacade(
                        (org.operaton.bpm.engine.impl.variable.VariableDeclaration) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton VariableDeclaration: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration.class,
                org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cmmn.model.bridge.CmmnSentryDeclarationFacade(
                        (org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton CmmnSentryDeclaration: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.core.variable.mapping.IoMapping.class,
                org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.core.variable.mapping.bridge.IoMappingFacade(
                        (org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton IoMapping: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.util.xml.Element.class,
                org.operaton.bpm.engine.impl.util.xml.Element.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.util.xml.bridge.ElementFacade(
                        (org.operaton.bpm.engine.impl.util.xml.Element) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from "
                            + f.getClass().getName() + " to an Operaton Element: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.task.TaskDefinition.class,
                org.operaton.bpm.engine.impl.task.TaskDefinition.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.task.bridge.TaskDefinitionFacade(
                        (org.operaton.bpm.engine.impl.task.TaskDefinition) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton TaskDefinition: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.pvm.delegate.ActivityBehavior.class,
                org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.pvm.delegate.bridge.ActivityBehaviorFacade(
                        (org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ActivityBehavior: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior.class,
                org.operaton.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.bpmn.behavior.bridge.UserTaskActivityBehaviorFacade(
                        (org.operaton.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton UserTaskActivityBehavior: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior.class,
                org.operaton.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.bridge.CmmnActivityBehaviorFacade(
                        (org.operaton.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton CmmnActivityBehavior: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior.class,
                org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.bridge.HumanTaskActivityBehaviorFacade(
                        (org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton HumanTaskActivityBehavior: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cfg.bridge.BridgePluginFacade.class,
                io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cfg.bridge.BridgePluginFacade(
                        (io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton FluxnovaBridgePlugin: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.cfg.bridge.CompositeProcessEnginePluginFacade.class,
                org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.cfg.bridge.CompositeProcessEnginePluginFacade(
                        (org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton CompositeProcessEnginePlugin: only the bridge facade converts");
                });
    }

    /**
     * The engine entities with a facade that serves only a slot of the entity type itself
     * ({@link Bridge#registerOwnTypeOnly}): the execution of a BPMN execution context
     * ({@code Context.getBpmnExecutionContext().getExecution()}) and the event subscription a Fluxnova 7 event handler
     * receives. In a {@code DelegateExecution}, {@code ProcessInstance}, {@code Execution} or {@code EventSubscription}
     * slot the entity keeps the facade of that interface. A Fluxnova 7 entity of these classes that is not a facade
     * cannot be built (the constructors throw {@link NotImplemented}), so the reverse direction only unwraps facades,
     * which {@link Bridge} does before the function is reached.
     */
    static final java.util.List<Class<?>> OWN_TYPE_ONLY = java.util.List.of(
            org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity.class,
            org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class);

    private static void registerEntityFacades() {
        Bridge.registerOwnTypeOnly(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ExecutionEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton ExecutionEntity: only the bridge facade converts");
                });
        Bridge.registerOwnTypeOnly(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class,
                org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.EventSubscriptionEntityFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton EventSubscriptionEntity: only the bridge facade converts");
                });
    }

    /**
     * The registrations of the bridge's optional modules, each a class with a static {@code registerAll()} in the
     * module's jar: run when the class is on the classpath, skipped when the module is not (the core alone). A
     * present class whose registration fails fails the whole registration, like a generated one.
     */
    static final java.util.List<String> OPTIONAL_MODULE_REGISTRATIONS =
            java.util.List.of("io.github.kthoms.operaton.plugin.fluxnovabridge.spring.SpringRegistrations");

    private static void registerOptionalModules() {
        ClassLoader loader = HandwrittenRegistrations.class.getClassLoader();
        for (String className : OPTIONAL_MODULE_REGISTRATIONS) {
            if (loader.getResource(className.replace('.', '/') + ".class") == null) {
                continue; // the module is not on the classpath
            }
            try {
                Class.forName(className, true, loader).getMethod("registerAll").invoke(null);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new IllegalStateException(
                        "registering the bridge mappings of " + className + " failed: " + e.getCause(), e.getCause());
            } catch (ReflectiveOperationException | LinkageError e) {
                throw new IllegalStateException("cannot run " + className + ".registerAll(): " + e, e);
            }
        }
    }

    /**
     * The command-level facades a Fluxnova 7 extension reaches from a command: the command context
     * ({@code Context.getCommandContext()}, the argument of a Fluxnova 7 command or query), its authorization manager,
     * and the command executor ({@code getCommandExecutorTxRequired()}, which runs Fluxnova 7 commands as Operaton
     * commands). Fluxnova 7 objects of the two classes cannot be built (their constructors throw
     * {@link NotImplemented}) and a Fluxnova 7 command executor of an extension's own has no Operaton counterpart, so
     * the reverse direction only unwraps facades, which {@link Bridge} does before the function is reached.
     */
    private static void registerCommandFacades() {
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext.class,
                org.operaton.bpm.engine.impl.interceptor.CommandContext.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.interceptor.bridge.CommandContextFacade(
                        (org.operaton.bpm.engine.impl.interceptor.CommandContext) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton CommandContext: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.persistence.entity.AuthorizationManager.class,
                org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.AuthorizationManagerFacade(
                        (org.operaton.bpm.engine.impl.persistence.entity.AuthorizationManager) o),
                f -> {
                    throw new IllegalStateException(
                            "no bridge mapping from " + f.getClass().getName()
                                    + " to an Operaton AuthorizationManager: only the bridge facade converts");
                });
        Bridge.register(
                org.finos.fluxnova.bpm.engine.impl.interceptor.CommandExecutor.class,
                org.operaton.bpm.engine.impl.interceptor.CommandExecutor.class,
                o -> new org.finos.fluxnova.bpm.engine.impl.interceptor.bridge.CommandExecutorFacade(
                        (org.operaton.bpm.engine.impl.interceptor.CommandExecutor) o),
                f -> {
                    throw new IllegalStateException("no bridge mapping from a Fluxnova 7 command executor of its own ("
                            + f.getClass().getName() + ") to an Operaton CommandExecutor: only the bridge facade"
                            + " converts");
                });
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.impl.identity.IdentityProviderException.class,
                org.operaton.bpm.engine.impl.identity.IdentityProviderException.class,
                (source, message, cause) ->
                        new org.finos.fluxnova.bpm.engine.impl.identity.IdentityProviderException(message, cause),
                (source, message, cause) ->
                        new org.operaton.bpm.engine.impl.identity.IdentityProviderException(message, cause));
    }

    /**
     * The hand-written engine exceptions with an Operaton counterpart, keeping message, cause and state
     * ({@code BpmnParseException}: its element's facade).
     */
    @SuppressWarnings("unchecked")
    private static void registerEngineExceptions() {
        Bridge.registerValue(
                org.finos.fluxnova.bpm.engine.authorization.MissingAuthorization.class,
                org.operaton.bpm.engine.authorization.MissingAuthorization.class,
                o -> {
                    var m = (org.operaton.bpm.engine.authorization.MissingAuthorization) o;
                    return new org.finos.fluxnova.bpm.engine.authorization.MissingAuthorization(
                            m.getViolatedPermissionName(), m.getResourceType(), m.getResourceId());
                },
                f -> {
                    var m = (org.finos.fluxnova.bpm.engine.authorization.MissingAuthorization) f;
                    return new org.operaton.bpm.engine.authorization.MissingAuthorization(
                            m.getViolatedPermissionName(), m.getResourceType(), m.getResourceId());
                });
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.TaskAlreadyClaimedException.class,
                org.operaton.bpm.engine.TaskAlreadyClaimedException.class,
                (source, message, cause) -> withCause(
                        new org.finos.fluxnova.bpm.engine.TaskAlreadyClaimedException(
                                source.getTaskId(), source.getTaskAssignee()),
                        cause),
                (source, message, cause) -> withCause(
                        new org.operaton.bpm.engine.TaskAlreadyClaimedException(
                                source.getTaskId(), source.getTaskAssignee()),
                        cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.MismatchingMessageCorrelationException.class,
                org.operaton.bpm.engine.MismatchingMessageCorrelationException.class,
                (source, message, cause) -> withCause(
                        new org.finos.fluxnova.bpm.engine.MismatchingMessageCorrelationException(message), cause),
                (source, message, cause) ->
                        withCause(new org.operaton.bpm.engine.MismatchingMessageCorrelationException(message), cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.AuthorizationException.class,
                org.operaton.bpm.engine.AuthorizationException.class,
                (source, message, cause) -> withCause(foreignAuthorization(source, message), cause),
                (source, message, cause) -> withCause(operatonAuthorization(source, message), cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.AuthenticationException.class,
                org.operaton.bpm.engine.AuthenticationException.class,
                (source, message, cause) -> withCause(
                        authentication(
                                message,
                                org.finos.fluxnova.bpm.engine.AuthenticationException::new,
                                org.finos.fluxnova.bpm.engine.AuthenticationException::new,
                                org.finos.fluxnova.bpm.engine.AuthenticationException::new),
                        cause),
                (source, message, cause) -> withCause(
                        authentication(
                                message,
                                org.operaton.bpm.engine.AuthenticationException::new,
                                org.operaton.bpm.engine.AuthenticationException::new,
                                org.operaton.bpm.engine.AuthenticationException::new),
                        cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.ClassLoadingException.class,
                org.operaton.bpm.engine.ClassLoadingException.class,
                (source, message, cause) ->
                        new org.finos.fluxnova.bpm.engine.ClassLoadingException(message, source.getClassName(), cause),
                (source, message, cause) ->
                        new org.operaton.bpm.engine.ClassLoadingException(message, source.getClassName(), cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.WrongDbException.class,
                org.operaton.bpm.engine.WrongDbException.class,
                (source, message, cause) -> withCause(
                        new org.finos.fluxnova.bpm.engine.WrongDbException(
                                message, source.getLibraryVersion(), source.getDbVersion()),
                        cause),
                (source, message, cause) -> withCause(
                        new org.operaton.bpm.engine.WrongDbException(
                                message, source.getLibraryVersion(), source.getDbVersion()),
                        cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.BpmnParseException.class,
                org.operaton.bpm.engine.BpmnParseException.class,
                (source, message, cause) -> new org.finos.fluxnova.bpm.engine.BpmnParseException(
                        message,
                        Bridge.toForeign(
                                source.getElement(), org.finos.fluxnova.bpm.engine.impl.util.xml.Element.class),
                        cause),
                (source, message, cause) -> new org.operaton.bpm.engine.BpmnParseException(
                        message,
                        Bridge.toOperaton(source.getElement(), org.operaton.bpm.engine.impl.util.xml.Element.class),
                        cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.ParseException.class,
                org.operaton.bpm.engine.ParseException.class,
                (source, message, cause) -> withCause(foreignParse(source, message), cause),
                (source, message, cause) -> withCause(operatonParse(source, message), cause));
        Exceptions.register(
                org.finos.fluxnova.bpm.engine.migration.MigratingProcessInstanceValidationException.class,
                org.operaton.bpm.engine.migration.MigratingProcessInstanceValidationException.class,
                (source, message, cause) -> withCause(
                        new org.finos.fluxnova.bpm.engine.migration.MigratingProcessInstanceValidationException(
                                message,
                                Bridge.toForeign(
                                        source.getValidationReport(),
                                        org.finos.fluxnova.bpm.engine.migration.MigratingProcessInstanceValidationReport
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
                org.finos.fluxnova.bpm.engine.migration.MigrationPlanValidationException.class,
                org.operaton.bpm.engine.migration.MigrationPlanValidationException.class,
                (source, message, cause) -> withCause(
                        new org.finos.fluxnova.bpm.engine.migration.MigrationPlanValidationException(
                                message,
                                Bridge.toForeign(
                                        source.getValidationReport(),
                                        org.finos.fluxnova.bpm.engine.migration.MigrationPlanValidationReport.class)),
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
     */
    static final java.util.List<Class<?>> NOT_YET_MAPPED = java.util.List.of(
            org.finos.fluxnova.bpm.engine.ProcessEngineConfiguration.class,
            org.finos.fluxnova.bpm.engine.identity.Picture.class,
            org.finos.fluxnova.bpm.engine.management.TableMetaData.class,
            org.finos.fluxnova.bpm.engine.management.TablePage.class,
            org.finos.fluxnova.bpm.engine.repository.DiagramLayout.class);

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
        String operatonName = "org.operaton" + foreign.getName().substring("org.finos.fluxnova".length());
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
     * builds the message from the user id (Operaton's texts; the Fluxnova 7 constructors call Operaton's). The arguments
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
    private static org.finos.fluxnova.bpm.engine.AuthorizationException foreignAuthorization(
            org.operaton.bpm.engine.AuthorizationException source, String message) {
        if (source.getUserId() == null) {
            return new org.finos.fluxnova.bpm.engine.AuthorizationException(message);
        }
        java.util.List<org.finos.fluxnova.bpm.engine.authorization.MissingAuthorization> missing = Bridge.toForeign(
                new java.util.ArrayList<>(source.getMissingAuthorizations()),
                java.util.List.class,
                org.finos.fluxnova.bpm.engine.authorization.MissingAuthorization.class);
        java.util.List<org.finos.fluxnova.bpm.engine.AuthorizationException> candidates = new java.util.ArrayList<>();
        if (missing.size() == 1) {
            candidates.add(
                    new org.finos.fluxnova.bpm.engine.AuthorizationException(source.getUserId(), missing.get(0)));
        }
        candidates.add(new org.finos.fluxnova.bpm.engine.AuthorizationException(source.getUserId(), missing));
        return matching(candidates, message);
    }

    @SuppressWarnings("unchecked")
    private static org.operaton.bpm.engine.AuthorizationException operatonAuthorization(
            org.finos.fluxnova.bpm.engine.AuthorizationException source, String message) {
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
    private static org.finos.fluxnova.bpm.engine.ParseException foreignParse(
            org.operaton.bpm.engine.ParseException source, String message) {
        org.operaton.bpm.engine.ResourceReport report = singleReport(source.getResourceReports());
        return new org.finos.fluxnova.bpm.engine.ParseException(
                message,
                report.getResourceName(),
                Bridge.toForeign(report.getErrors(), java.util.List.class, org.finos.fluxnova.bpm.engine.Problem.class),
                Bridge.toForeign(
                        report.getWarnings(), java.util.List.class, org.finos.fluxnova.bpm.engine.Problem.class));
    }

    @SuppressWarnings("unchecked")
    private static org.operaton.bpm.engine.ParseException operatonParse(
            org.finos.fluxnova.bpm.engine.ParseException source, String message) {
        org.finos.fluxnova.bpm.engine.ResourceReport report = singleReport(source.getResorceReports());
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

    /**
     * Operaton's history level as Fluxnova 7 code sees it: one of the four bridge constants for a built-in level (so
     * {@code getHistoryLevel() == HistoryLevel.HISTORY_LEVEL_FULL}, as in Fluxnova 7), a facade for any other level.
     */
    private static org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel builtInLevelOrFacade(
            org.operaton.bpm.engine.impl.history.HistoryLevel level) {
        for (org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel constant : java.util.List.of(
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_NONE,
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY,
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT,
                org.finos.fluxnova.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL)) {
            if (((Adapter<?>) constant).unwrap() == level) {
                return constant;
            }
        }
        return new org.finos.fluxnova.bpm.engine.impl.history.bridge.HistoryLevelFacade(level);
    }
}
