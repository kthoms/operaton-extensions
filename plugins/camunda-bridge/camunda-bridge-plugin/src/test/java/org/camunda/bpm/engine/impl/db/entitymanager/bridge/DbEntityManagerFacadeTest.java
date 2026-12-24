/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.camunda.bpm.engine.impl.db.entitymanager.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The mapping of a Camunda 7 entity class to Operaton's, which {@code selectById} uses. */
class DbEntityManagerFacadeTest {

    @Test
    void aCamundaEntityClassMapsToOperatonsOfTheSameName() {
        assertThat(DbEntityManagerFacade.operatonEntityClass(
                        "org.camunda.bpm.engine.impl.persistence.entity.ByteArrayEntity"))
                .isEqualTo(org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity.class);
    }

    @Test
    void aClassOutsideTheCamundaPackagesFailsLoudly() {
        assertThatThrownBy(() -> DbEntityManagerFacade.operatonEntityClass("com.example.MyEntity"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("not a Camunda 7 engine entity class: com.example.MyEntity");
    }

    @Test
    void aCamundaEntityWithoutAnOperatonTwinFailsLoudly() {
        assertThatThrownBy(() -> DbEntityManagerFacade.operatonEntityClass(
                        "org.camunda.bpm.engine.impl.persistence.entity.NoSuchEntity"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(
                        "no Operaton entity class org.operaton.bpm.engine.impl.persistence.entity.NoSuchEntity")
                .hasCauseInstanceOf(ClassNotFoundException.class);
    }
}
