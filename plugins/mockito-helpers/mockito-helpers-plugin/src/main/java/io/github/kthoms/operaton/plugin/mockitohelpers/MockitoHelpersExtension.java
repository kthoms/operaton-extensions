/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * JUnit 5 extension that empties the mock registry of the test thread before and after every test, so
 * that mocks registered by one test never leak into the next one.
 *
 * <pre>{@code
 * @ExtendWith(MockitoHelpersExtension.class)
 * class LoanApprovalTest { ... }
 * }</pre>
 */
public class MockitoHelpersExtension implements BeforeEachCallback, AfterEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        Expressions.reset();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Expressions.reset();
    }
}
