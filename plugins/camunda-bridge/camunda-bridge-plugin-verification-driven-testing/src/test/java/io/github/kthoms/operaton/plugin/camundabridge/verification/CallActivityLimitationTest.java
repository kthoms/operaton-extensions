/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.camundabridge.verification.generated.parent.TC_callsOrder;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import org.camunda.bpm.engine.ProcessEngineException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * A test case through a call activity is not supported: bpmn-driven-testing replaces the call activity's behaviour with
 * its {@code CallActivityTestBehavior}, a subclass of the engine's {@code CallActivityBehavior}, after casting the
 * activity's behaviour to it; the bridge hands a parse listener the generic {@code ActivityBehaviorFacade}, which is no
 * {@code CallActivityBehavior}, so deploying the process fails (the cast, not a {@code NotImplemented}: the bridge's
 * {@code CallActivityBehavior} constructors never run). Pinned as an expected failure (never a disabled test).
 */
class CallActivityLimitationTest {

    @Test
    void aTestCaseThroughACallActivityFailsAtParseTime() throws Exception {
        TC_callsOrder callsOrder = new TC_callsOrder();
        Method self =
                CallActivityLimitationTest.class.getDeclaredMethod("aTestCaseThroughACallActivityFailsAtParseTime");
        ExtensionContext context = (ExtensionContext) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ExtensionContext.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getRequiredTestClass" -> CallActivityLimitationTest.class;
                        case "getRequiredTestMethod" -> self;
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
        assertThatThrownBy(() -> callsOrder.beforeEach(context))
                .isExactlyInstanceOf(ProcessEngineException.class)
                // the JDK-formatted module/loader suffix of the ClassCastException text is left out: it differs
                // between JDKs and launchers; the engine code, the two classes and the cause type are exact
                .hasMessageStartingWith("ENGINE-01009 Error while parsing process. class"
                        + " org.camunda.bpm.engine.impl.pvm.delegate.bridge.ActivityBehaviorFacade cannot be cast to"
                        + " class org.camunda.bpm.engine.impl.bpmn.behavior.CallActivityBehavior")
                .hasRootCauseExactlyInstanceOf(ClassCastException.class);
    }
}
