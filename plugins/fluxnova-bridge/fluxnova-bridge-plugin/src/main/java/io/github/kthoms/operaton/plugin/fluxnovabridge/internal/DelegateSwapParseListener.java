/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.BaseDelegateExecution;
import org.operaton.bpm.engine.delegate.DelegateListener;
import org.operaton.bpm.engine.delegate.TaskListener;
import org.operaton.bpm.engine.impl.bpmn.behavior.CallActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.behavior.ClassDelegateActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.behavior.ServiceTaskDelegateExpressionActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior;
import org.operaton.bpm.engine.impl.bpmn.listener.ClassDelegateExecutionListener;
import org.operaton.bpm.engine.impl.bpmn.listener.DelegateExpressionExecutionListener;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.core.model.CoreModelElement;
import org.operaton.bpm.engine.impl.el.ExpressionManager;
import org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.operaton.bpm.engine.impl.pvm.delegate.ActivityBehavior;
import org.operaton.bpm.engine.impl.pvm.process.ActivityImpl;
import org.operaton.bpm.engine.impl.pvm.process.ScopeImpl;
import org.operaton.bpm.engine.impl.pvm.process.TransitionImpl;
import org.operaton.bpm.engine.impl.task.TaskDefinition;
import org.operaton.bpm.engine.impl.task.listener.ClassDelegateTaskListener;
import org.operaton.bpm.engine.impl.task.listener.DelegateExpressionTaskListener;
import org.operaton.bpm.engine.impl.util.xml.Element;

/**
 * Swaps the delegates Operaton's BPMN parse created for Fluxnova 7 classes and beans, registered as a custom
 * <em>post</em> parse listener: every callback below runs after Operaton set the element's behaviour, execution
 * listeners and task listeners (checked against the bytecode of every declared Operaton minor).
 *
 * <ul>
 *   <li>A class delegate ({@code ClassDelegateActivityBehavior}, {@code ClassDelegateExecutionListener},
 *       {@code ClassDelegateTaskListener}) is replaced only when its class loads at deployment and implements a
 * Fluxnova 7 callback of that place; Operaton delegates, and classes that cannot be loaded, stay untouched.
 *   <li>A delegate expression ({@code ServiceTaskDelegateExpressionActivityBehavior},
 *       {@code DelegateExpressionExecutionListener}, {@code DelegateExpressionTaskListener}) is rebuilt from the parsed
 *       element around a {@link ForeignDelegateExpression}: the result is known only at run time, so every element
 *       declaring one is rebuilt, and a result that is not a Fluxnova 7 callback is dispatched by Operaton exactly as
 *       before.
 *   <li>Task listeners are replaced by clearing {@link TaskDefinition#getTaskListeners()} and adding each listener
 *       again ({@code addTaskListener} rebuilds the merged listener cache); timeout listeners through
 *       {@code addTimeoutTaskListener}.
 *   <li>A call activity's variable mapping becomes a {@link BridgeCallActivityBehavior} when it names a Fluxnova 7
 *       class or a delegate expression.
 * </ul>
 *
 * <p>Only objects of exactly Operaton's classes are replaced: a subclass another plugin installed is left alone.
 */
public final class DelegateSwapParseListener implements BpmnParseListener {

    private static final String TIMEOUT = TaskListener.EVENTNAME_TIMEOUT;

    /** Weak: {@link EngineWiring} keeps this listener in a map weakly keyed by the configuration. */
    private final java.lang.ref.WeakReference<ProcessEngineConfigurationImpl> configuration;

    /** @param configuration the engine's configuration; its expression manager builds the rebuilt expressions */
    public DelegateSwapParseListener(ProcessEngineConfigurationImpl configuration) {
        this.configuration = new java.lang.ref.WeakReference<>(Objects.requireNonNull(configuration, "configuration"));
    }

    @Override
    public void parseProcess(Element processElement, ProcessDefinitionEntity processDefinition) {
        swapExecutionListeners(processElement, processDefinition, false);
    }

    @Override
    public void parseStartEvent(Element startEventElement, ScopeImpl scope, ActivityImpl startEventActivity) {
        swapActivity(startEventElement, startEventActivity);
    }

    @Override
    public void parseBoundaryEvent(Element boundaryEventElement, ScopeImpl scopeElement, ActivityImpl nestedActivity) {
        swapActivity(boundaryEventElement, nestedActivity);
    }

    @Override
    public void parseIntermediateCatchEvent(Element intermediateEventElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(intermediateEventElement, activity);
    }

    @Override
    public void parseIntermediateThrowEvent(Element intermediateEventElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(intermediateEventElement, activity);
    }

    @Override
    public void parseEndEvent(Element endEventElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(endEventElement, activity);
    }

    @Override
    public void parseServiceTask(Element serviceTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(serviceTaskElement, activity);
    }

    @Override
    public void parseSendTask(Element sendTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(sendTaskElement, activity);
    }

    @Override
    public void parseBusinessRuleTask(Element businessRuleTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(businessRuleTaskElement, activity);
    }

    @Override
    public void parseScriptTask(Element scriptTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(scriptTaskElement, activity);
    }

    @Override
    public void parseReceiveTask(Element receiveTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(receiveTaskElement, activity);
    }

    @Override
    public void parseManualTask(Element manualTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(manualTaskElement, activity);
    }

    @Override
    public void parseTask(Element taskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(taskElement, activity);
    }

    @Override
    public void parseUserTask(Element userTaskElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(userTaskElement, activity);
    }

    @Override
    public void parseCallActivity(Element callActivityElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(callActivityElement, activity);
    }

    @Override
    public void parseSubProcess(Element subProcessElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(subProcessElement, activity);
    }

    @Override
    public void parseTransaction(Element transactionElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(transactionElement, activity);
    }

    @Override
    public void parseExclusiveGateway(Element exclusiveGwElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(exclusiveGwElement, activity);
    }

    @Override
    public void parseInclusiveGateway(Element inclusiveGwElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(inclusiveGwElement, activity);
    }

    @Override
    public void parseParallelGateway(Element parallelGwElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(parallelGwElement, activity);
    }

    @Override
    public void parseEventBasedGateway(Element eventBasedGwElement, ScopeImpl scope, ActivityImpl activity) {
        swapActivity(eventBasedGwElement, activity);
    }

    /**
     * The multi-instance body: Operaton parses the element's execution listeners onto the inner activity (handled by
     * the inner element's own callback) and reads the inner behaviour from the inner activity at run time, so the body
     * only gets the listener swap (for listeners another plugin put there).
     */
    @Override
    public void parseMultiInstanceLoopCharacteristics(
            Element activityElement, Element multiInstanceLoopCharacteristicsElement, ActivityImpl activity) {
        swapExecutionListeners(null, activity, false);
    }

    @Override
    public void parseSequenceFlow(Element sequenceFlowElement, ScopeImpl scopeElement, TransitionImpl transition) {
        swapExecutionListeners(sequenceFlowElement, transition, true);
    }

    private void swapActivity(Element element, ActivityImpl activity) {
        swapExecutionListeners(element, activity, false);
        ActivityBehavior behavior = activity.getActivityBehavior();
        if (behavior == null) {
            return;
        }
        if (behavior.getClass() == ClassDelegateActivityBehavior.class) {
            Element serviceTaskLike = serviceTaskLikeElement(element, BpmnParse.PROPERTYNAME_CLASS);
            String className =
                    serviceTaskLike.attributeNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, BpmnParse.PROPERTYNAME_CLASS);
            if (ForeignCallbacks.isForeignClass(className, ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR, activity.getId())) {
                activity.setActivityBehavior(new BridgeClassDelegateActivityBehavior(
                        className, FieldDeclarations.parse(serviceTaskLike, expressionManager())));
            }
        } else if (behavior.getClass() == ServiceTaskDelegateExpressionActivityBehavior.class) {
            Element serviceTaskLike = serviceTaskLikeElement(element, BpmnParse.PROPERTYNAME_DELEGATE_EXPRESSION);
            String text = serviceTaskLike.attributeNS(
                    BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, BpmnParse.PROPERTYNAME_DELEGATE_EXPRESSION);
            activity.setActivityBehavior(new ServiceTaskDelegateExpressionActivityBehavior(
                    new ForeignDelegateExpression(
                            expressionManager().createExpression(text),
                            FieldDeclarations.parse(serviceTaskLike, expressionManager()),
                            ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR),
                    List.of()));
        } else if (behavior.getClass() == CallActivityBehavior.class) {
            swapVariableMapping(element, activity, (CallActivityBehavior) behavior);
        } else if (behavior instanceof UserTaskActivityBehavior userTask) {
            swapTaskListeners(userTask.getTaskDefinition(), element, expressionManager());
        }
    }

    /**
     * The element carrying a service-task-like attribute: the element itself, or (message throw and end events) its
     * {@code messageEventDefinition}, where Operaton reads it.
     */
    private static Element serviceTaskLikeElement(Element element, String attribute) {
        if (element.attributeNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, attribute) != null) {
            return element;
        }
        for (Element child : element.elements()) {
            if ("messageEventDefinition".equals(child.getTagName())
                    && child.attributeNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, attribute) != null) {
                return child;
            }
        }
        throw new IllegalStateException("Fluxnova 7 bridge: Operaton parsed a service-task-like behaviour on element "
                + element.attribute("id") + ", but neither it nor its messageEventDefinition has camunda:" + attribute);
    }

    private void swapVariableMapping(Element element, ActivityImpl activity, CallActivityBehavior behavior) {
        String className = element.attributeNS(
                BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, BpmnParse.PROPERTYNAME_VARIABLE_MAPPING_CLASS);
        String delegateExpression = element.attributeNS(
                BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, BpmnParse.PROPERTYNAME_VARIABLE_MAPPING_DELEGATE_EXPRESSION);
        BridgeCallActivityBehavior swapped;
        if (className != null) {
            if (!ForeignCallbacks.isForeignClass(className, ForeignCallbacks.Kind.VARIABLE_MAPPING, activity.getId())) {
                return;
            }
            swapped = new BridgeCallActivityBehavior(className);
        } else if (delegateExpression != null) {
            swapped = new BridgeCallActivityBehavior(expressionManager().createExpression(delegateExpression));
        } else {
            return;
        }
        swapped.setCallableElement(behavior.getCallableElement());
        activity.setActivityBehavior(swapped);
    }

    /**
     * Swaps the execution listeners of a scope or transition in place. A delegate-expression listener is matched to
     * the next {@code camunda:executionListener} element of the same event with the same expression text (transition
     * listeners have no event attribute); one that matches no element (added by another plugin) is left alone.
     */
    private void swapExecutionListeners(Element element, CoreModelElement scope, boolean transition) {
        for (Map.Entry<String, List<DelegateListener<? extends BaseDelegateExecution>>> entry :
                scope.getListeners().entrySet()) {
            List<Element> declared =
                    element == null ? List.of() : listenerElements(element, entry.getKey(), transition);
            int cursor = 0;
            List<DelegateListener<? extends BaseDelegateExecution>> listeners = entry.getValue();
            for (int i = 0; i < listeners.size(); i++) {
                DelegateListener<? extends BaseDelegateExecution> listener = listeners.get(i);
                if (listener.getClass() == ClassDelegateExecutionListener.class) {
                    ClassDelegateExecutionListener classDelegate = (ClassDelegateExecutionListener) listener;
                    if (ForeignCallbacks.isForeignClass(
                            classDelegate.getClassName(), ForeignCallbacks.Kind.EXECUTION_LISTENER, scope.getId())) {
                        listeners.set(
                                i,
                                new BridgeClassDelegateExecutionListener(
                                        classDelegate.getClassName(), classDelegate.getFieldDeclarations()));
                    }
                } else if (listener.getClass() == DelegateExpressionExecutionListener.class) {
                    String text = ((DelegateExpressionExecutionListener) listener).getExpressionText();
                    int match = indexOfDelegateExpression(declared, cursor, text);
                    if (match >= 0) {
                        cursor = match + 1;
                        listeners.set(
                                i,
                                new DelegateExpressionExecutionListener(
                                        new ForeignDelegateExpression(
                                                expressionManager().createExpression(text),
                                                FieldDeclarations.parse(declared.get(match), expressionManager()),
                                                ForeignCallbacks.Kind.EXECUTION_LISTENER),
                                        List.of()));
                    }
                }
            }
        }
    }

    private static List<Element> listenerElements(Element element, String eventName, boolean transition) {
        Element extensions = element.element("extensionElements");
        if (extensions == null) {
            return List.of();
        }
        List<Element> out = new ArrayList<>();
        for (Element listener : extensions.elementsNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, "executionListener")) {
            if (transition || eventName.equals(listener.attribute("event"))) {
                out.add(listener);
            }
        }
        return out;
    }

    private static int indexOfDelegateExpression(List<Element> declared, int from, String text) {
        for (int i = from; i < declared.size(); i++) {
            if (text.equals(declared.get(i).attribute(BpmnParse.PROPERTYNAME_DELEGATE_EXPRESSION))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Swaps the task listeners of a user task (BPMN) or human task (CMMN, {@code element == null}: CMMN has no timeout
     * listeners). The class-delegate and delegate-expression task listeners keep their class or expression and field
     * declarations readable, so they are rebuilt from those.
     */
    static void swapTaskListeners(TaskDefinition taskDefinition, Element element, ExpressionManager expressionManager) {
        Map<String, List<TaskListener>> current = taskDefinition.getTaskListeners();
        Map<String, List<TaskListener>> swapped = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<String, List<TaskListener>> entry : current.entrySet()) {
            List<TaskListener> listeners = new ArrayList<>(entry.getValue().size());
            for (TaskListener listener : entry.getValue()) {
                TaskListener replacement = swapTaskListener(listener, expressionManager, taskDefinition);
                changed |= replacement != listener;
                listeners.add(replacement);
            }
            swapped.put(entry.getKey(), listeners);
        }
        if (changed) {
            current.clear();
            for (Map.Entry<String, List<TaskListener>> entry : swapped.entrySet()) {
                for (TaskListener listener : entry.getValue()) {
                    taskDefinition.addTaskListener(entry.getKey(), listener);
                }
            }
        }
        if (element != null) {
            for (String timeoutId : timeoutListenerIds(element)) {
                TaskListener listener = taskDefinition.getTimeoutTaskListener(timeoutId);
                if (listener != null) {
                    TaskListener replacement = swapTaskListener(listener, expressionManager, taskDefinition);
                    if (replacement != listener) {
                        taskDefinition.addTimeoutTaskListener(timeoutId, replacement);
                    }
                }
            }
        }
    }

    private static TaskListener swapTaskListener(
            TaskListener listener, ExpressionManager expressionManager, TaskDefinition taskDefinition) {
        if (listener.getClass() == ClassDelegateTaskListener.class) {
            ClassDelegateTaskListener classDelegate = (ClassDelegateTaskListener) listener;
            String owner = taskDefinition.getKey();
            if (ForeignCallbacks.isForeignClass(
                    classDelegate.getClassName(), ForeignCallbacks.Kind.TASK_LISTENER, owner)) {
                return new BridgeClassDelegateTaskListener(
                        classDelegate.getClassName(), classDelegate.getFieldDeclarations());
            }
        } else if (listener.getClass() == DelegateExpressionTaskListener.class) {
            DelegateExpressionTaskListener delegateExpression = (DelegateExpressionTaskListener) listener;
            return new DelegateExpressionTaskListener(
                    new ForeignDelegateExpression(
                            expressionManager.createExpression(delegateExpression.getExpressionText()),
                            delegateExpression.getFieldDeclarations(),
                            ForeignCallbacks.Kind.TASK_LISTENER),
                    List.of());
        }
        return listener;
    }

    private static List<String> timeoutListenerIds(Element element) {
        Element extensions = element.element("extensionElements");
        if (extensions == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (Element listener : extensions.elementsNS(BpmnParse.OPERATON_BPMN_EXTENSIONS_NS, "taskListener")) {
            if (TIMEOUT.equals(listener.attribute("event")) && listener.attribute("id") != null) {
                ids.add(listener.attribute("id"));
            }
        }
        return ids;
    }

    private ExpressionManager expressionManager() {
        ProcessEngineConfigurationImpl current = configuration.get();
        if (current == null) {
            throw new IllegalStateException(
                    "Fluxnova 7 bridge: the engine configuration of this swap listener is gone");
        }
        ExpressionManager expressionManager = current.getExpressionManager();
        if (expressionManager == null) {
            throw new IllegalStateException("Fluxnova 7 bridge: the engine has no expression manager while parsing");
        }
        return expressionManager;
    }
}
