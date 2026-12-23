/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Objects;

/**
 * Converts BPMN and CMMN model elements (a {@code UserTask}, a {@code PlanItem}) between CIB seven's model API and
 * Operaton's: the element's model is converted as a whole ({@link Models}, an XML round trip) and the element is looked
 * up in it by its {@code id} (the document element by being the document element).
 *
 * <p>The converted model is kept per model instance, both ways, for as long as the source model lives (weak identity):
 * the elements of one model convert into one model of the other side, every element of a model converts to the same
 * object each time, and a converted element converts back to the original one. The engine's deployed models (what an
 * execution's {@code getBpmnModelElementInstance()} and a parse or transform listener's model elements come from) are
 * not changed after the deployment, so a kept conversion stays current. A model an extension changes after an element
 * of it crossed is not converted again: the other side still sees the model as it was at the first conversion.
 *
 * <p>An element without an {@code id} that is not the document element cannot be found in the other model: it fails
 * with an {@link IllegalStateException} naming its type, as does an id the converted model does not have.
 */
final class ModelElements {

    /** The CIB seven model each converted Operaton model became. */
    private static final WeakIdentityMap<
                    org.operaton.bpm.model.xml.ModelInstance, org.cibseven.bpm.model.xml.ModelInstance>
            FOREIGN_MODELS = new WeakIdentityMap<>();
    /** The Operaton model each converted CIB seven model came from or became (weak: the first map keeps it). */
    private static final WeakIdentityMap<
                    org.cibseven.bpm.model.xml.ModelInstance, WeakReference<org.operaton.bpm.model.xml.ModelInstance>>
            OPERATON_MODELS = new WeakIdentityMap<>();

    private static final Object LOCK = new Object();

    /** The element types the bridged members carry, one mapping each (CIB seven type, Operaton type). */
    private static final List<Class<?>[]> TYPES = List.of(
            pair(
                    org.cibseven.bpm.model.bpmn.instance.FlowElement.class,
                    org.operaton.bpm.model.bpmn.instance.FlowElement.class),
            pair(
                    org.cibseven.bpm.model.bpmn.instance.UserTask.class,
                    org.operaton.bpm.model.bpmn.instance.UserTask.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.CmmnElement.class,
                    org.operaton.bpm.model.cmmn.instance.CmmnElement.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.Definitions.class,
                    org.operaton.bpm.model.cmmn.instance.Definitions.class),
            pair(org.cibseven.bpm.model.cmmn.instance.Case.class, org.operaton.bpm.model.cmmn.instance.Case.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.PlanItem.class,
                    org.operaton.bpm.model.cmmn.instance.PlanItem.class),
            pair(org.cibseven.bpm.model.cmmn.instance.Stage.class, org.operaton.bpm.model.cmmn.instance.Stage.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.CasePlanModel.class,
                    org.operaton.bpm.model.cmmn.instance.CasePlanModel.class),
            pair(
                    org.cibseven.bpm.model.cmmn.impl.instance.CasePlanModel.class,
                    org.operaton.bpm.model.cmmn.impl.instance.CasePlanModel.class),
            pair(org.cibseven.bpm.model.cmmn.instance.Task.class, org.operaton.bpm.model.cmmn.instance.Task.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.HumanTask.class,
                    org.operaton.bpm.model.cmmn.instance.HumanTask.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.CaseTask.class,
                    org.operaton.bpm.model.cmmn.instance.CaseTask.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.ProcessTask.class,
                    org.operaton.bpm.model.cmmn.instance.ProcessTask.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.DecisionTask.class,
                    org.operaton.bpm.model.cmmn.instance.DecisionTask.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.EventListener.class,
                    org.operaton.bpm.model.cmmn.instance.EventListener.class),
            pair(
                    org.cibseven.bpm.model.cmmn.instance.Milestone.class,
                    org.operaton.bpm.model.cmmn.instance.Milestone.class),
            pair(org.cibseven.bpm.model.cmmn.instance.Sentry.class, org.operaton.bpm.model.cmmn.instance.Sentry.class));

    private ModelElements() {}

    private static Class<?>[] pair(Class<?> foreign, Class<?> operaton) {
        return new Class<?>[] {foreign, operaton};
    }

    /** The CIB seven model element types this class maps (for tests). */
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
                    f -> toOperaton((org.cibseven.bpm.model.xml.instance.ModelElementInstance) f));
        }
    }

    /** The CIB seven element for an Operaton one: the element with its id in the converted model. */
    static org.cibseven.bpm.model.xml.instance.ModelElementInstance toForeign(
            org.operaton.bpm.model.xml.instance.ModelElementInstance element) {
        Objects.requireNonNull(element, "element");
        org.operaton.bpm.model.xml.ModelInstance source = element.getModelInstance();
        org.cibseven.bpm.model.xml.ModelInstance target = foreignModel(source);
        if (source.getDocumentElement().getDomElement().equals(element.getDomElement())) {
            return target.getDocumentElement();
        }
        String id =
                idOf(element.getAttributeValue("id"), element.getElementType().getTypeName());
        org.cibseven.bpm.model.xml.instance.ModelElementInstance found = target.getModelElementById(id);
        if (found == null) {
            throw new IllegalStateException("the converted CIB seven model has no element with id " + id);
        }
        return found;
    }

    /** The Operaton element for a CIB seven one: the element with its id in the converted model. */
    static org.operaton.bpm.model.xml.instance.ModelElementInstance toOperaton(
            org.cibseven.bpm.model.xml.instance.ModelElementInstance element) {
        Objects.requireNonNull(element, "element");
        org.cibseven.bpm.model.xml.ModelInstance source = element.getModelInstance();
        org.operaton.bpm.model.xml.ModelInstance target = operatonModel(source);
        if (source.getDocumentElement().getDomElement().equals(element.getDomElement())) {
            return target.getDocumentElement();
        }
        String id =
                idOf(element.getAttributeValue("id"), element.getElementType().getTypeName());
        org.operaton.bpm.model.xml.instance.ModelElementInstance found = target.getModelElementById(id);
        if (found == null) {
            throw new IllegalStateException("the converted Operaton model has no element with id " + id);
        }
        return found;
    }

    private static String idOf(String id, String typeName) {
        if (id == null || id.isEmpty()) {
            throw new IllegalStateException("cannot convert a " + typeName
                    + " model element without an id: only elements with an id (and the document element) are found"
                    + " in the converted model");
        }
        return id;
    }

    private static org.cibseven.bpm.model.xml.ModelInstance foreignModel(
            org.operaton.bpm.model.xml.ModelInstance model) {
        synchronized (LOCK) {
            org.cibseven.bpm.model.xml.ModelInstance known = FOREIGN_MODELS.get(model);
            if (known != null) {
                return known;
            }
            org.cibseven.bpm.model.xml.ModelInstance converted;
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
            org.cibseven.bpm.model.xml.ModelInstance model) {
        synchronized (LOCK) {
            WeakReference<org.operaton.bpm.model.xml.ModelInstance> known = OPERATON_MODELS.get(model);
            org.operaton.bpm.model.xml.ModelInstance operaton = known == null ? null : known.get();
            if (operaton != null) {
                return operaton;
            }
            if (model instanceof org.cibseven.bpm.model.bpmn.BpmnModelInstance bpmn) {
                operaton = Models.toOperaton(bpmn);
            } else if (model instanceof org.cibseven.bpm.model.cmmn.CmmnModelInstance cmmn) {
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
