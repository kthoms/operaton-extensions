/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.camunda.bpm.engine.test.assertions.ProcessEngineTests.assertThat;

import io.github.kthoms.operaton.plugin.camundabridge.verification.generated.order.TC_failed;
import io.github.kthoms.operaton.plugin.camundabridge.verification.generated.order.TC_shipped;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The test cases bpmn-driven-testing 1.6.0 generated from {@code order.bpmn} (a user task, then an external service
 * task
 * with an error boundary event; one test case per path) run on the bridge's engine: the generated classes are compiled
 * against {@code camunda-bridge-plugin} and {@code camunda-bpm-assert} 7.24.0, with no foreign engine on the class path
 * ({@link ForeignEngineAbsentTest}).
 */
class DrivenTestingVerificationTest {

    @RegisterExtension
    TC_shipped shipped = new TC_shipped();

    @RegisterExtension
    TC_failed failed = new TC_failed();

    @Test
    void generatedHappyPathTestCasePasses() {
        ProcessInstance pi = shipped.createExecutor().execute();

        assertThat(pi)
                .isEnded()
                .hasPassed("ReviewOrder", "ShipOrder", "OrderShipped")
                .hasNotPassed("OrderFailed");
    }

    @Test
    void generatedErrorPathTestCasePasses() {
        ProcessInstance pi = failed.createExecutor().execute();

        assertThat(pi).isEnded().hasPassed("ReviewOrder", "ShipOrder", "ShippingFailed", "OrderFailed");
        assertThat(pi).hasNotPassed("OrderShipped");
    }

    @Test
    void wrongPathAssertionFailsWithAssertMessage() {
        // the happy path is executed, the verification expects the error path's end event
        assertThatThrownBy(() -> shipped.createExecutor()
                        .verify(pi -> pi.hasPassed("OrderFailed"))
                        .execute())
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(
                        "to have passed activities [OrderFailed] at least once, but actually we found that"
                                + " it passed [OrderReceived, ReviewOrder, ShipOrder, OrderShipped]");
    }
}
