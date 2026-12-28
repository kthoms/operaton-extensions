/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.finos.fluxnova.bpm.engine.delegate.TaskListener;
import org.finos.fluxnova.bpm.engine.impl.bpmn.behavior.bridge.UserTaskActivityBehaviorFacade;
import org.finos.fluxnova.bpm.engine.impl.cfg.bridge.BridgePluginFacade;
import org.finos.fluxnova.bpm.engine.impl.cfg.bridge.CompositeProcessEnginePluginFacade;
import org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.bridge.CmmnActivityBehaviorFacade;
import org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.bridge.HumanTaskActivityBehaviorFacade;
import org.finos.fluxnova.bpm.engine.impl.cmmn.model.bridge.CmmnActivityFacade;
import org.finos.fluxnova.bpm.engine.impl.cmmn.model.bridge.CmmnCaseDefinitionFacade;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ProcessDefinitionEntityFacade;
import org.finos.fluxnova.bpm.engine.impl.pvm.delegate.bridge.ActivityBehaviorFacade;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.bridge.ActivityImplFacade;
import org.finos.fluxnova.bpm.engine.impl.pvm.process.bridge.TransitionImplFacade;
import org.finos.fluxnova.bpm.engine.impl.task.bridge.TaskDefinitionFacade;
import org.finos.fluxnova.bpm.engine.impl.util.xml.bridge.ElementFacade;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.xml.sax.helpers.AttributesImpl;
import org.xml.sax.helpers.LocatorImpl;

/** The facades over Operaton's parse objects (Task 9): their shape as a class, and the members they back. */
class ParseObjectFacadesTest {

    private static final List<Class<?>> FACADES = List.of(
            ActivityImplFacade.class,
            TransitionImplFacade.class,
            ProcessDefinitionEntityFacade.class,
            CmmnActivityFacade.class,
            CmmnCaseDefinitionFacade.class,
            ElementFacade.class,
            TaskDefinitionFacade.class,
            ActivityBehaviorFacade.class,
            UserTaskActivityBehaviorFacade.class,
            CmmnActivityBehaviorFacade.class,
            HumanTaskActivityBehaviorFacade.class,
            BridgePluginFacade.class,
            CompositeProcessEnginePluginFacade.class,
            org.finos.fluxnova.bpm.engine.impl.core.variable.mapping.bridge.IoMappingFacade.class,
            org.finos.fluxnova.bpm.engine.impl.variable.bridge.VariableDeclarationFacade.class,
            org.finos.fluxnova.bpm.engine.impl.cmmn.model.bridge.CmmnSentryDeclarationFacade.class);

    /**
     * The engine's own callbacks on an activity's behaviour ({@code ActivityBehavior.execute} and the {@code CmmnActivityBehavior}
     * lifecycle): no extension calls them, so the behaviour facades
     * leave them to throw {@code NotImplemented} (declared by the generic facade, inherited from the skeleton by the
     * human task facade).
     */
    private static final List<Class<?>> ENGINE_CALLBACKS = List.of(
            org.finos.fluxnova.bpm.engine.impl.cmmn.behavior.CmmnActivityBehavior.class,
            org.finos.fluxnova.bpm.engine.impl.pvm.delegate.ActivityBehavior.class);

    /**
     * Every facade is a final adapter with value semantics over its Operaton object, and declares every member of
     * each mapped Fluxnova 7 interface it implements (other than the engine's callbacks): such a member is never left
     * to a skeleton superclass, where it would throw {@code NotImplemented}.
     */
    @Test
    void everyFacadeBacksEveryInterfaceMember() throws Exception {
        Bridge.ensureRegistered();
        int checked = 0;
        for (Class<?> facade : FACADES) {
            assertThat(Modifier.isFinal(facade.getModifiers()))
                    .as(facade.getName())
                    .isTrue();
            assertThat(Adapter.class).as(facade.getName()).isAssignableFrom(facade);
            for (String name : List.of("equals", "hashCode", "toString", "unwrap")) {
                assertThat(declared(facade, name))
                        .as(facade.getName() + "#" + name)
                        .isTrue();
            }
            for (Class<?> type : foreignInterfaces(facade)) {
                if (!Bridge.isRegistered(type) || ENGINE_CALLBACKS.contains(type)) {
                    continue;
                }
                for (Method member : type.getMethods()) {
                    if (Modifier.isStatic(member.getModifiers()) || member.isDefault()) {
                        continue;
                    }
                    facade.getDeclaredMethod(member.getName(), member.getParameterTypes());
                    checked++;
                }
            }
        }
        // the table is not vacuous: ProcessDefinition (15, ResourceDefinition's included), ResourceDefinition
        // itself (10), ProcessEnginePlugin (3, for each of the two plugin facades)
        assertThat(checked).isEqualTo(15 + 10 + 3 + 3);
    }

    private static boolean declared(Class<?> type, String name) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name) && !method.isSynthetic()) {
                return true;
            }
        }
        return false;
    }

    private static List<Class<?>> foreignInterfaces(Class<?> type) {
        List<Class<?>> all = new ArrayList<>();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Class<?> i : c.getInterfaces()) {
                collect(i, all);
            }
        }
        return all;
    }

    private static void collect(Class<?> type, List<Class<?>> all) {
        if (type.getName().startsWith("org.finos.fluxnova.") && !all.contains(type)) {
            all.add(type);
        }
        for (Class<?> parent : type.getInterfaces()) {
            collect(parent, all);
        }
    }

    /**
     * An Operaton process definition entity in a {@code ProcessDefinition} slot converts to the entity facade (the more
     * specific mapping), which serves every {@code ProcessDefinition} member from the entity.
     */
    @Test
    void processDefinitionEntityServesTheProcessDefinitionMembers() {
        var entity = mock(org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class);
        when(entity.getId()).thenReturn("order:3:42");
        when(entity.getKey()).thenReturn("order");
        when(entity.getName()).thenReturn("Order");
        when(entity.getCategory()).thenReturn("sales");
        when(entity.getVersion()).thenReturn(3);
        when(entity.getResourceName()).thenReturn("order.bpmn");
        when(entity.getDeploymentId()).thenReturn("d-1");
        when(entity.getDiagramResourceName()).thenReturn("order.png");
        when(entity.getTenantId()).thenReturn("tenant-a");
        when(entity.getHistoryTimeToLive()).thenReturn(180);
        when(entity.getDescription()).thenReturn("Places an order");
        when(entity.hasStartFormKey()).thenReturn(true);
        when(entity.isSuspended()).thenReturn(true);
        when(entity.getVersionTag()).thenReturn("1.2");
        when(entity.isStartableInTasklist()).thenReturn(false);

        org.finos.fluxnova.bpm.engine.repository.ProcessDefinition definition =
                Bridge.toForeign(entity, org.finos.fluxnova.bpm.engine.repository.ProcessDefinition.class);

        assertThat(definition).isInstanceOf(ProcessDefinitionEntityFacade.class);
        assertThat(definition)
                .isSameAs(Bridge.toForeign(
                        entity, org.finos.fluxnova.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class));
        assertThat(List.of(
                        definition.getId(),
                        definition.getKey(),
                        definition.getName(),
                        definition.getCategory(),
                        definition.getVersion(),
                        definition.getResourceName(),
                        definition.getDeploymentId(),
                        definition.getDiagramResourceName(),
                        definition.getTenantId(),
                        definition.getHistoryTimeToLive(),
                        definition.getDescription(),
                        definition.hasStartFormKey(),
                        definition.isSuspended(),
                        definition.getVersionTag(),
                        definition.isStartableInTasklist()))
                .containsExactly(
                        "order:3:42",
                        "order",
                        "Order",
                        "sales",
                        3,
                        "order.bpmn",
                        "d-1",
                        "order.png",
                        "tenant-a",
                        180,
                        "Places an order",
                        true,
                        true,
                        "1.2",
                        false);
        assertThat(Bridge.toOperaton(definition, org.operaton.bpm.engine.repository.ProcessDefinition.class))
                .isSameAs(entity);
    }

    /**
     * A task definition's listeners: {@code getTaskListeners} is a live view (a listener added to an event's list
     * reaches the Operaton list, reverse-adapted), {@code setTaskListeners} replaces the Operaton map in order, an
     * event list taken from the view goes back as the Operaton list itself, and {@code addTaskListener} adds to the
     * listeners the engine runs.
     */
    @Test
    void taskDefinitionListenersWriteThrough() {
        var operaton = new org.operaton.bpm.engine.impl.task.TaskDefinition(null);
        TaskListener first = task -> {};
        TaskListener second = task -> {};
        org.finos.fluxnova.bpm.engine.impl.task.TaskDefinition definition =
                Bridge.toForeign(operaton, org.finos.fluxnova.bpm.engine.impl.task.TaskDefinition.class);

        definition.addTaskListener(TaskListener.EVENTNAME_CREATE, first);
        assertThat(operaton.getAllTaskListenersForEvent(TaskListener.EVENTNAME_CREATE))
                .containsExactly(Bridge.toOperaton(first, org.operaton.bpm.engine.delegate.TaskListener.class));

        Map<String, List<TaskListener>> view = definition.getTaskListeners();
        List<TaskListener> create = view.get(TaskListener.EVENTNAME_CREATE);
        assertThat(create).containsExactly(first);
        create.add(0, second);
        assertThat(operaton.getTaskListeners().get(TaskListener.EVENTNAME_CREATE))
                .containsExactly(
                        Bridge.toOperaton(second, org.operaton.bpm.engine.delegate.TaskListener.class),
                        Bridge.toOperaton(first, org.operaton.bpm.engine.delegate.TaskListener.class));

        List<org.operaton.bpm.engine.delegate.TaskListener> backing =
                operaton.getTaskListeners().get(TaskListener.EVENTNAME_CREATE);
        Map<String, List<TaskListener>> replacement = new LinkedHashMap<>();
        replacement.put(TaskListener.EVENTNAME_COMPLETE, List.of(second, first));
        replacement.put(TaskListener.EVENTNAME_CREATE, create);
        definition.setTaskListeners(replacement);

        assertThat(operaton.getTaskListeners())
                .containsOnlyKeys(TaskListener.EVENTNAME_COMPLETE, TaskListener.EVENTNAME_CREATE);
        assertThat(operaton.getTaskListeners().get(TaskListener.EVENTNAME_CREATE))
                .isSameAs(backing);
        assertThat(definition.getTaskListeners().get(TaskListener.EVENTNAME_COMPLETE))
                .containsExactly(second, first);
        assertThat(definition)
                .isSameAs(Bridge.toForeign(operaton, org.finos.fluxnova.bpm.engine.impl.task.TaskDefinition.class));
    }

    /** A parsed XML element: attributes, tag, text and a live view of its children, each child one facade. */
    @Test
    void elementServesTagAttributesChildrenAndText() {
        AttributesImpl attributes = new AttributesImpl();
        attributes.addAttribute("", "id", "id", "CDATA", "reviewTask");
        var operaton = new org.operaton.bpm.engine.impl.util.xml.Element(
                "http://www.omg.org/spec/BPMN/20100524/MODEL", "userTask", "userTask", attributes, new LocatorImpl());
        var child = new org.operaton.bpm.engine.impl.util.xml.Element(
                "http://www.omg.org/spec/BPMN/20100524/MODEL",
                "documentation",
                "documentation",
                new AttributesImpl(),
                new LocatorImpl());
        child.appendText("check the amount");
        operaton.add(child);

        org.finos.fluxnova.bpm.engine.impl.util.xml.Element element =
                Bridge.toForeign(operaton, org.finos.fluxnova.bpm.engine.impl.util.xml.Element.class);

        assertThat(element.getTagName()).isEqualTo("userTask");
        assertThat(element.attribute("id")).isEqualTo("reviewTask");
        assertThat(element.attribute("name")).isNull();
        assertThat(element.elements()).hasSize(1);
        assertThat(element.elements().get(0).getTagName()).isEqualTo("documentation");
        assertThat(element.elements().get(0).getText()).isEqualTo("check the amount");
        assertThat(element.elements().get(0)).isSameAs(element.elements().get(0));
        assertThatThrownBy(element::getLine)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: Element#getLine");
    }

    /**
     * A model element converts by its id (without one, by its place) into one converted model, every time to the
     * same object, and back to the original.
     */
    @Test
    void modelElementsConvertByIdIntoOneModel() {
        // a task without an id (BPMN and CMMN ids are optional) converts by its place in the document
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="http://test">
                  <process id="review" isExecutable="true">
                    <startEvent id="submitted"/>
                    <userTask id="reviewTask"/>
                    <task name="unnamed"/>
                    <endEvent id="done"/>
                  </process>
                </definitions>
                """;
        BpmnModelInstance model = Bpmn.readModelFromStream(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        BpmnModelInstance second = Bpmn.readModelFromStream(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        org.operaton.bpm.model.bpmn.instance.UserTask task = model.getModelElementById("reviewTask");
        org.operaton.bpm.model.bpmn.instance.FlowElement end = model.getModelElementById("done");
        org.operaton.bpm.model.bpmn.instance.FlowElement unnamed =
                model.getModelElementsByType(org.operaton.bpm.model.bpmn.instance.Task.class).stream()
                        .filter(t -> t.getId() == null)
                        .findFirst()
                        .orElseThrow();
        org.operaton.bpm.model.bpmn.instance.FlowElement unnamedElsewhere =
                second.getModelElementsByType(org.operaton.bpm.model.bpmn.instance.Task.class).stream()
                        .filter(t -> t.getId() == null)
                        .findFirst()
                        .orElseThrow();

        org.finos.fluxnova.bpm.model.bpmn.instance.UserTask foreignTask =
                Bridge.toForeign(task, org.finos.fluxnova.bpm.model.bpmn.instance.UserTask.class);
        org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement foreignEnd =
                Bridge.toForeign(end, org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement.class);

        assertThat(foreignTask.getId()).isEqualTo("reviewTask");
        assertThat(foreignTask.getElementType().getTypeName()).isEqualTo("userTask");
        assertThat(foreignEnd.getElementType().getTypeName()).isEqualTo("endEvent");
        assertThat(foreignEnd.getModelInstance()).isSameAs(foreignTask.getModelInstance());
        assertThat(Bridge.toForeign(task, org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement.class))
                .isSameAs(foreignTask);
        assertThat(Bridge.toOperaton(foreignTask, org.operaton.bpm.model.bpmn.instance.UserTask.class))
                .isSameAs(task);

        org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement foreignUnnamed =
                Bridge.toForeign(unnamed, org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement.class);
        assertThat(foreignUnnamed.getElementType().getTypeName()).isEqualTo("task");
        assertThat(foreignUnnamed.getName()).isEqualTo("unnamed");
        assertThat(foreignUnnamed.getId()).isNull();
        assertThat(foreignUnnamed.getParentElement().getAttributeValue("id")).isEqualTo("review");
        assertThat(foreignUnnamed.getModelInstance()).isSameAs(foreignTask.getModelInstance());
        assertThat(Bridge.toForeign(unnamed, org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement.class))
                .isSameAs(foreignUnnamed);
        assertThat(Bridge.toOperaton(foreignUnnamed, org.operaton.bpm.model.bpmn.instance.FlowElement.class))
                .isSameAs(unnamed);
        assertThat(Bridge.toForeign(unnamedElsewhere, org.finos.fluxnova.bpm.model.bpmn.instance.FlowElement.class)
                        .getModelInstance())
                .isNotSameAs(foreignUnnamed.getModelInstance());
    }

    /**
     * The composite facade's list is a snapshot that shows the bridge plugin as its Fluxnova 7 plugins, and additions
     * write through to the Operaton composite; the bridge plugin's own facade refuses additions.
     */
    @Test
    void compositePluginWritesThroughAndBridgePluginRefusesAdditions() {
        org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin foreign =
                new org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {};
        io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin bridge =
                new io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(foreign));
        org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin operatonPlugin =
                new org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {};
        org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin composite =
                new org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin(bridge, operatonPlugin);

        org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin facade =
                Bridge.toForeign(composite, org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class);
        List<org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin> before = facade.getPlugins();
        assertThat(before).hasSize(2);
        assertThat(before.get(0)).isSameAs(foreign);
        assertThat(Bridge.toOperaton(before.get(1), org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin.class))
                .isSameAs(operatonPlugin);
        assertThatThrownBy(() -> before.add(foreign)).isInstanceOf(UnsupportedOperationException.class);

        org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin added =
                new org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {};
        assertThat(facade.addProcessEnginePlugins(List.of(added))).isSameAs(facade);
        assertThat(composite.getPlugins()).hasSize(3);
        assertThat(Bridge.toForeign(
                        composite.getPlugins().get(2),
                        org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin.class))
                .isSameAs(added);
        // the earlier snapshot does not change; a new call sees the addition
        assertThat(before).hasSize(2);
        assertThat(facade.getPlugins()).hasSize(3).last().isSameAs(added);

        org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin bridgeFacade =
                Bridge.toForeign(bridge, org.finos.fluxnova.bpm.engine.impl.cfg.CompositeProcessEnginePlugin.class);
        assertThat(bridgeFacade.getPlugins()).containsExactly(foreign);
        String refusal = "the Fluxnova 7 plugins of the bridge are configured on the bridge plugin"
                + " (FluxnovaBridgePlugin.setForeignPlugins, or as beans with the starter), not added to it through"
                + " the engine's plugin list";
        assertThatThrownBy(() -> bridgeFacade.addProcessEnginePlugins(List.of(added)))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> bridgeFacade.addProcessEnginePlugin(added))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage(refusal);
        assertThat(bridge.getForeignPlugins()).containsExactly(foreign);
    }

    /**
     * The declarations a parse or transform listener receives for an input/output mapping, a property and a sentry
     * convert to their facades and back to the same Operaton object; a property's members read and write it.
     */
    @Test
    void ioMappingPropertyAndSentryDeclarationsConvert() {
        var ioMapping = new org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping();
        org.finos.fluxnova.bpm.engine.impl.core.variable.mapping.IoMapping foreignIoMapping =
                Bridge.toForeign(ioMapping, org.finos.fluxnova.bpm.engine.impl.core.variable.mapping.IoMapping.class);
        assertThat(Bridge.toOperaton(
                        foreignIoMapping, org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping.class))
                .isSameAs(ioMapping);
        assertThat(Bridge.toForeign(
                        ioMapping, org.finos.fluxnova.bpm.engine.impl.core.variable.mapping.IoMapping.class))
                .isSameAs(foreignIoMapping);

        var property = new org.operaton.bpm.engine.impl.variable.VariableDeclaration("amount", "integer");
        org.finos.fluxnova.bpm.engine.impl.variable.VariableDeclaration foreignProperty =
                Bridge.toForeign(property, org.finos.fluxnova.bpm.engine.impl.variable.VariableDeclaration.class);
        assertThat(foreignProperty.getName()).isEqualTo("amount");
        assertThat(foreignProperty.getType()).isEqualTo("integer");
        assertThat(foreignProperty.getSourceExpression()).isNull();
        foreignProperty.setSourceVariableName("total");
        foreignProperty.setDestinationVariableName("approved");
        foreignProperty.setLink("linked");
        assertThat(property.getSourceVariableName()).isEqualTo("total");
        assertThat(property.getDestinationVariableName()).isEqualTo("approved");
        assertThat(property.getLink()).isEqualTo("linked");
        assertThat(Bridge.toOperaton(foreignProperty, org.operaton.bpm.engine.impl.variable.VariableDeclaration.class))
                .isSameAs(property);

        var sentry = new org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration("afterCheck");
        org.finos.fluxnova.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration foreignSentry =
                Bridge.toForeign(sentry, org.finos.fluxnova.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration.class);
        assertThat(foreignSentry.getId()).isEqualTo("afterCheck");
        foreignSentry.setId("renamed");
        assertThat(sentry.getId()).isEqualTo("renamed");
        assertThat(Bridge.toOperaton(
                        foreignSentry, org.operaton.bpm.engine.impl.cmmn.model.CmmnSentryDeclaration.class))
                .isSameAs(sentry);
    }
}
