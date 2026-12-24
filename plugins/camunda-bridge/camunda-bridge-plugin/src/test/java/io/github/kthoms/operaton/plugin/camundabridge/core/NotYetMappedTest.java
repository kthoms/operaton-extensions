/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.camunda.bpm.engine.authorization.Permissions;
import org.junit.jupiter.api.Test;

/** The NOT_YET_MAPPED placeholders: the effective mapping of each listed type, and a pointed failure once stale. */
class NotYetMappedTest {

    /** Every listed type converts through its placeholder: no other registration maps it. */
    @Test
    void everyListedTypeIsMappedOnlyByItsPlaceholder() throws Exception {
        assertThat(HandwrittenRegistrations.NOT_YET_MAPPED).isNotEmpty().doesNotHaveDuplicates();
        for (Class<?> foreign : HandwrittenRegistrations.NOT_YET_MAPPED) {
            Class<?> operaton = Class.forName("org.operaton" + foreign.getName().substring("org.camunda".length()));
            Object value = mock(operaton);
            assertThatThrownBy(() -> Bridge.toForeign(value, foreign))
                    .as(foreign.getName())
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessageStartingWith("not implemented in the Camunda 7 bridge: ")
                    .hasMessageContaining("<conversion from ");
        }
    }

    /**
     * The class-level form of the shadowing rule, over the placeholders and the own-type-only entity facades: for every
     * listed type, an Operaton object of it converts to each mapped Camunda 7 interface it implements (neither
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
            Class<?> operaton = Class.forName("org.operaton" + foreign.getName().substring("org.camunda".length()));
            Object value = mock(operaton);
            for (Class<?> type : interfacesOf(operaton)) {
                if (!type.getName().startsWith("org.operaton.")) {
                    continue;
                }
                Class<?> counterpart;
                try {
                    counterpart = Class.forName("org.camunda" + type.getName().substring("org.operaton".length()));
                } catch (ClassNotFoundException e) {
                    continue; // no Camunda 7 counterpart: nothing to shadow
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

        org.camunda.bpm.engine.runtime.EventSubscription subscription =
                Bridge.toForeign(entity, org.camunda.bpm.engine.runtime.EventSubscription.class);

        assertThat(subscription.getEventName()).isEqualTo("order-placed");
        assertThat(subscription)
                .isNotInstanceOf(org.camunda.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class);
        org.camunda.bpm.engine.impl.persistence.entity.EventSubscriptionEntity facade =
                Bridge.toForeign(entity, org.camunda.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class);
        assertThat(facade)
                .isInstanceOf(
                        org.camunda.bpm.engine.impl.persistence.entity.bridge.EventSubscriptionEntityFacade.class);
        assertThat(Bridge.toForeign(
                        entity, org.camunda.bpm.engine.impl.persistence.entity.EventSubscriptionEntity.class))
                .isSameAs(facade);
        assertThatThrownBy(facade::getEventName)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Camunda 7 bridge: EventSubscriptionEntity#getEventName");
    }

    /**
     * A request for {@code Object} (an untyped slot, such as the arguments of {@code handleEvent}) of an Operaton
     * execution entity gets the own-type-only {@code ExecutionEntityFacade}: the interface mappings of
     * {@code DelegateExecution} and {@code ProcessInstance} both apply and neither is more specific, so without it the
     * conversion fails as ambiguous. The facade is a Camunda 7 {@code ExecutionEntity} as the bridge declares it (as in
     * Camunda 7.24, through {@code PvmExecutionImpl} and {@code ActivityExecution} it is a {@code DelegateExecution}
     * too: CIB seven's {@code ExecutionEntity} was not), backs its engine services and fails loudly on every other
     * member.
     */
    @Test
    void anUntypedRequestOfAnExecutionEntityGetsTheOwnTypeOnlyFacade() {
        org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity execution =
                mock(org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity.class);

        Object untyped = Bridge.toForeign(execution, Object.class);

        assertThat(untyped)
                .isExactlyInstanceOf(org.camunda.bpm.engine.impl.persistence.entity.bridge.ExecutionEntityFacade.class)
                .isInstanceOf(org.camunda.bpm.engine.delegate.DelegateExecution.class)
                .isSameAs(Bridge.toForeign(
                        execution, org.camunda.bpm.engine.impl.persistence.entity.ExecutionEntity.class));
        assertThatThrownBy(((org.camunda.bpm.engine.impl.persistence.entity.ExecutionEntity) untyped)::getId)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Camunda 7 bridge: CoreExecution#getId");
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
