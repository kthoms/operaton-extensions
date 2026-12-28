/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.finos.fluxnova.bpm.engine.authorization.Permissions;
import org.junit.jupiter.api.Test;

/** The NOT_YET_MAPPED placeholders: the effective mapping of each listed type, and a pointed failure once stale. */
class NotYetMappedTest {

    /** Every listed type converts through its placeholder: no other registration maps it. */
    @Test
    void everyListedTypeIsMappedOnlyByItsPlaceholder() throws Exception {
        assertThat(HandwrittenRegistrations.NOT_YET_MAPPED).isNotEmpty().doesNotHaveDuplicates();
        for (Class<?> foreign : HandwrittenRegistrations.NOT_YET_MAPPED) {
            Class<?> operaton =
                    Class.forName("org.operaton" + foreign.getName().substring("org.finos.fluxnova".length()));
            Object value = mock(operaton);
            assertThatThrownBy(() -> Bridge.toForeign(value, foreign))
                    .as(foreign.getName())
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessageStartingWith("not implemented in the Fluxnova 7 bridge: ")
                    .hasMessageContaining("<conversion from ");
        }
    }

    /**
     * The class-level form of the shadowing rule, over the placeholders and the own-type-only entity facades: for every
     * listed type, an Operaton object of it converts to each mapped Fluxnova 7 interface it implements (neither
     * shadows that mapping), while a request for the listed type itself fails as not implemented (placeholder) or
     * gives the entity facade over the same object (own-type-only).
     */
    @Test
    void noPlaceholderShadowsAnInterfaceItsTypeImplements() throws Exception {
        Bridge.ensureRegistered();
        java.util.List<Class<?>> narrow = new java.util.ArrayList<>(HandwrittenRegistrations.NOT_YET_MAPPED);
        narrow.addAll(HandwrittenRegistrations.OWN_TYPE_ONLY);
        int checkedInterfaces = 0;
        for (Class<?> foreign : narrow) {
            Class<?> operaton =
                    Class.forName("org.operaton" + foreign.getName().substring("org.finos.fluxnova".length()));
            Object value = mock(operaton);
            for (Class<?> type : interfacesOf(operaton)) {
                if (!type.getName().startsWith("org.operaton.")) {
                    continue;
                }
                Class<?> counterpart;
                try {
                    counterpart =
                            Class.forName("org.finos.fluxnova" + type.getName().substring("org.operaton".length()));
                } catch (ClassNotFoundException e) {
                    continue; // no Fluxnova 7 counterpart: nothing to shadow
                }
                if (!Bridge.isRegistered(counterpart) || narrow.contains(counterpart)) {
                    continue;
                }
                Object converted = Bridge.toForeign(value, counterpart);
                assertThat(converted)
                        .as(operaton.getName() + " as " + counterpart.getName())
                        .isInstanceOf(counterpart)
                        .isNotInstanceOf(foreign);
                checkedInterfaces++;
            }
            if (HandwrittenRegistrations.OWN_TYPE_ONLY.contains(foreign)) {
                Object facade = Bridge.toForeign(value, foreign);
                assertThat(facade).as(foreign.getName()).isInstanceOf(foreign).isInstanceOf(Adapter.class);
                assertThat(((Adapter<?>) facade).unwrap()).isSameAs(value);
            } else {
                assertThatThrownBy(() -> Bridge.toForeign(value, foreign))
                        .as(foreign.getName())
                        .isInstanceOf(UnsupportedOperationException.class)
                        .hasMessageContaining("<conversion from ");
            }
        }
        // the table is not vacuous: EventSubscriptionEntity (EventSubscription), ExecutionEntity (ProcessInstance, ...)
        assertThat(checkedInterfaces).isGreaterThanOrEqualTo(2);
    }

    private static java.util.Set<Class<?>> interfacesOf(Class<?> type) {
        java.util.Set<Class<?>> all = new java.util.LinkedHashSet<>();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Class<?> i : c.getInterfaces()) {
                all.add(i);
                all.addAll(interfacesOf(i));
            }
        }
        return all;
    }

    /**
     * An engine entity with an own-type-only facade that is also an interface with its own mapping converts to the
     * interface: the entity facade serves only a request for the entity type itself.
     */
    @Test
    void ownTypeOnlyFacadeDoesNotShadowTheInterfaceMapping() {
        org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity entity =
                mock(org.operaton.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class);
        org.mockito.Mockito.when(entity.getEventName()).thenReturn("order-placed");

        org.finos.fluxnova.bpm.engine.runtime.EventSubscription subscription =
                Bridge.toForeign(entity, org.finos.fluxnova.bpm.engine.runtime.EventSubscription.class);

        assertThat(subscription.getEventName()).isEqualTo("order-placed");
        assertThat(subscription)
                .isNotInstanceOf(org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class);
        org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity facade = Bridge.toForeign(
                entity, org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class);
        assertThat(facade)
                .isInstanceOf(
                        org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.EventSubscriptionEntityFacade
                                .class);
        assertThat(Bridge.toForeign(
                        entity, org.finos.fluxnova.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class))
                .isSameAs(facade);
        assertThatThrownBy(facade::getEventName)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: EventSubscriptionEntity#getEventName");
    }

    /**
     * A request for {@code Object} (an untyped slot, such as the arguments of {@code handleEvent}) of an Operaton
     * execution entity gets the own-type-only {@code ExecutionEntityFacade}: the interface mappings of
     * {@code DelegateExecution} and {@code ProcessInstance} both apply and neither is more specific, so without it the
     * conversion fails as ambiguous. The facade is a Fluxnova 7 {@code ExecutionEntity} as the bridge declares it (also a
     * {@code DelegateExecution}, as in CIB seven 2.2 and Camunda 7.24: the bridge's skeleton had dropped the
     * supertypes), backs the {@code DelegateExecution} members and the engine services through the wrapped execution,
     * and fails loudly on every other member.
     */
    @Test
    void anUntypedRequestOfAnExecutionEntityGetsTheOwnTypeOnlyFacade() {
        org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity execution =
                mock(org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity.class);

        Object untyped = Bridge.toForeign(execution, Object.class);

        assertThat(untyped)
                .isExactlyInstanceOf(
                        org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ExecutionEntityFacade.class)
                .isInstanceOf(org.finos.fluxnova.bpm.engine.delegate.DelegateExecution.class)
                .isSameAs(Bridge.toForeign(
                        execution, org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity.class));
        // a member outside DelegateExecution (its engine services excepted) still fails loudly
        assertThatThrownBy(
                        ((org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity) untyped)
                                ::getSuperExecutionId)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: ExecutionEntity#getSuperExecutionId");
    }

    /**
     * An execution entity seen from a foreign callback (as {@code Context.getBpmnExecutionContext().getExecution()}
     * returns it) backs the {@code DelegateExecution} members through the wrapped Operaton execution.
     */
    @Test
    void anExecutionEntityBacksTheDelegateExecutionMembers() {
        org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity execution =
                mock(org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity.class);
        org.mockito.Mockito.when(execution.getId()).thenReturn("e1");
        org.mockito.Mockito.when(execution.getProcessInstanceId()).thenReturn("pi1");
        org.mockito.Mockito.when(execution.getVariable("answer")).thenReturn(42);

        org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity foreign = Bridge.toForeign(
                execution, org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity.class);

        assertThat(foreign.getId()).isEqualTo("e1");
        assertThat(foreign.getProcessInstanceId()).isEqualTo("pi1");
        assertThat(foreign.getVariable("answer")).isEqualTo(42);
        foreign.setVariable("seen", "yes");
        org.mockito.Mockito.verify(execution).setVariable("seen", "yes");
        org.mockito.Mockito.when(execution.getProcessInstance()).thenReturn(execution);
        assertThat(foreign.getProcessInstance()).isSameAs(foreign);
    }

    /** A type that got its real mapping while still listed fails registration, naming the stale entry. */
    @Test
    void aMappedTypeStillListedFailsNamingTheEntry() {
        // loads the registrations (a null conversion returns before loading them): Permissions is mapped
        Bridge.ensureRegistered();
        assertThatThrownBy(() -> HandwrittenRegistrations.registerPlaceholder(Permissions.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("stale NOT_YET_MAPPED entry " + Permissions.class.getName()
                        + ": the type is mapped now, remove it from HandwrittenRegistrations.NOT_YET_MAPPED");
    }
}
