/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import fixture.core.Adapter;
import fixture.core.Bridge;
import fixture.foreign.api.DelegateExecution;
import fixture.foreign.api.ProcessEngineException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReverseWriterTest {

    private final TestSupport.Generated gen = TestSupport.api();

    @BeforeEach
    void setUp() {
        gen.registerAll();
    }

    /** A foreign delegate as an extension writes it. */
    static final class ForeignDelegate implements fixture.foreign.api.impl.delegate.JavaDelegate {
        Exception toThrow;
        final List<DelegateExecution> seen = new ArrayList<>();

        @Override
        public void execute(DelegateExecution execution) throws Exception {
            seen.add(execution);
            execution.setVariable("greeting", "Hello " + execution.getId());
            if (toThrow != null) {
                throw toThrow;
            }
        }
    }

    @Test
    void checkedExceptionPropagates() throws Exception {
        ForeignDelegate foreign = new ForeignDelegate();
        fixture.operaton.api.impl.delegate.JavaDelegate reverse =
                Bridge.toOperaton(foreign, fixture.operaton.api.impl.delegate.JavaDelegate.class);
        assertThat(reverse.getClass().getName()).isEqualTo("fixture.core.reverse.JavaDelegateReverse");
        assertThat(((Adapter<?>) reverse).unwrap()).isSameAs(foreign);
        assertThat(reverse.toString()).isEqualTo("JavaDelegate[" + foreign + "]");
        assertThat(Bridge.toForeign(reverse, fixture.foreign.api.impl.delegate.JavaDelegate.class))
                .isSameAs(foreign);

        OperatonFakes.FakeExecution execution = new OperatonFakes.FakeExecution();
        reverse.execute(execution);
        assertThat(execution.variables).containsEntry("greeting", "Hello exec-1");
        assertThat(((Adapter<?>) foreign.seen.get(0)).unwrap()).isSameAs(execution);

        IOException checked = new IOException("disk");
        foreign.toThrow = checked;
        assertThatThrownBy(() -> reverse.execute(execution)).isSameAs(checked);

        foreign.toThrow = new ProcessEngineException("engine");
        assertThatThrownBy(() -> reverse.execute(execution))
                .isExactlyInstanceOf(fixture.operaton.api.ProcessEngineException.class)
                .hasMessage("engine")
                .hasCause(foreign.toThrow);
    }

    @Test
    void onlyListedCallbacksGetReverseAdapters() {
        assertThat(TestSupport.javaFiles(gen.result.file("fixture/core/reverse")))
                .extracting(p -> p.getFileName().toString())
                .containsExactly("JavaDelegateReverse.java");
        fixture.foreign.api.TaskListener listener = task -> {};
        assertThatThrownBy(() -> Bridge.toOperaton(listener, fixture.operaton.api.TaskListener.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no bridge mapping")
                .hasMessageContaining("fixture.foreign.api.TaskListener");
        // the facade direction exists for TaskListener
        fixture.operaton.api.TaskListener operaton = task -> {};
        assertThat(Bridge.toForeign(operaton, fixture.foreign.api.TaskListener.class))
                .isInstanceOf(Adapter.class);
    }
}
