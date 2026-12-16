/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaScope;
import java.util.ArrayList;
import java.util.Optional;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParse;
import org.operaton.bpm.engine.impl.util.xml.Element;
import org.xml.sax.helpers.AttributesImpl;

/**
 * Turns the {@code sla.*} properties of a user task into what the engine already has for a timer on a user task: a
 * {@code timeout} task listener with a timer definition, the XML the model's author would write by hand:
 *
 * <pre>{@code
 * <operaton:taskListener event="timeout" id="sla-triageTicket" expression="${true}">
 *   <timerEventDefinition><timeDuration>PT4H</timeDuration></timerEventDefinition>
 * </operaton:taskListener>
 * }</pre>
 *
 * The engine's parser then creates the timer declaration and the job definition, creates the job when the task is
 * created, deletes it when the task completes or is cancelled, suspends it with the instance, and migrates it with
 * the task (engine sources: {@code BpmnParse#parseTaskListeners}, {@code #parseTimeoutTaskListener},
 * {@code TaskEntity#triggerTimeoutEvent}, {@code TimerTaskListenerJobHandler},
 * {@code ActivityInstanceJobHandler#isNoTimeoutListenerOrMigrates}). The placeholder expression is replaced by the
 * reporting listener in {@link SlaParseListener#parseUserTask}.
 *
 * <p>The properties of the process are validated here too, and any other element that carries {@code sla.*}
 * properties is rejected, so no SLA is ignored. Stateless, safe to share.
 */
final class SlaModelRewriter {

    private static final String BPMN_URI = "http://www.omg.org/spec/BPMN/20100524/MODEL";

    private final SlaTimers timers;

    SlaModelRewriter(SlaTimers timers) {
        this.timers = timers;
    }

    /** Rewrites every process of a definitions document. */
    void rewrite(Element definitions) {
        for (Element process : definitions.elements("process")) {
            String key = process.attribute("id");
            SlaProperties.read(process, SlaScope.PROCESS, key, key);
            for (Element child : new ArrayList<>(process.elements())) {
                visit(child, key);
            }
        }
    }

    private void visit(Element element, String processKey) {
        if ("extensionElements".equals(element.getTagName())) {
            return;
        }
        String id = element.attribute("id");
        if ("userTask".equals(element.getTagName())) {
            Optional<SlaSpec> spec = SlaProperties.read(element, SlaScope.TASK, id, processKey);
            spec.ifPresent(s -> inject(element, s, processKey));
        } else {
            SlaProperties.rejectOn(element, id, processKey);
        }
        for (Element child : new ArrayList<>(element.elements())) {
            visit(child, processKey);
        }
    }

    private void inject(Element userTask, SlaSpec spec, String processKey) {
        if (!DurationText.isExpression(spec.duration())) {
            timers.resolveDeadline(
                    spec.duration(), "SLA '" + spec.name() + "' of user task '" + spec.elementId() + "'");
        }
        Element extensions = userTask.element("extensionElements");
        if (extensions == null) {
            throw new SlaDeadlinesException("user task '" + spec.elementId() + "' of process '" + processKey
                    + "' declares an SLA without extension elements");
        }
        for (Element existing : extensions.elements()) {
            if ("taskListener".equals(existing.getTagName())
                    && spec.timeoutListenerId().equals(existing.attribute("id"))) {
                throw new SlaDeadlinesException("user task '" + spec.elementId() + "' of process '" + processKey
                        + "' already has a task listener with the id '" + spec.timeoutListenerId()
                        + "', which the SLA deadlines plugin uses for its timeout listener; rename that listener");
            }
        }
        AttributesImpl attributes = new AttributesImpl();
        attributes.addAttribute("", "event", "event", "CDATA", "timeout");
        attributes.addAttribute("", "id", "id", "CDATA", spec.timeoutListenerId());
        attributes.addAttribute("", "expression", "expression", "CDATA", "${true}");
        Element listener =
                new Element(extensionNamespaceOf(extensions), "taskListener", "taskListener", attributes, null);
        Element timer = new Element(BPMN_URI, "timerEventDefinition", "timerEventDefinition", null, null);
        Element duration = new Element(BPMN_URI, "timeDuration", "timeDuration", null, null);
        duration.appendText(spec.duration());
        timer.add(duration);
        listener.add(timer);
        extensions.add(listener);
    }

    /**
     * The namespace the model uses for Operaton extensions (Operaton's, or the Camunda one the engine accepts as an
     * alternative). The engine reads the task listeners of one namespace only: the primary one if it finds any there,
     * else the alternative. The injected listener must therefore be in the namespace of the task's own listeners, or
     * the user's listeners would be ignored; with none, in the namespace of the {@code properties} element.
     */
    private static String extensionNamespaceOf(Element extensions) {
        for (Element child : extensions.elements()) {
            if ("taskListener".equals(child.getTagName()) && child.getUri() != null) {
                return child.getUri();
            }
        }
        for (Element child : extensions.elements()) {
            if ("properties".equals(child.getTagName()) && child.getUri() != null) {
                return child.getUri();
            }
        }
        return BpmnParse.OPERATON_BPMN_EXTENSIONS_NS.getNamespaceUri();
    }
}
