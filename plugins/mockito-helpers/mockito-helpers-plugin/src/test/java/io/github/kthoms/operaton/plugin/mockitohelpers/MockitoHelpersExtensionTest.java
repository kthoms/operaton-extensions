/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.operaton.bpm.engine.impl.mock.Mocks;

/** Mocks registered by one test must not be visible to the next one. */
@ExtendWith(MockitoHelpersExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MockitoHelpersExtensionTest {

    @Test
    @Order(1)
    void aTestRegistersAMock() {
        assertThat(Mocks.getMocks()).isEmpty();

        DelegateExpressions.registerJavaDelegateMock("leaky");

        assertThat(Mocks.getMocks()).containsOnlyKeys("leaky");
    }

    @Test
    @Order(2)
    void theNextTestStartsWithAnEmptyRegistry() {
        assertThat(Mocks.getMocks()).isEmpty();
    }
}
