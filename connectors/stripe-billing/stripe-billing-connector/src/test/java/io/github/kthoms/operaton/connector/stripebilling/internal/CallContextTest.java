/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * The key is derived lazily: an execution that is no ExecutionEntity gives a context without a key, which fails a
 * write that needs one but not a read or a DELETE. Tested at this level because the public delegate stops earlier
 * on such an execution (it reads the activity's input mapping from an ExecutionEntity).
 */
class CallContextTest {

    @Test
    void anExecutionThatIsNoExecutionEntityGivesAContextWithoutAKeyInsteadOfFailing() {
        DelegateExecution foreign = (DelegateExecution) Proxy.newProxyInstance(
                CallContextTest.class.getClassLoader(), new Class<?>[] {DelegateExecution.class}, (p, m, a) -> {
                    throw new AssertionError("not used: " + m.getName());
                });

        CallContext context = CallContext.of(foreign, new CallPasses());

        assertThat(context.idempotencyKey()).isNull();
        assertThat(context.missingKeyReason()).contains("no process context");
    }
}
