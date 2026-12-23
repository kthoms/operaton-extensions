/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.cibseven.bpm.engine.authorization.Permissions;
import org.junit.jupiter.api.Test;

/** The NOT_YET_MAPPED placeholders: the effective mapping of each listed type, and a pointed failure once stale. */
class NotYetMappedTest {

    /** Every listed type converts through its placeholder: no other registration maps it. */
    @Test
    void everyListedTypeIsMappedOnlyByItsPlaceholder() throws Exception {
        assertThat(HandwrittenRegistrations.NOT_YET_MAPPED).isNotEmpty().doesNotHaveDuplicates();
        for (Class<?> foreign : HandwrittenRegistrations.NOT_YET_MAPPED) {
            Class<?> operaton = Class.forName("org.operaton" + foreign.getName().substring("org.cibseven".length()));
            Object value = mock(operaton);
            assertThatThrownBy(() -> Bridge.toForeign(value, foreign))
                    .as(foreign.getName())
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessageStartingWith("not implemented in the CIB seven bridge: ")
                    .hasMessageContaining("<conversion from ");
        }
    }

    /**
     * The class-level form of the shadowing rule: for every listed type, an Operaton object of it converts to each
     * mapped CIB seven interface it implements (the placeholder never shadows that mapping), while a request for the
     * listed type itself fails as not implemented.
     */
    @Test
    void noPlaceholderShadowsAnInterfaceItsTypeImplements() throws Exception {
        Bridge.ensureRegistered();
        int checkedInterfaces = 0;
        for (Class<?> foreign : HandwrittenRegistrations.NOT_YET_MAPPED) {
            Class<?> operaton = Class.forName("org.operaton" + foreign.getName().substring("org.cibseven".length()));
            Object value = mock(operaton);
            for (Class<?> type : interfacesOf(operaton)) {
                if (!type.getName().startsWith("org.operaton.")) {
                    continue;
                }
                Class<?> counterpart;
                try {
                    counterpart = Class.forName("org.cibseven" + type.getName().substring("org.operaton".length()));
                } catch (ClassNotFoundException e) {
                    continue; // no CIB seven counterpart: nothing to shadow
                }
                if (!Bridge.isRegistered(counterpart)
                        || HandwrittenRegistrations.NOT_YET_MAPPED.contains(counterpart)) {
                    continue;
                }
                assertThat(Bridge.toForeign(value, counterpart))
                        .as(operaton.getName() + " as " + counterpart.getName())
                        .isInstanceOf(counterpart);
                checkedInterfaces++;
            }
            assertThatThrownBy(() -> Bridge.toForeign(value, foreign))
                    .as(foreign.getName())
                    .isInstanceOf(UnsupportedOperationException.class)
                    .hasMessageContaining("<conversion from ");
        }
        // the table is not vacuous: ProcessDefinitionEntity (ProcessDefinition), EventSubscriptionEntity, ...
        assertThat(checkedInterfaces).isPositive();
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
     * An engine entity that is a listed type and also an interface with its own mapping converts to the interface:
     * the placeholder serves only a request for the entity type itself.
     */
    @Test
    void placeholderDoesNotShadowTheInterfaceMapping() {
        org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity entity =
                mock(org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class);
        org.mockito.Mockito.when(entity.getKey()).thenReturn("order");

        org.cibseven.bpm.engine.repository.ProcessDefinition definition =
                Bridge.toForeign(entity, org.cibseven.bpm.engine.repository.ProcessDefinition.class);

        assertThat(definition.getKey()).isEqualTo("order");
        assertThatThrownBy(() -> Bridge.toForeign(
                        entity, org.cibseven.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity.class))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageStartingWith("not implemented in the CIB seven bridge: ProcessDefinitionEntity#");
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
