/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;

import fixture.core.Exceptions;
import java.lang.reflect.Constructor;
import org.junit.jupiter.api.Test;

class ExceptionWriterTest {

    private final TestSupport.Generated gen = TestSupport.api();

    @Test
    void constructorsAndSuperclassChainKept() throws Exception {
        for (Class<?> original : new Class<?>[] {
            fixture.foreign.api.ProcessEngineException.class, fixture.foreign.api.NotFoundException.class
        }) {
            Class<?> generated = gen.isolated().loadClass(original.getName());
            assertThat(Reflect.signature(generated)).isEqualTo(Reflect.signature(original));
        }
        Class<?> notFound = gen.isolated().loadClass("fixture.foreign.api.NotFoundException");
        assertThat(notFound.getSuperclass().getName()).isEqualTo("fixture.foreign.api.ProcessEngineException");
        assertThat(notFound.getSuperclass().getSuperclass()).isEqualTo(RuntimeException.class);
        Constructor<?> ctor = notFound.getConstructor(String.class, Throwable.class);
        Throwable cause = new IllegalStateException("cause");
        Throwable created = (Throwable) ctor.newInstance("message", cause);
        assertThat(created).hasMessage("message").hasCause(cause);
        assertThat(notFound.getDeclaredField("serialVersionUID")).isNotNull();

        // registered in Exceptions, both ways
        gen.registerAll();
        RuntimeException operaton = new fixture.operaton.api.NotFoundException("gone");
        RuntimeException foreign = Exceptions.toForeign(operaton);
        assertThat(foreign)
                .isExactlyInstanceOf(fixture.foreign.api.NotFoundException.class)
                .hasMessage("gone");
        assertThat(foreign.getCause()).isSameAs(operaton);
        Exception back = Exceptions.toOperaton(new fixture.foreign.api.ProcessEngineException("x"));
        assertThat(back).isExactlyInstanceOf(fixture.operaton.api.ProcessEngineException.class);
        // a hand-written exception is not registered by the generator
        RuntimeException bpmn = new fixture.operaton.api.BpmnError("c", "m");
        assertThat(Exceptions.toForeign(bpmn)).isExactlyInstanceOf(fixture.foreign.api.ProcessEngineException.class);
    }
}
