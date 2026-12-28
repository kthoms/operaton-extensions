/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Converts BPMN and CMMN model elements (a {@code UserTask}, a {@code PlanItem}) between Fluxnova 7's model API and
 * Operaton's: the element's model is converted as a whole ({@link Models}, an XML round trip) and the element is looked
 * up in it by its {@code id}, or, for an element without one (CMMN ids are optional), by its place in the document:
 * the same child position on each level from the document element down (the XML round trip keeps the elements and
 * their order; only namespace names of extension elements change).
 *
 * <p>The converted model is kept per model instance, both ways, for as long as the source model lives (weak identity):
 * the elements of one model convert into one model of the other side, every element of a model converts to the same
 * object each time, and a converted element converts back to the original one. The engine's deployed models (what an
 * execution's {@code getBpmnModelElementInstance()} and a parse or transform listener's model elements come from) are
 * not changed after the deployment, so a kept conversion stays current. A model an extension changes after an element
 * of it crossed is not converted again: the other side still sees the model as it was at the first conversion.
 *
 * <p>An id the converted model does not have fails with an {@link IllegalStateException}, as does a place that holds
 * no model element there.
 */
final class ModelElements {

    /** The Fluxnova 7 model each converted Operaton model became. */
    private static final WeakIdentityMap<
                    org.operaton.bpm.model.xml.ModelInstance, org.finos.fluxnova.bpm.model.xml.ModelInstance>
            FOREIGN_MODELS = new WeakIdentityMap<>();
    /** The Operaton model each converted Fluxnova 7 model came from or became (weak: the first map keeps it). */
    private static final WeakIdentityMap<
                    org.finos.fluxnova.bpm.model.xml.ModelInstance,
                    WeakReference<org.operaton.bpm.model.xml.ModelInstance>>
            OPERATON_MODELS = new WeakIdentityMap<>();

    private static final Object LOCK = new Object();

    /** The element types the bridged members carry, one mapping each (Fluxnova 7 type, Operaton type). */
    private static final List<Class<?>[]> TYPES = List.of(
            pair(
                    org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement.class,
                    org.operaton.bpm.model.bpmn.instance.FlowElement.class),
            pair(
                    org.finos.fluxnova.bpm.model.bpmn.instance.UserTask.class,
                    org.operaton.bpm.model.bpmn.instance.UserTask.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.CmmnElement.class,
                    org.operaton.bpm.model.cmmn.instance.CmmnElement.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.Definitions.class,
                    org.operaton.bpm.model.cmmn.instance.Definitions.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.Case.class,
                    org.operaton.bpm.model.cmmn.instance.Case.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.PlanItem.class,
                    org.operaton.bpm.model.cmmn.instance.PlanItem.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.Stage.class,
                    org.operaton.bpm.model.cmmn.instance.Stage.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.CasePlanModel.class,
                    org.operaton.bpm.model.cmmn.instance.CasePlanModel.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.impl.instance.CasePlanModel.class,
                    org.operaton.bpm.model.cmmn.impl.instance.CasePlanModel.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.Task.class,
                    org.operaton.bpm.model.cmmn.instance.Task.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.HumanTask.class,
                    org.operaton.bpm.model.cmmn.instance.HumanTask.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.CaseTask.class,
                    org.operaton.bpm.model.cmmn.instance.CaseTask.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.ProcessTask.class,
                    org.operaton.bpm.model.cmmn.instance.ProcessTask.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.DecisionTask.class,
                    org.operaton.bpm.model.cmmn.instance.DecisionTask.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.EventListener.class,
                    org.operaton.bpm.model.cmmn.instance.EventListener.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.Milestone.class,
                    org.operaton.bpm.model.cmmn.instance.Milestone.class),
            pair(
                    org.finos.fluxnova.bpm.model.cmmn.instance.Sentry.class,
                    org.operaton.bpm.model.cmmn.instance.Sentry.class));

    private ModelElements() {}

    private static Class<?>[] pair(Class<?> foreign, Class<?> operaton) {
        return new Class<?>[] {foreign, operaton};
    }

    /** The Fluxnova 7 model element types this class maps (for tests). */
    static List<Class<?>[]> types() {
        return TYPES;
    }

    /** Registers the element conversions with {@link Bridge} (value semantics: the identity comes from the models). */
    static void registerAll() {
        for (Class<?>[] pair : TYPES) {
            Bridge.registerValue(
                    pair[0],
                    pair[1],
                    o -> toForeign((org.operaton.bpm.model.xml.instance.ModelElementInstance) o),
                    f -> toOperaton((org.finos.fluxnova.bpm.model.xml.instance.ModelElementInstance) f));
        }
    }

    /**
     * The Fluxnova 7 element for an Operaton one: the element with its id in the converted model, or for an element
     * without an id the element at the same place in the document.
     */
    static org.finos.fluxnova.bpm.model.xml.instance.ModelElementInstance toForeign(
            org.operaton.bpm.model.xml.instance.ModelElementInstance element) {
        Objects.requireNonNull(element, "element");
        org.finos.fluxnova.bpm.model.xml.ModelInstance target = foreignModel(element.getModelInstance());
        String id = element.getAttributeValue("id");
        if (id != null && !id.isEmpty()) {
            org.finos.fluxnova.bpm.model.xml.instance.ModelElementInstance found = target.getModelElementById(id);
            if (found == null) {
                throw new IllegalStateException("the converted Fluxnova 7 model has no element with id " + id);
            }
            return found;
        }
        // no id: the same child position on each level, from the document element down
        List<Integer> path = new ArrayList<>();
        for (org.operaton.bpm.model.xml.instance.DomElement dom = element.getDomElement();
                dom.getParentElement() != null;
                dom = dom.getParentElement()) {
            path.add(0, dom.getParentElement().getChildElements().indexOf(dom));
        }
        org.finos.fluxnova.bpm.model.xml.instance.DomElement dom =
                target.getDocument().getRootElement();
        for (int index : path) {
            dom = dom.getChildElements().get(index);
        }
        org.finos.fluxnova.bpm.model.xml.type.ModelElementType type =
                target.getModel().getTypeForName(dom.getNamespaceURI(), dom.getLocalName());
        if (type == null) {
            throw new IllegalStateException("the converted Fluxnova 7 model has no element type for "
                    + dom.getNamespaceURI() + ":" + dom.getLocalName());
        }
        for (org.finos.fluxnova.bpm.model.xml.instance.ModelElementInstance candidate :
                target.getModelElementsByType(type)) {
            if (candidate.getDomElement().equals(dom)) {
                return candidate;
            }
        }
        throw new IllegalStateException("the converted Fluxnova 7 model has no " + type.getTypeName()
                + " element at the place of the " + element.getElementType().getTypeName() + " without an id");
    }

    /**
     * The Operaton element for a Fluxnova 7 one: the element with its id in the converted model, or for an element
     * without an id the element at the same place in the document.
     */
    static org.operaton.bpm.model.xml.instance.ModelElementInstance toOperaton(
            org.finos.fluxnova.bpm.model.xml.instance.ModelElementInstance element) {
        Objects.requireNonNull(element, "element");
        org.operaton.bpm.model.xml.ModelInstance target = operatonModel(element.getModelInstance());
        String id = element.getAttributeValue("id");
        if (id != null && !id.isEmpty()) {
            org.operaton.bpm.model.xml.instance.ModelElementInstance found = target.getModelElementById(id);
            if (found == null) {
                throw new IllegalStateException("the converted Operaton model has no element with id " + id);
            }
            return found;
        }
        List<Integer> path = new ArrayList<>();
        for (org.finos.fluxnova.bpm.model.xml.instance.DomElement dom = element.getDomElement();
                dom.getParentElement() != null;
                dom = dom.getParentElement()) {
            path.add(0, dom.getParentElement().getChildElements().indexOf(dom));
        }
        org.operaton.bpm.model.xml.instance.DomElement dom =
                target.getDocument().getRootElement();
        for (int index : path) {
            dom = dom.getChildElements().get(index);
        }
        org.operaton.bpm.model.xml.type.ModelElementType type =
                target.getModel().getTypeForName(dom.getNamespaceURI(), dom.getLocalName());
        if (type == null) {
            throw new IllegalStateException("the converted Operaton model has no element type for "
                    + dom.getNamespaceURI() + ":" + dom.getLocalName());
        }
        for (org.operaton.bpm.model.xml.instance.ModelElementInstance candidate : target.getModelElementsByType(type)) {
            if (candidate.getDomElement().equals(dom)) {
                return candidate;
            }
        }
        throw new IllegalStateException("the converted Operaton model has no " + type.getTypeName()
                + " element at the place of the " + element.getElementType().getTypeName() + " without an id");
    }

    private static org.finos.fluxnova.bpm.model.xml.ModelInstance foreignModel(
            org.operaton.bpm.model.xml.ModelInstance model) {
        synchronized (LOCK) {
            org.finos.fluxnova.bpm.model.xml.ModelInstance known = FOREIGN_MODELS.get(model);
            if (known != null) {
                return known;
            }
            org.finos.fluxnova.bpm.model.xml.ModelInstance converted;
            if (model instanceof org.operaton.bpm.model.bpmn.BpmnModelInstance bpmn) {
                converted = Models.toForeign(bpmn);
            } else if (model instanceof org.operaton.bpm.model.cmmn.CmmnModelInstance cmmn) {
                converted = Models.toForeign(cmmn);
            } else {
                throw new IllegalStateException("no bridge mapping for the elements of a "
                        + model.getClass().getName() + ": only BPMN and CMMN model elements are converted");
            }
            FOREIGN_MODELS.put(model, converted);
            OPERATON_MODELS.put(converted, new WeakReference<>(model));
            return converted;
        }
    }

    private static org.operaton.bpm.model.xml.ModelInstance operatonModel(
            org.finos.fluxnova.bpm.model.xml.ModelInstance model) {
        synchronized (LOCK) {
            WeakReference<org.operaton.bpm.model.xml.ModelInstance> known = OPERATON_MODELS.get(model);
            org.operaton.bpm.model.xml.ModelInstance operaton = known == null ? null : known.get();
            if (operaton != null) {
                return operaton;
            }
            if (model instanceof org.finos.fluxnova.bpm.model.bpmn.BpmnModelInstance bpmn) {
                operaton = Models.toOperaton(bpmn);
            } else if (model instanceof org.finos.fluxnova.bpm.model.cmmn.CmmnModelInstance cmmn) {
                operaton = Models.toOperaton(cmmn);
            } else {
                throw new IllegalStateException("no bridge mapping for the elements of a "
                        + model.getClass().getName() + ": only BPMN and CMMN model elements are converted");
            }
            OPERATON_MODELS.put(model, new WeakReference<>(operaton));
            FOREIGN_MODELS.put(operaton, model);
            return operaton;
        }
    }
}
