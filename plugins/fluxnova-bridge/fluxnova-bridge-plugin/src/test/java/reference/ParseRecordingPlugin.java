/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.util.ArrayList;
import java.util.List;
import org.finos.fluxnova.bpm.engine.delegate.ExecutionListener;
import org.finos.fluxnova.bpm.engine.impl.bpmn.behavior.UserTaskActivityBehavior;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.ActivityImpl;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.ScopeImpl;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.TransitionImpl;
import org.finos.fluxnova.bpm.engine.impl.util.xml.Element;

/**
 * A Fluxnova 7 plugin with a post-parse listener as extensions write them: it records what each callback receives
 * (the element's tag, attributes, children and text, the activity's id and behaviour, the process definition's key)
 * and adds an execution listener to every user task and a take listener to every sequence flow.
 */
public class ParseRecordingPlugin extends AbstractProcessEnginePlugin {

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        List<BpmnParseListener> listeners = configuration.getCustomPostBPMNParseListeners();
        if (listeners == null) {
            listeners = new ArrayList<>();
            configuration.setCustomPostBPMNParseListeners(listeners);
        }
        listeners.add(new AbstractBpmnParseListener() {
            @Override
            public void parseProcess(Element processElement, ProcessDefinitionEntity processDefinition) {
                Recorder.record("process " + processElement.getTagName() + " id=" + processElement.attribute("id")
                        + " name=" + processElement.attribute("name") + " key=" + processDefinition.getKey());
            }

            @Override
            public void parseStartEvent(Element startEventElement, ScopeImpl scope, ActivityImpl startEventActivity) {
                Recorder.record(activity(startEventElement, startEventActivity));
            }

            @Override
            public void parseUserTask(Element userTaskElement, ScopeImpl scope, ActivityImpl activity) {
                StringBuilder children = new StringBuilder();
                for (Element child : userTaskElement.elements()) {
                    children.append(child.getTagName())
                            .append('=')
                            .append(child.getText().strip());
                }
                Recorder.record(activity(userTaskElement, activity) + " name=" + userTaskElement.attribute("name")
                        + " children=[" + children + "] userTaskBehavior="
                        + (activity.getActivityBehavior() instanceof UserTaskActivityBehavior));
                activity.addListener(ExecutionListener.EVENTNAME_START, (ExecutionListener)
                        execution -> Recorder.record("started " + execution.getCurrentActivityId()));
            }

            @Override
            public void parseEndEvent(Element endEventElement, ScopeImpl scope, ActivityImpl activity) {
                Recorder.record(activity(endEventElement, activity) + " userTaskBehavior="
                        + (activity.getActivityBehavior() instanceof UserTaskActivityBehavior));
            }

            @Override
            public void parseSequenceFlow(
                    Element sequenceFlowElement, ScopeImpl scopeElement, TransitionImpl transition) {
                Recorder.record("sequenceFlow id=" + sequenceFlowElement.attribute("id") + " "
                        + sequenceFlowElement.attribute("sourceRef") + "->"
                        + sequenceFlowElement.attribute("targetRef"));
                transition.addListener(ExecutionListener.EVENTNAME_TAKE, (ExecutionListener)
                        execution -> Recorder.record("taken " + sequenceFlowElement.attribute("id")));
            }
        });
    }

    private static String activity(Element element, ActivityImpl activity) {
        return element.getTagName() + " id=" + element.attribute("id") + " activity=" + activity.getActivityId();
    }
}
