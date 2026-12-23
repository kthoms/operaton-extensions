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
