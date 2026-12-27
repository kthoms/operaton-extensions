/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.finos.fluxnova.bpm.engine.impl.db.entitymanager.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The mapping of a Fluxnova 7 entity class to Operaton's, which {@code selectById} uses. */
class DbEntityManagerFacadeTest {

    @Test
    void aFluxnovaEntityClassMapsToOperatonsOfTheSameName() {
        assertThat(DbEntityManagerFacade.operatonEntityClass(
                        "org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayEntity"))
                .isEqualTo(org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity.class);
    }

    @Test
    void aClassOutsideTheFluxnovaPackagesFailsLoudly() {
        assertThatThrownBy(() -> DbEntityManagerFacade.operatonEntityClass("com.example.MyEntity"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("not a Fluxnova 7 engine entity class: com.example.MyEntity");
    }

    @Test
    void aFluxnovaEntityWithoutAnOperatonTwinFailsLoudly() {
        assertThatThrownBy(() -> DbEntityManagerFacade.operatonEntityClass(
                        "org.finos.fluxnova.bpm.engine.impl.persistence.entity.NoSuchEntity"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(
                        "no Operaton entity class org.operaton.bpm.engine.impl.persistence.entity.NoSuchEntity")
                .hasCauseInstanceOf(ClassNotFoundException.class);
    }
}
