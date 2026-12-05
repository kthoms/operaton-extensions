/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

/** The contract against the in-memory store. */
class InMemoryServiceTest extends ServiceContractTest {

    @Override
    StoreConfig storeConfig() {
        return Support.inMemory("fake");
    }

    @Override
    boolean checksDimension() {
        return false;
    }
}
