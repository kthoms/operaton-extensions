/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.BaseDelegateExecution;
import org.operaton.bpm.engine.delegate.DelegateListener;
import org.operaton.bpm.engine.delegate.VariableListener;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cmmn.behavior.HumanTaskActivityBehavior;
import org.operaton.bpm.engine.impl.cmmn.listener.ClassDelegateCaseExecutionListener;
import org.operaton.bpm.engine.impl.cmmn.listener.DelegateExpressionCaseExecutionListener;
import org.operaton.bpm.engine.impl.cmmn.model.CmmnActivity;
import org.operaton.bpm.engine.impl.cmmn.transformer.CmmnTransformListener;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.impl.variable.listener.ClassDelegateCaseVariableListener;
import org.operaton.bpm.engine.impl.variable.listener.DelegateExpressionCaseVariableListener;
import org.operaton.bpm.model.cmmn.instance.CasePlanModel;
import org.operaton.bpm.model.cmmn.instance.CaseTask;
import org.operaton.bpm.model.cmmn.instance.DecisionTask;
import org.operaton.bpm.model.cmmn.instance.EventListener;
import org.operaton.bpm.model.cmmn.instance.HumanTask;
import org.operaton.bpm.model.cmmn.instance.Milestone;
import org.operaton.bpm.model.cmmn.instance.PlanItem;
import org.operaton.bpm.model.cmmn.instance.ProcessTask;
import org.operaton.bpm.model.cmmn.instance.Stage;
import org.operaton.bpm.model.cmmn.instance.Task;

/**
 * Swaps the CMMN case execution listeners, case variable listeners and human-task task listeners Operaton's CMMN
 * transform created for Fluxnova 7 classes and beans, registered as a custom <em>post</em> transform listener. Same rules
 * as {@link DelegateSwapParseListener}: class delegates only when the class loads and implements the Fluxnova 7
 * callback; delegate expressions are always rebuilt around a {@link ForeignDelegateExpression}; only objects of exactly
 * Operaton's classes are replaced. The CMMN listeners keep their field declarations readable, so nothing is re-parsed.
 */
public final class DelegateSwapTransformListener implements CmmnTransformListener {

    /** Weak: {@link EngineWiring} keeps this listener in a map weakly keyed by the configuration. */
    private final java.lang.ref.WeakReference<ProcessEngineConfigurationImpl> configuration;

    public DelegateSwapTransformListener(ProcessEngineConfigurationImpl configuration) {
        this.configuration = new java.lang.ref.WeakReference<>(Objects.requireNonNull(configuration, "configuration"));
    }

    @Override
    public void transformCasePlanModel(CasePlanModel casePlanModel, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformHumanTask(PlanItem planItem, HumanTask humanTask, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformProcessTask(PlanItem planItem, ProcessTask processTask, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformCaseTask(PlanItem planItem, CaseTask caseTask, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformDecisionTask(PlanItem planItem, DecisionTask decisionTask, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformTask(PlanItem planItem, Task task, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformStage(PlanItem planItem, Stage stage, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformMilestone(PlanItem planItem, Milestone milestone, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    @Override
    public void transformEventListener(PlanItem planItem, EventListener eventListener, CmmnActivity caseActivity) {
        swap(caseActivity);
    }

    private void swap(CmmnActivity activity) {
        ExpressionManager expressionManager = expressionManager();
        swapListeners(activity, expressionManager);
        swapVariableListeners(activity, expressionManager);
        if (activity.getActivityBehavior() instanceof HumanTaskActivityBehavior humanTask
                && humanTask.getTaskDefinition() != null) {
            DelegateSwapParseListener.swapTaskListeners(humanTask.getTaskDefinition(), null, expressionManager);
        }
    }

    private static void swapListeners(CmmnActivity activity, ExpressionManager expressionManager) {
        for (Map.Entry<String, List<DelegateListener<? extends BaseDelegateExecution>>> entry :
                activity.getListeners().entrySet()) {
            List<DelegateListener<? extends BaseDelegateExecution>> listeners = entry.getValue();
            for (int i = 0; i < listeners.size(); i++) {
                DelegateListener<? extends BaseDelegateExecution> listener = listeners.get(i);
                if (listener.getClass() == ClassDelegateCaseExecutionListener.class) {
                    ClassDelegateCaseExecutionListener classDelegate = (ClassDelegateCaseExecutionListener) listener;
                    if (ForeignCallbacks.isForeignClass(
                            classDelegate.getClassName(),
                            ForeignCallbacks.Kind.CASE_EXECUTION_LISTENER,
                            activity.getId())) {
                        listeners.set(
                                i,
                                new BridgeClassDelegateCaseExecutionListener(
                                        classDelegate.getClassName(), classDelegate.getFieldDeclarations()));
                    }
                } else if (listener.getClass() == DelegateExpressionCaseExecutionListener.class) {
                    DelegateExpressionCaseExecutionListener delegateExpression =
                            (DelegateExpressionCaseExecutionListener) listener;
                    listeners.set(
                            i,
                            new DelegateExpressionCaseExecutionListener(
                                    new ForeignDelegateExpression(
                                            expressionManager.createExpression(delegateExpression.getExpressionText()),
                                            delegateExpression.getFieldDeclarations(),
                                            ForeignCallbacks.Kind.CASE_EXECUTION_LISTENER),
                                    List.of()));
                }
            }
        }
    }

    private static void swapVariableListeners(CmmnActivity activity, ExpressionManager expressionManager) {
        for (Map.Entry<String, List<VariableListener<?>>> entry :
                activity.getVariableListeners().entrySet()) {
            List<VariableListener<?>> listeners = entry.getValue();
            for (int i = 0; i < listeners.size(); i++) {
                VariableListener<?> listener = listeners.get(i);
                if (listener.getClass() == ClassDelegateCaseVariableListener.class) {
                    ClassDelegateCaseVariableListener classDelegate = (ClassDelegateCaseVariableListener) listener;
                    if (ForeignCallbacks.isForeignClass(
                            classDelegate.getClassName(),
                            ForeignCallbacks.Kind.CASE_VARIABLE_LISTENER,
                            activity.getId())) {
                        listeners.set(
                                i,
                                new BridgeClassDelegateCaseVariableListener(
                                        classDelegate.getClassName(), classDelegate.getFieldDeclarations()));
                    }
                } else if (listener.getClass() == DelegateExpressionCaseVariableListener.class) {
                    DelegateExpressionCaseVariableListener delegateExpression =
                            (DelegateExpressionCaseVariableListener) listener;
                    listeners.set(
                            i,
                            new DelegateExpressionCaseVariableListener(
                                    new ForeignDelegateExpression(
                                            expressionManager.createExpression(delegateExpression.getExpressionText()),
                                            delegateExpression.getFieldDeclarations(),
                                            ForeignCallbacks.Kind.CASE_VARIABLE_LISTENER),
                                    List.of()));
                }
            }
        }
    }

    private ExpressionManager expressionManager() {
        ProcessEngineConfigurationImpl current = configuration.get();
        if (current == null) {
            throw new IllegalStateException(
                    "Fluxnova 7 bridge: the engine configuration of this swap listener is gone");
        }
        ExpressionManager expressionManager = current.getExpressionManager();
        if (expressionManager == null) {
            throw new IllegalStateException(
                    "Fluxnova 7 bridge: the engine has no expression manager while transforming");
        }
        return expressionManager;
    }
}
