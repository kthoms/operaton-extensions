/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.finos.fluxnova.bpm.engine.impl.batch.BatchEntity;
import org.finos.fluxnova.bpm.engine.impl.jobexecutor.JobDeclaration;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.ByteArrayEntity;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.MessageEntity;
import org.junit.jupiter.api.Test;

/** The batch entities and the job declaration the custom-batch extension hands through the bridge. */
class BatchTypesTest {

    @Test
    void facadesOverTheSameOperatonObjectAreEqualAndAPlainObjectIsEqualOnlyToItself() {
        BatchEntity plain = new BatchEntity();
        org.operaton.bpm.engine.impl.batch.BatchEntity operaton =
                (org.operaton.bpm.engine.impl.batch.BatchEntity) plain.unwrap();
        BatchEntity first = new org.finos.fluxnova.bpm.engine.impl.batch.bridge.BatchEntityFacade(operaton);
        BatchEntity second = new org.finos.fluxnova.bpm.engine.impl.batch.bridge.BatchEntityFacade(operaton);

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first.equals(plain)).isEqualTo(plain.equals(first)).isFalse();
        assertThat(plain).isEqualTo(plain);
    }

    @Test
    void byteArrayEntityFacadesOverTheSameOperatonObjectAreEqualAndAPlainObjectIsEqualOnlyToItself() {
        ByteArrayEntity plain = new ByteArrayEntity();
        org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity operaton = plain.unwrap();
        ByteArrayEntity first =
                new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ByteArrayEntityFacade(operaton);
        ByteArrayEntity second =
                new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.ByteArrayEntityFacade(operaton);

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first.equals(plain)).isEqualTo(plain.equals(first)).isFalse();
        assertThat(plain).isEqualTo(plain);
    }

    @Test
    void jobDefinitionEntityFacadesOverTheSameOperatonObjectAreEqualAndAPlainObjectIsEqualOnlyToItself() {
        org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity plain =
                new org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity();
        org.operaton.bpm.engine.impl.persistence.entity.JobDefinitionEntity operaton = plain.unwrap();
        org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity first =
                new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.JobDefinitionEntityFacade(operaton);
        org.finos.fluxnova.bpm.engine.impl.persistence.entity.JobDefinitionEntity second =
                new org.finos.fluxnova.bpm.engine.impl.persistence.entity.bridge.JobDefinitionEntityFacade(operaton);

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
            protected org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity resolveExecution(
                    Object context) {
                throw new AssertionError("not reached");
            }

            @Override
            protected org.finos.fluxnova.bpm.engine.impl.jobexecutor.JobHandlerConfiguration
                    resolveJobHandlerConfiguration(Object context) {
                throw new AssertionError("not reached");
            }
        };

        assertThatThrownBy(() -> other.createJobInstance(new Object()))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: JobDeclaration#createJobInstance");
    }

    @Test
    void theBridgesOwnBatchJobDeclarationAndASubclassWithoutHookOverridesAreBuilt() {
        org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration own =
                new org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration("own-batch");
        org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration plain = new PlainSubclass("plain-batch");

        assertThat(own.unwrap().getJobHandlerType()).isEqualTo("own-batch");
        assertThat(plain.unwrap().getJobHandlerType()).isEqualTo("plain-batch");
    }

    /**
     * Class guard: each hook Fluxnova 7's {@code createJobInstance} calls on the declaration, overridden by a subclass,
     * fails at construction with the hook and the subclass named (Operaton's declaration creates the job, so the
     * override would be skipped without a word).
     */
    @Test
    void aSubclassOverridingACreateJobInstanceHookFailsNamingTheHookAndTheSubclass() {
        java.util.Map<String, java.util.function.Supplier<Object>> subclasses = new java.util.LinkedHashMap<>();
        subclasses.put("newJobInstance", () -> new OverridesNewJobInstance());
        subclasses.put("resolveJobDefinitionId", () -> new OverridesResolveJobDefinitionId());
        subclasses.put("resolveJobHandlerConfiguration", () -> new OverridesResolveJobHandlerConfiguration());
        subclasses.put("resolveJobHandlerType", () -> new OverridesResolveJobHandlerType());
        subclasses.put("resolveExclusive", () -> new OverridesResolveExclusive());
        subclasses.put("resolveRetries", () -> new OverridesResolveRetries());
        subclasses.put("resolveDueDate", () -> new OverridesResolveDueDate());
        subclasses.put("resolveExecution", () -> new OverridesResolveExecution());
        subclasses.put("postInitialize", () -> new OverridesPostInitialize());
        subclasses.put("resolveRetries (two levels down)", () -> new BelowAnOverride());

        org.assertj.core.api.SoftAssertions.assertSoftly(soft -> subclasses.forEach((hook, create) -> {
            String expectedHook = hook.contains(" ") ? hook.substring(0, hook.indexOf(' ')) : hook;
            String expectedClass = hook.contains(" ")
                    ? OverridesResolveRetries.class.getName()
                    : "io.github.kthoms.operaton.plugin.fluxnovabridge.core.BatchTypesTest$Overrides"
                            + Character.toUpperCase(expectedHook.charAt(0)) + expectedHook.substring(1);
            soft.assertThatThrownBy(create::get)
                    .as(hook)
                    .isExactlyInstanceOf(UnsupportedOperationException.class)
                    .hasMessage("not implemented in the Fluxnova 7 bridge: BatchJobDeclaration#" + expectedHook
                            + " overridden by " + expectedClass);
        }));
    }

    @Test
    void theHookListIsWhatFluxnova7sCreateJobInstanceCalls() throws Exception {
        java.lang.reflect.Field hooks =
                org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration.class.getDeclaredField(
                        "CREATE_JOB_INSTANCE_HOOKS");
        hooks.setAccessible(true);

        assertThat(((java.util.Map<?, ?>) hooks.get(null)).keySet().stream().map(String::valueOf))
                .containsExactlyInAnyOrder(
                        "newJobInstance",
                        "resolveJobDefinitionId",
                        "resolveJobHandlerConfiguration",
                        "resolveJobHandlerType",
                        "resolveExclusive",
                        "resolveRetries",
                        "resolveDueDate",
                        "resolveExecution",
                        "postInitialize");
    }

    static class PlainSubclass extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        PlainSubclass(String type) {
            super(type);
        }

        @Override
        public String toString() {
            return "plain";
        }
    }

    static final class OverridesNewJobInstance extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesNewJobInstance() {
            super("hook");
        }

        @Override
        protected MessageEntity newJobInstance(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class OverridesResolveJobDefinitionId
            extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveJobDefinitionId() {
            super("hook");
        }

        @Override
        protected String resolveJobDefinitionId(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class OverridesResolveJobHandlerConfiguration
            extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveJobHandlerConfiguration() {
            super("hook");
        }

        @Override
        protected org.finos.fluxnova.bpm.engine.impl.jobexecutor.JobHandlerConfiguration resolveJobHandlerConfiguration(
                org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class OverridesResolveJobHandlerType
            extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveJobHandlerType() {
            super("hook");
        }

        @Override
        protected String resolveJobHandlerType(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class OverridesResolveExclusive extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveExclusive() {
            super("hook");
        }

        @Override
        protected boolean resolveExclusive(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static class OverridesResolveRetries extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveRetries() {
            super("hook");
        }

        @Override
        protected int resolveRetries(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class BelowAnOverride extends OverridesResolveRetries {}

    static final class OverridesResolveDueDate extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveDueDate() {
            super("hook");
        }

        @Override
        public java.util.Date resolveDueDate(org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class OverridesResolveExecution extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesResolveExecution() {
            super("hook");
        }

        @Override
        protected org.finos.fluxnova.bpm.engine.impl.persistence.entity.ExecutionEntity resolveExecution(
                org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context) {
            throw new AssertionError("not reached");
        }
    }

    static final class OverridesPostInitialize extends org.finos.fluxnova.bpm.engine.impl.batch.BatchJobDeclaration {
        OverridesPostInitialize() {
            super("hook");
        }

        @Override
        protected void postInitialize(
                org.finos.fluxnova.bpm.engine.impl.batch.BatchJobContext context, MessageEntity job) {
            throw new AssertionError("not reached");
        }
    }
}
