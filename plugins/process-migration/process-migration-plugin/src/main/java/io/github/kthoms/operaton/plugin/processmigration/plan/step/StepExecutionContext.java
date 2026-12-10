/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/StepExecutionContext.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok replaced, new: per-instance state, action log, run-wide cache. carries the plan's skip options.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentMap;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * What a step sees: the engine, the two definitions and the process instance being migrated. One
 * context exists per instance; the run-wide cache is shared by all instances of one run.
 */
public final class StepExecutionContext {

    private final ProcessEngine processEngine;
    private final String sourceProcessDefinitionId;
    private final String targetProcessDefinitionId;
    private final String processInstanceId;
    private final ConcurrentMap<Object, Object> runCache;
    private final boolean skipCustomListeners;
    private final boolean skipIoMappings;
    private final Map<Object, Object> instanceState = new HashMap<>();
    private final List<String> actions = new ArrayList<>();

    /**
     * @param processInstanceId the instance, or {@code null} while a plan is validated
     * @param runCache          cache shared by all instances of the run
     */
    public StepExecutionContext(
            ProcessEngine processEngine,
            String sourceProcessDefinitionId,
            String targetProcessDefinitionId,
            String processInstanceId,
            ConcurrentMap<Object, Object> runCache) {
        this(
                processEngine,
                sourceProcessDefinitionId,
                targetProcessDefinitionId,
                processInstanceId,
                runCache,
                false,
                false);
    }

    /**
     * @param skipCustomListeners the plan's setting for the engine migration
     * @param skipIoMappings      the plan's setting for the engine migration
     */
    public StepExecutionContext(
            ProcessEngine processEngine,
            String sourceProcessDefinitionId,
            String targetProcessDefinitionId,
            String processInstanceId,
            ConcurrentMap<Object, Object> runCache,
            boolean skipCustomListeners,
            boolean skipIoMappings) {
        this.processEngine = processEngine;
        this.sourceProcessDefinitionId = sourceProcessDefinitionId;
        this.targetProcessDefinitionId = targetProcessDefinitionId;
        this.processInstanceId = processInstanceId;
        this.runCache = runCache;
        this.skipCustomListeners = skipCustomListeners;
        this.skipIoMappings = skipIoMappings;
    }

    /** Whether the plan asks the engine migration to skip execution listeners. */
    public boolean isSkipCustomListeners() {
        return skipCustomListeners;
    }

    /** Whether the plan asks the engine migration to skip input/output mappings. */
    public boolean isSkipIoMappings() {
        return skipIoMappings;
    }

    public ProcessEngine getProcessEngine() {
        return processEngine;
    }

    public String getSourceProcessDefinitionId() {
        return sourceProcessDefinitionId;
    }

    public String getTargetProcessDefinitionId() {
        return targetProcessDefinitionId;
    }

    /** The id of the process instance being migrated; fails while the plan is validated. */
    public String getProcessInstanceId() {
        if (processInstanceId == null) {
            throw new IllegalStateException("no process instance: the step is running in plan validation");
        }
        return processInstanceId;
    }

    /** Cache shared by all instances of one run, for values that depend only on the two definitions. */
    public ConcurrentMap<Object, Object> getRunCache() {
        return runCache;
    }

    /** Stores a value for this instance, e.g. in {@code prepare} for {@code perform}. */
    public void remember(Object key, Object value) {
        instanceState.put(key, value);
    }

    /** The value stored with {@link #remember}, if any. */
    public Optional<Object> recall(Object key) {
        return Optional.ofNullable(instanceState.get(key));
    }

    /** Adds a line to this instance's entry in the migration report. Do not record variable values. */
    public void record(String action) {
        actions.add(action);
    }

    /** The recorded actions, in order. */
    public List<String> getActions() {
        return List.copyOf(actions);
    }

    @Override
    public String toString() {
        return "StepExecutionContext[processInstanceId=" + processInstanceId + ", source=" + sourceProcessDefinitionId
                + ", target=" + targetProcessDefinitionId + "]";
    }
}
