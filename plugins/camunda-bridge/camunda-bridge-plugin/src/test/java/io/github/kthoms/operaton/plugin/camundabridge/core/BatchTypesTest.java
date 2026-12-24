/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.camunda.bpm.engine.impl.batch.BatchEntity;
import org.camunda.bpm.engine.impl.jobexecutor.JobDeclaration;
import org.camunda.bpm.engine.impl.persistence.entity.ByteArrayEntity;
import org.camunda.bpm.engine.impl.persistence.entity.MessageEntity;
import org.junit.jupiter.api.Test;

/** The batch entities and the job declaration the custom-batch extension hands through the bridge. */
class BatchTypesTest {

    @Test
    void facadesOverTheSameOperatonObjectAreEqualAndAPlainObjectIsEqualOnlyToItself() {
        BatchEntity plain = new BatchEntity();
        org.operaton.bpm.engine.impl.batch.BatchEntity operaton =
                (org.operaton.bpm.engine.impl.batch.BatchEntity) plain.unwrap();
        BatchEntity first = new org.camunda.bpm.engine.impl.batch.bridge.BatchEntityFacade(operaton);
        BatchEntity second = new org.camunda.bpm.engine.impl.batch.bridge.BatchEntityFacade(operaton);

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first.equals(plain)).isEqualTo(plain.equals(first)).isFalse();
        assertThat(plain).isEqualTo(plain);
    }

    @Test
    void byteArrayEntityFacadesOverTheSameOperatonObjectAreEqualAndAPlainObjectIsEqualOnlyToItself() {
        ByteArrayEntity plain = new ByteArrayEntity();
        org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity operaton = plain.unwrap();
        ByteArrayEntity first =
                new org.camunda.bpm.engine.impl.persistence.entity.bridge.ByteArrayEntityFacade(operaton);
        ByteArrayEntity second =
                new org.camunda.bpm.engine.impl.persistence.entity.bridge.ByteArrayEntityFacade(operaton);

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first.equals(plain)).isEqualTo(plain.equals(first)).isFalse();
        assertThat(plain).isEqualTo(plain);
    }

    @Test
    void jobDefinitionEntityFacadesOverTheSameOperatonObjectAreEqualAndAPlainObjectIsEqualOnlyToItself() {
        org.camunda.bpm.engine.impl.persistence.entity.JobDefinitionEntity plain =
                new org.camunda.bpm.engine.impl.persistence.entity.JobDefinitionEntity();
        org.operaton.bpm.engine.impl.persistence.entity.JobDefinitionEntity operaton = plain.unwrap();
        org.camunda.bpm.engine.impl.persistence.entity.JobDefinitionEntity first =
                new org.camunda.bpm.engine.impl.persistence.entity.bridge.JobDefinitionEntityFacade(operaton);
        org.camunda.bpm.engine.impl.persistence.entity.JobDefinitionEntity second =
                new org.camunda.bpm.engine.impl.persistence.entity.bridge.JobDefinitionEntityFacade(operaton);

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first.equals(plain)).isEqualTo(plain.equals(first)).isFalse();
        assertThat(plain).isEqualTo(plain);
    }

    @Test
    void entityToStringIsOperatons() {
        BatchEntity batch = new BatchEntity();
        assertThat(batch.toString()).isEqualTo(batch.unwrap().toString());
        ByteArrayEntity bytes = new ByteArrayEntity();
        assertThat(bytes.toString()).isEqualTo(bytes.unwrap().toString());
    }

    @Test
    void aJobDeclarationOtherThanTheBatchOnesCannotCreateAJobInstance() {
        JobDeclaration<Object, MessageEntity> other = new JobDeclaration<>(FacadeConstruction.INSTANCE) {
            @Override
            protected MessageEntity newJobInstance(Object context) {
                throw new AssertionError("not reached");
            }

            @Override
            protected org.camunda.bpm.engine.impl.persistence.entity.ExecutionEntity resolveExecution(Object context) {
                throw new AssertionError("not reached");
            }

            @Override
            protected org.camunda.bpm.engine.impl.jobexecutor.JobHandlerConfiguration resolveJobHandlerConfiguration(
                    Object context) {
                throw new AssertionError("not reached");
            }
        };

        assertThatThrownBy(() -> other.createJobInstance(new Object()))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Camunda 7 bridge: JobDeclaration#createJobInstance");
    }
}
